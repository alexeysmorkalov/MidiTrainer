package ru.miditrainer

import java.io.Closeable
import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class MidiSessionTest {
    private val calls = mutableListOf<String>()
    private val log = CopyOnWriteArrayList<String>()
    private val timers = CopyOnWriteArrayList<Pair<Long,()->Unit>>()
    private val queue = java.util.ArrayDeque<Runnable>()
    private var callback: ((Closeable?) -> Unit)? = null
    private var ports: Pair<Boolean,Boolean>? = null
    private val errors = mutableListOf<String>()
    private var stallSend = false
    private var stallClose = false
    private var connectError = false
    private var blocked: (() -> Unit)? = null
    private val device = Closeable { calls.add("close device") }
    private val api = object : MidiApi<Closeable,Closeable,Closeable> {
        override fun openDevice(callback: (Closeable?) -> Unit) {
            calls.add("device")
            this@MidiSessionTest.callback = callback
        }
        override fun openOutputPort(device: Closeable): Closeable {
            calls.add("output")
            blocked?.invoke()
            return Closeable { calls.add("close output") }
        }
        override fun connect(port: Closeable) {
            calls.add("connect")
            if (connectError) error("test")
        }
        override fun openInputPort(device: Closeable): Closeable {
            calls.add("input")
            return Closeable {
                calls.add("close input")
                if (stallClose) fire(3000)
                error("close failure")
            }
        }
        override fun send(port: Closeable,note: Int,on: Boolean) {
            calls.add("$note $on")
            if (stallSend && on) fire(3000)
        }
    }

    private fun session(executor: Executor = Executor { queue.add(it) }) =
        MidiSession(api,executor,{ delay,task -> timers.add(delay to task) },{ log.add(it) },
            { rx,tx -> ports = rx to tx },{ errors.add(it) })

    private fun drain() { while (queue.isNotEmpty()) queue.removeFirst().run() }
    private fun fire(delay: Long) = timers.filter { it.first == delay }.forEach { it.second() }
    private fun start(mode: MidiMode) = session().also {
        it.open(mode)
        drain()
        callback!!(device)
        drain()
    }

    @Test fun sendOnlyAndTestNote() {
        val s = start(MidiMode.SEND)
        assertEquals(false to true,ports)
        s.chord(listOf(60),true)
        drain()
        fire(350)
        drain()
        s.cancel("stop")
        drain()
        assertEquals(listOf("device","input","60 true","60 false","close input","close device"),calls)
        assertTrue(log.any { it.contains("← close inputPort · IllegalStateException") })
        fire(10000)
        assertTrue(errors.isEmpty())
    }

    @Test fun receiveOnly() {
        val s = start(MidiMode.RECEIVE)
        assertEquals(true to false,ports)
        s.cancel("stop")
        drain()
        assertEquals(listOf("device","output","connect","close output","close device"),calls)
    }

    @Test fun bothAndStaleNoteOff() {
        val s = start(MidiMode.BOTH)
        assertEquals(true to true,ports)
        s.chord(listOf(60),true)
        s.chord(listOf(60,64))
        drain()
        fire(350)
        drain()
        assertEquals("64 true",calls.last())
        s.cancel("stop")
        drain()
        assertEquals(listOf("60 false","64 false","close input","close output","close device"),calls.takeLast(5))
    }

    @Test fun failedConnectAllowsTransmission() {
        connectError = true
        start(MidiMode.BOTH)
        assertEquals(false to true,ports)
        assertTrue(log.any { it.contains("← connect · IllegalStateException") })
        assertTrue("close output" in calls)
    }

    @Test fun lateDeviceAfterCancel() {
        val s = session()
        s.open(MidiMode.BOTH)
        drain()
        s.cancel("cancel")
        callback!!(device)
        drain()
        assertNull(ports)
        assertEquals(listOf("device","close device"),calls)
    }

    @Test fun missingCallbackTimeout() {
        session().open(MidiMode.SEND)
        drain()
        fire(10000)
        callback!!(device)
        drain()
        assertTrue(errors.single().contains("ожидание callback openDevice"))
        assertEquals(listOf("device","close device"),calls)
    }

    @Test fun blockedPortDoesNotBlockTimerOrCallback() {
        val executor = Executors.newSingleThreadExecutor()
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        blocked = { entered.countDown(); resume.await(5,TimeUnit.SECONDS) }
        try {
            val s = session(executor)
            s.open(MidiMode.BOTH)
            executor.submit {}.get(2,TimeUnit.SECONDS)
            callback!!(device)
            assertTrue(entered.await(2,TimeUnit.SECONDS))
            fire(10000)
            assertTrue(errors.single().contains("openOutputPort"))
            assertTrue(log.any { it.contains("→ openOutputPort") })
            assertFalse(log.any { it.contains("← openOutputPort") })
            resume.countDown()
            executor.submit {}.get(2,TimeUnit.SECONDS)
            assertNull(ports)
            assertEquals(listOf("device","output","close output","close device"),calls)
        } finally { resume.countDown(); executor.shutdownNow() }
    }

    @Test fun sendTimeoutStopsChordAndReleasesNote() {
        val s = start(MidiMode.SEND)
        stallSend = true
        s.chord(listOf(60,64))
        drain()
        assertTrue(errors.single().contains("send Note On 60"))
        assertEquals(listOf("device","input","60 true","60 false","close input","close device"),calls)
    }

    @Test fun closeTimeoutIsLoggedWithoutRevivingSession() {
        val s = start(MidiMode.SEND)
        stallClose = true
        s.cancel("cancel")
        drain()
        assertTrue(log.any { it.contains("Тайм-аут 3 с · close inputPort") })
        assertEquals("close device",calls.last())
        assertFalse(s.cancel("again"))
    }
}
