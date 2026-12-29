package ru.miditrainer

import android.content.Context
import android.media.midi.*
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*

class UsbMidi(context: Context, private val lost: () -> Unit, private val hit: (Attack) -> Unit) {
    private val manager = context.getSystemService(MidiManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var device: MidiDevice? = null
    private var fromPiano: MidiOutputPort? = null
    private var toPiano: MidiInputPort? = null
    private var generation = 0
    private var watching = false
    private var selected = -1
    private var sounding = false
    var devices by mutableStateOf(emptyList<MidiDeviceInfo>())
    var ready by mutableStateOf(false)
    var canSend by mutableStateOf(false)
    var status by mutableStateOf("USB MIDI не подключён")
    var last by mutableStateOf("")
    var pedal by mutableStateOf(false)
    private val callback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) = refresh()
        override fun onDeviceRemoved(info: MidiDeviceInfo) {
            if (info.id == selected) close()
            refresh()
        }
    }

    @Suppress("DEPRECATION")
    fun refresh() {
        if (!watching) return
        devices = manager?.devices?.filter { it.type == MidiDeviceInfo.TYPE_USB }.orEmpty()
        if (selected == -1) status = when {
            manager == null -> "MIDI API недоступен"
            devices.isEmpty() -> "Нет USB MIDI · проверьте OTG"
            else -> "Выберите устройство"
        }
    }

    @Suppress("DEPRECATION")
    fun start() {
        if (watching) return
        watching = true
        runCatching { manager?.registerDeviceCallback(callback, main); refresh() }
            .onFailure { status = "Нет доступа к MIDI" }
    }

    fun stop() {
        watching = false
        runCatching { manager?.unregisterDeviceCallback(callback) }
        close()
    }

    fun open(info: MidiDeviceInfo) {
        close()
        selected = info.id
        val epoch = generation
        status = "Подключаем…"
        try {
            manager?.openDevice(info, { d ->
                if (epoch != generation) {
                    runCatching { d?.close() }
                } else if (d == null) {
                    close()
                    status = "Не удалось открыть MIDI"
                } else {
                    device = d
                    val parser = MidiStream { s, key, value, ns ->
                        main.post {
                            if (generation == epoch) {
                                val channel = (s and 15) + 1
                                val type = s and 240
                                if (type == 176) pedal = value >= 64
                                if (type == 144) hit(Attack(ns / 1e6, key, channel))
                                val label = when(type) { 144 -> "Note On"; 128 -> "Note Off"; else -> "CC64" }
                                last = "$label · $key · канал $channel · значение $value"
                            }
                        }
                    }
                    fromPiano = runCatching {
                        if (info.outputPortCount > 0) d.openOutputPort(0) else null
                    }.getOrNull()
                    fromPiano?.connect(object : MidiReceiver() {
                        override fun onSend(data: ByteArray, offset: Int, count: Int, timestamp: Long) {
                            parser.accept(data, offset, count, if (timestamp > 0) timestamp else System.nanoTime())
                        }
                    })
                    toPiano = runCatching {
                        if (info.inputPortCount > 0) d.openInputPort(0) else null
                    }.getOrNull()
                    ready = fromPiano != null
                    canSend = toPiano != null
                    status = "Приём: ${if (ready) "открыт" else "нет"} · передача: ${if (canSend) "открыта" else "нет"}"
                }
            }, main)
        } catch (_: Exception) {
            close()
            status = "Ошибка открытия MIDI"
        }
    }

    private val playing = mutableSetOf<Int>()

    fun beginChord(notes: List<Int>): Boolean {
        val port = toPiano ?: return false
        silence()
        return runCatching {
            for (note in notes) {
                playing.add(note)
                port.send(byteArrayOf(0x90.toByte(),note.toByte(),56),0,3)
            }
        }.isSuccess
    }

    fun endChord() {
        for (note in playing) {
            runCatching { toPiano?.send(byteArrayOf(0x80.toByte(),note.toByte(),0),0,3) }
        }
        playing.clear()
    }

    fun testNote() {
        val port = toPiano ?: return
        if (sounding) return
        runCatching {
            port.send(byteArrayOf(0x90.toByte(),60,56),0,3)
            sounding = true
            last = "Отправлена C4 · проверьте звук Yamaha"
            main.postDelayed({ if (port === toPiano) silence() }, 350)
        }.onFailure { last = "Ошибка передачи" }
    }

    private fun silence() {
        if (sounding) runCatching { toPiano?.send(byteArrayOf(0x80.toByte(),60,0),0,3) }
            .onFailure { last = "Ошибка Note Off" }
        sounding = false
    }

    fun close() {
        generation++
        selected = -1
        endChord()
        silence()
        listOf(fromPiano, toPiano, device).forEach { runCatching { it?.close() } }
        fromPiano = null
        toPiano = null
        device = null
        if (ready || canSend) lost()
        ready = false
        canSend = false
        pedal = false
        last = ""
        status = "MIDI отключён"
    }
}
