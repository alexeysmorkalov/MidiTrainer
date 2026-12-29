package ru.miditrainer

import android.content.Context
import android.media.midi.*
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private typealias Session = MidiSession<MidiDevice,MidiOutputPort,MidiInputPort>

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("DEPRECATION")
class UsbMidi(context: Context, private val lost: () -> Unit, private val hit: (Attack) -> Unit) {
    private val manager by lazy { context.getSystemService(MidiManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    private val discovery = Dispatchers.IO.limitedParallelism(1).asExecutor()
    private val pool = Dispatchers.IO.limitedParallelism(4)
    private var session: Session? = null
    private var generation = 0
    private var watcher: MidiManager.DeviceCallback? = null
    private var selected = -1
    var devices by mutableStateOf(emptyList<MidiDeviceInfo>())
    var ready by mutableStateOf(false)
    var canSend by mutableStateOf(false)
    var connecting by mutableStateOf(false)
    var status by mutableStateOf("USB MIDI не подключён")
    var last by mutableStateOf("")
    var pedal by mutableStateOf(false)
    var journal by mutableStateOf("")
        private set
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val lines = java.util.ArrayDeque<String>()

    private fun log(message: String) {
        val line = "${LocalTime.now().format(time)} $message"
        main.post {
            if (lines.size == 200) lines.removeFirst()
            lines.addLast(line)
            journal = lines.joinToString("\n")
        }
    }

    private fun refresh(owner: MidiManager.DeviceCallback) {
        discovery.execute {
            try {
                val list = manager?.devices?.filter { it.type == MidiDeviceInfo.TYPE_USB }.orEmpty()
                main.post {
                    if (watcher === owner) {
                        devices = list
                        if (session == null && status in listOf("Поиск USB MIDI…","Нет USB MIDI · проверьте OTG","Выберите устройство")) {
                            status = if (list.isEmpty()) "Нет USB MIDI · проверьте OTG" else "Выберите устройство"
                        }
                    }
                }
            } catch (e: Exception) { log("getDevices · $e") }
        }
    }

    fun start() {
        if (watcher != null) return
        val owner = object : MidiManager.DeviceCallback() {
            override fun onDeviceAdded(info: MidiDeviceInfo) {
                if (watcher === this) refresh(this)
            }
            override fun onDeviceRemoved(info: MidiDeviceInfo) {
                if (watcher !== this) return
                if (selected == info.id) close("USB отключён")
                refresh(this)
            }
        }
        watcher = owner
        status = "Поиск USB MIDI…"
        discovery.execute {
            try {
                checkNotNull(manager).registerDeviceCallback(owner,main)
                refresh(owner)
            } catch (e: Exception) {
                log("registerDeviceCallback · $e")
                main.post { if (watcher === owner) status = "Нет доступа к MIDI" }
            }
        }
    }

    fun stop() {
        val owner = watcher ?: return
        watcher = null
        devices = emptyList()
        close("Приложение в фоне")
        discovery.execute {
            try { manager?.unregisterDeviceCallback(owner) }
            catch (e: Exception) { log("unregisterDeviceCallback · $e") }
        }
    }

    fun open(info: MidiDeviceInfo, mode: MidiMode) {
        if (watcher == null || connecting) return
        close()
        selected = info.id
        val epoch = generation
        connecting = true
        status = "Подключаем… · ${mode.label}"
        fun record(message: String) = log("#$epoch $message")
        record("Android API ${android.os.Build.VERSION.SDK_INT} · ${info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)} id=$selected · ${mode.label} · входов ${info.inputPortCount}, выходов ${info.outputPortCount}")
        val parser = MidiStream { s,key,value,ns ->
            main.post {
                if (generation == epoch && ready) {
                    val channel = (s and 15)+1
                    val type = s and 240
                    if (type == 176) pedal = value >= 64
                    if (type == 144) hit(Attack(ns/1e6,key,channel))
                    val label = when(type) { 144 -> "Note On"; 128 -> "Note Off"; else -> "CC64" }
                    last = "$label · $key · канал $channel · значение $value"
                }
            }
        }
        val api = object : MidiApi<MidiDevice,MidiOutputPort,MidiInputPort> {
            override fun openDevice(callback: (MidiDevice?) -> Unit) {
                checkNotNull(manager).openDevice(info,{ callback(it) },null)
            }
            override fun openOutputPort(device: MidiDevice) =
                if (info.outputPortCount > 0) device.openOutputPort(0) else null
            override fun connect(port: MidiOutputPort) {
                port.connect(object : MidiReceiver() {
                    override fun onSend(data: ByteArray, offset: Int, count: Int, timestamp: Long) {
                        parser.accept(data,offset,count,if (timestamp > 0) timestamp else System.nanoTime())
                    }
                })
            }
            override fun openInputPort(device: MidiDevice) =
                if (info.inputPortCount > 0) device.openInputPort(0) else null
            override fun send(port: MidiInputPort, note: Int, on: Boolean) {
                port.send(byteArrayOf((if (on) 0x90 else 0x80).toByte(),note.toByte(),if (on) 56 else 0),0,3)
            }
        }
        val next = Session(api,pool.limitedParallelism(1).asExecutor(),
            { ms, action -> main.postDelayed({ action() },ms) },::record,
            { rx,tx -> main.post {
                if (generation == epoch) {
                    connecting = false
                    ready = rx
                    canSend = tx
                    status = "Приём: ${if (rx) "открыт" else "нет"} · передача: ${if (tx) "открыта" else "нет"}"
                    record(status)
                }
            } },
            { error -> main.post { if (generation == epoch) close(error) } })
        session = next
        next.open(mode)
    }

    fun beginChord(notes: List<Int>): Boolean {
        if (!canSend) return false
        session?.chord(notes)
        return true
    }

    fun endChord() { session?.endChord() }

    fun testNote() {
        if (!canSend) return
        last = "Тест C4 · проверьте звук Yamaha и журнал"
        session?.chord(listOf(60),test = true)
    }

    fun close(reason: String = "MIDI отключён") {
        generation++
        selected = -1
        session?.cancel(reason)
        session = null
        connecting = false
        val notify = ready || canSend
        ready = false
        canSend = false
        pedal = false
        last = ""
        status = reason
        if (notify) lost()
    }
}
