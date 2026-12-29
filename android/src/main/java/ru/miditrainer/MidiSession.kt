package ru.miditrainer

import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

enum class MidiMode(val label: String) {
    SEND("Только передача"), RECEIVE("Только приём"), BOTH("Оба направления")
}

interface MidiApi<D : Closeable, R : Closeable, T : Closeable> {
    fun openDevice(callback: (D?) -> Unit)
    fun openOutputPort(device: D): R?
    fun connect(port: R)
    fun openInputPort(device: D): T?
    fun send(port: T, note: Int, on: Boolean)
}

// One serial queue owns all handles. The independent timer never waits for a driver lock.
class MidiSession<D : Closeable, R : Closeable, T : Closeable>(
    private val api: MidiApi<D,R,T>,
    private val worker: Executor,
    private val after: (Long, () -> Unit) -> Unit,
    private val log: (String) -> Unit,
    private val opened: (Boolean, Boolean) -> Unit,
    private val failed: (String) -> Unit
) {
    private val active = AtomicBoolean(true)
    private val waiting = AtomicBoolean(true)
    @Volatile private var phase = "очередь openDevice"
    private var device: D? = null
    private var receive: R? = null
    private var transmit: T? = null
    private val playing = mutableSetOf<Int>()
    private var sequence = 0

    private fun <V> trace(name: String, block: () -> V): V {
        phase = name
        val start = System.nanoTime()
        fun elapsed() = (System.nanoTime()-start)/1000000
        log("→ $name")
        try {
            val result = block()
            log("← $name · ${if (result == null) "null" else "OK"} · ${elapsed()} мс")
            return result
        } catch (e: Exception) {
            log("← $name · ${e.javaClass.simpleName} ${e.message.orEmpty().take(160)} · ${elapsed()} мс")
            throw e
        }
    }

    fun open(mode: MidiMode) {
        after(10000) {
            if (waiting.compareAndSet(true,false)) fail("Тайм-аут 10 с · $phase")
        }
        runActive {
            trace("openDevice") {
                api.openDevice { d ->
                    log("callback openDevice · ${if (d == null) "null" else "OK"}")
                    worker.execute {
                        if (!active.get() || device != null) {
                            log("callback устарел")
                            if (d != null && d !== device) release("late device",d)
                        } else {
                            device = d
                            if (d == null) fail("openDevice вернул null")
                            else configure(d,mode)
                        }
                    }
                }
            }
            phase = "ожидание callback openDevice"
        }
    }

    private fun configure(d: D, mode: MidiMode) {
        if (mode != MidiMode.SEND && active.get()) {
            val port = runCatching { trace("openOutputPort(0)") { api.openOutputPort(d) } }.getOrNull()
            if (port != null) {
                receive = port
                if (!active.get()) return
                try { trace("connect") { api.connect(port) } }
                catch (_: Exception) {
                    receive = null
                    release("outputPort",port)
                }
            }
        }
        if (mode != MidiMode.RECEIVE && active.get()) {
            transmit = runCatching { trace("openInputPort(0)") { api.openInputPort(d) } }.getOrNull()
        }
        if (!waiting.compareAndSet(true,false) || !active.get()) return
        if (receive == null && transmit == null) fail("Порты недоступны · см. журнал")
        else opened(receive != null,transmit != null)
    }

    private fun runActive(block: () -> Unit) {
        worker.execute {
            if (active.get()) try { block() }
            catch (_: Exception) { fail("Ошибка MIDI · $phase") }
        }
    }

    private fun send(note: Int, on: Boolean) {
        val port = transmit ?: return
        val pending = AtomicBoolean(true)
        val name = "send ${if (on) "Note On" else "Note Off"} $note"
        after(3000) {
            if (pending.compareAndSet(true,false)) {
                if (active.get()) fail("Тайм-аут 3 с · $name") else log("Тайм-аут · $name")
            }
        }
        try { trace(name) { api.send(port,note,on) } }
        finally { pending.set(false) }
    }

    private fun silence() {
        sequence++
        for (note in playing.toList()) {
            try { send(note,false); playing.remove(note) }
            catch (_: Exception) { fail("Ошибка Note Off") }
        }
    }

    fun chord(notes: List<Int>, test: Boolean = false) = runActive {
        silence()
        val serial = sequence
        for (note in notes) {
            if (!active.get()) return@runActive
            playing.add(note)
            send(note,true)
        }
        if (test) after(350) { runActive { if (serial == sequence) silence() } }
    }

    fun endChord() = runActive { silence() }

    private fun release(label: String, resource: Closeable) {
        val done = AtomicBoolean(false)
        after(3000) { if (!done.get()) log("Тайм-аут 3 с · close $label") }
        try { trace("close $label") { resource.close() } }
        catch (_: Exception) { /* logged, continue releasing other handles */ }
        finally { done.set(true) }
    }

    private fun fail(reason: String) {
        if (cancel(reason)) failed(reason)
    }

    fun cancel(reason: String): Boolean {
        if (!active.compareAndSet(true,false)) return false
        waiting.set(false)
        log(reason)
        worker.execute {
            silence()
            transmit?.let { release("inputPort",it) }
            receive?.let { release("outputPort",it) }
            device?.let { release("device",it) }
            transmit = null
            receive = null
            device = null
        }
        return true
    }
}
