package ru.miditrainer

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONObject
import kotlin.math.floor

class Trainer(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("lesson", 0)
    private val transport = Transport()
    private val tab = uid()
    private var ack = ""
    private var syncJob: Job? = null
    private var playJob: Job? = null
    private var track: ClickTrack? = null
    private val attacks = mutableListOf<Attack>()
    private var token = prefs.getString("token","").orEmpty()
    private val pending = prefs.getString("pending","").orEmpty().lines().filter { it.isNotBlank() }.toMutableList()
    var linked by mutableStateOf(token.isNotEmpty())
    var online by mutableStateOf(false)
    var connection by mutableStateOf("Локальное занятие")
    var sending by mutableStateOf(prefs.getBoolean("sending",false))
    var delivery by mutableStateOf(if (pending.isEmpty()) "" else "Сводка ожидает отправки")
    var setup by mutableStateOf(Setup(prefs.getString("task","pulse")!!, prefs.getInt("bpm",60)))
    var running by mutableStateOf(false)
    var beat by mutableIntStateOf(-4)
    var summary by mutableStateOf(prefs.getString("summary","").orEmpty())
    var result by mutableStateOf<Result?>(null)
    var useMidi by mutableStateOf(false)
    val midi = UsbMidi(app, {
        if (useMidi && running) stop("Потерян MIDI · попытка отменена")
        useMidi = false
    }, { if (useMidi) record(it) })

    fun configure(next: Setup) {
        if (running) return
        setup = next
        result = null
        summary = ""
        prefs.edit().remove("summary").putString("task", next.task).putInt("bpm", next.bpm).apply()
    }

    fun link(raw: String): Boolean {
        val (key,next) = runCatching { parseLink(raw) }.getOrNull() ?: return false
        token = key
        prefs.edit().putString("token", key).apply()
        configure(next)
        linked = true
        connection = "Подключаемся…"
        return true
    }

    fun consent(enabled: Boolean) {
        sending = enabled
        prefs.edit().putBoolean("sending",enabled).apply()
    }

    fun unlink() {
        token = ""
        linked = false
        ack = ""
        online = false
        connection = "Локальное занятие"
        pending.clear()
        delivery = ""
        consent(false)
        prefs.edit().remove("token").remove("pending").apply()
    }

    fun resume() {
        midi.start()
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            while (isActive) {
                val key = token
                if (key.isNotEmpty()) {
                    try {
                        val sent = SystemClock.elapsedRealtime()
                        val body = heartbeat(tab,ack,setup,running,useMidi)
                        val (code,json) = withContext(Dispatchers.IO) { transport.post("lesson-control",key,body) }
                        if (key == token) {
                            online = code == 200
                            connection = when (code) {
                                409 -> "Канал занят · закройте веб-урок и подождите 10 с"
                                200 -> {
                                    val order = pendingOrder(JSONObject(json),tab,ack,SystemClock.elapsedRealtime()-sent)
                                    when {
                                        order == null -> "Планшет на связи"
                                        running -> "Задание после попытки"
                                        else -> {
                                            configure(order.setup)
                                            ack = order.id
                                            "Задание принято"
                                        }
                                    }
                                }
                                else -> "Ошибка связи · $code"
                            }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        if (key == token) { online = false; connection = "Нет связи · доступен локальный урок" }
                    }
                    val body = pending.firstOrNull()
                    if (sending && key == token && body != null) {
                        val status = try {
                            withContext(Dispatchers.IO) { transport.post("lessons",key,body).first }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { 0 }
                        if (key == token && pending.firstOrNull() == body) {
                            if (status == 201 || status == 204) {
                                pending.removeAt(0)
                                prefs.edit().putString("pending",pending.joinToString("\n")).apply()
                                delivery = if (pending.isEmpty()) "Сводки отправлены · скажите «Готово»"
                                    else "Осталось отправить: ${pending.size}"
                            } else delivery = "Сводка сохранена · повторим отправку"
                        }
                    }
                }
                delay(2000)
            }
        }
    }

    fun pause() {
        syncJob?.cancel()
        online = false
        if (running) stop("Занятие прервано · результат не отправлен")
        midi.stop()
    }

    fun press(vararg notes: Int) {
        if (useMidi) return
        val now = System.nanoTime()/1e6
        notes.forEach { record(Attack(now,it)) }
    }

    private fun record(a: Attack) {
        if (!running || attacks.size >= 1000) return
        val at = (track?.position() ?: return) + a.ms - System.nanoTime()/1e6
        if (at >= -0.5*setup.period && at < 11.5*setup.period) attacks.add(a.copy(ms=at))
    }

    fun stop(reason: String = "Попытка остановлена") {
        playJob?.cancel()
        track?.stop()
        track = null
        running = false
        summary = reason
    }

    fun start() {
        if (running || (useMidi && !midi.ready)) return
        attacks.clear()
        result = null
        summary = ""
        if (pending.isEmpty()) delivery = ""
        beat = -4
        running = true
        val sound = ClickTrack(setup)
        track = sound
        playJob = viewModelScope.launch {
            try {
                sound.play()
                val deadline = SystemClock.elapsedRealtime() + (setup.period*16).toLong() + 2000
                while (true) {
                    val pos = sound.position() / setup.period
                    if (pos >= 11.5) break
                    check(SystemClock.elapsedRealtime() < deadline)
                    beat = floor(pos).toInt().coerceIn(-4,11)
                    delay(12)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { stop("Проверьте доступность звука"); return@launch }
            sound.stop()
            track = null
            running = false
            val score = evaluate(setup,attacks)
            result = score
            summary = "${setup.bpm} BPM · " + score.summary
            val edit = prefs.edit().putString("summary",summary)
            if (linked && sending) {
                if (pending.size < 24) {
                    pending.add(score.payload(setup,if (useMidi) "midi" else "screen"))
                    edit.putString("pending",pending.joinToString("\n"))
                    delivery = "В очереди на отправку: ${pending.size}"
                } else delivery = "Очередь заполнена · новая сводка только на экране"
            }
            edit.apply()
        }
    }
}
