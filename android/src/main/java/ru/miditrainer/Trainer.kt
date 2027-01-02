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
    private var window = uid()
    private var done = ""
    var voice by mutableStateOf(VoiceLink())
        private set

    fun voiceAccess(enable: Boolean) {
        window = uid()
        voice = if (enable && remote && online && drill == null) VoiceLink(uid()) else VoiceLink()
    }

    var hints by mutableStateOf(Hints.entries.firstOrNull { it.name == prefs.getString("hints",null) } ?: Hints.OCTAVE)
        private set
    var keyboard by mutableStateOf(prefs.getBoolean("keyboard",false))
        private set

    fun display(next: Hints, showKeys: Boolean) {
        hints = next
        keyboard = showKeys
        prefs.edit().putString("hints",next.name).putBoolean("keyboard",showKeys).apply()
    }

    fun startLocal() {
        if (pieceMode || (current.score.duet && !duetReady) || standPractice(keyboard,useMidi)) start(listen = true, mode = "practice")
        else start()
    }

    var remote by mutableStateOf(prefs.getBoolean("remote",false))
        private set
    private fun activeWindow() = if (remote && drill == null) window else ""

    fun allowControl(enabled: Boolean) {
        window = uid()
        remote = enabled
        if (!enabled) voiceAccess(false)
        prefs.edit().putBoolean("remote",enabled).apply()
    }

    private fun control(order: Order): String {
        if (!order.allowed(activeWindow(),running)) return "Команда устарела"
        if (order.action == "tempo") {
            if (playMode != "bass" || order.setup.score != setup.score) return "Бас остановлен"
            queueTempo(order.setup.bpm,order.id)
            return "Темп со следующего такта"
        }
        if (order.action == "stop") {
            stop("Остановлено преподавателем")
            done = order.id
            return "Остановлено преподавателем"
        }
        if (order.action == "start" && order.setup.score.duet && !duetReady) {
            window = uid()
            return "Для оценки двух рук подключите MIDI"
        }
        configure(order.setup,order.id)
        selection = order.range
        start(goals = order.goals, loop = order.loop, listen = order.action == "demo",command = order.id, repeats = order.repeats, mode = order.mode, bars = order.bars, guide = order.guide)
        return "Запуск преподавателем"
    }

    private var ack = prefs.getString("assignment","").orEmpty()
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
    val blues = Exercise.parse(JSONObject(app.assets.open("blues.json").bufferedReader().use { it.readText() }))
    var selection by mutableStateOf<IntRange?>(null)
        private set
    var looping by mutableStateOf(false)
        private set
    val pieceMode get() = current.score.bars > 4 || selection != null
    fun select(range: IntRange?) {
        if (running || drill != null) return
        if (range != null && (range.isEmpty() || range.first < 1 || range.last > setup.score.bars)) return
        selection = range
        window = uid()
        result = null
        duetSummary = null
        summary = ""
    }
    val duetCheck = Exercise.parse(JSONObject(app.assets.open("duet.json").bufferedReader().use { it.readText() }))
    var chosenGuide by mutableStateOf(Guide.BOTH)
    var playingGuide by mutableStateOf(Guide.BOTH)
        private set
    val sample = Exercise.parse(JSONObject(app.assets.open("steps.json").bufferedReader().use { it.readText() }))
    var received by mutableStateOf(prefs.getString("received",null)?.let { Exercise.parse(JSONObject(it)) })
    var setup by mutableStateOf(Setup(prefs.getString("task","pulse")!!, prefs.getInt("bpm",60),
        prefs.getString("exercise",null)?.let { Exercise.parse(JSONObject(it)) }))
    val bass = Exercise.parse(JSONObject(app.assets.open("bass.json").bufferedReader().use { it.readText() }))
    var drill by mutableStateOf<Drill?>(null)
        private set
    val current get() = drill?.setup ?: setup
    private var fullResult: Result? = null
    private var fullSummary = ""
    private var lastMark: PracticeMark? = null
    var comparison by mutableStateOf("")
        private set
    var demo by mutableStateOf(false)
    private var ready = false
    private var external = false
    var running by mutableStateOf(false)
    var playMode by mutableStateOf("")
        private set
    var answering by mutableStateOf(false)
        private set
    var demoPlays by mutableIntStateOf(1)
        private set
    var practiceBars by mutableIntStateOf(0)
        private set
    var demoPass by mutableIntStateOf(1)
        private set
    var beat by mutableIntStateOf(-4)
    var summary by mutableStateOf(prefs.getString("summary","").orEmpty())
    var result by mutableStateOf<Result?>(null)
    internal var duetSummary by mutableStateOf<DuetReport?>(null)
        private set
    val duetReady get() = useMidi && midi.ready
    var useMidi by mutableStateOf(false)
    val midi = UsbMidi(app, {
        if ((useMidi || external) && running) stop("Потерян MIDI · попытка отменена")
        useMidi = false
    }, { if (useMidi) record(it) })

    fun configure(next: Setup, assignment: String = "") {
        if (running) return
        window = uid()
        ack = assignment
        if (assignment.isNotEmpty() && next.exercise != null) {
            received = next.exercise
            prefs.edit().putString("received",next.exercise.json().toString()).apply()
        }
        drill = null
        fullResult = null
        fullSummary = ""
        comparison = ""
        selection = null
        setup = next
        result = null
        duetSummary = null
        summary = ""
        prefs.edit().remove("summary").putString("assignment",ack)
            .putString("exercise",next.exercise?.json()?.toString()).putString("task", next.task).putInt("bpm", next.bpm).apply()
    }

    fun focus(bar: Int?) {
        if (running) return
        window = uid()
        if (bar == null) {
            if (drill == null) return
            drill = null
            result = fullResult
            summary = fullSummary
        } else {
            if (drill == null) {
                fullResult = result
                fullSummary = summary
            }
            drill = setup.drill(bar)
            result = null
            summary = ""
        }
    }

    private var bassQueue: BassQueue? = null
    var pendingBpm by mutableIntStateOf(0)
        private set
    private fun queueTempo(bpm: Int, id: String = "") {
        val queue = bassQueue ?: return
        if (pendingBpm != 0 || (id.isNotEmpty() && done == id)) return
        pendingBpm = bpm
        val next = setup.copy(bpm=bpm)
        viewModelScope.launch {
            val audio = withContext(Dispatchers.Default) { BassAudio(next,id) }
            if (queue === bassQueue) queue.pending = audio
        }
    }

    private suspend fun playBass(initial: Setup, command: String) {
        val queue = BassQueue(withContext(Dispatchers.Default) { BassAudio(initial,command) })
        bassQueue = queue
        val stream = BassTrack()
        try {
            queue.fill(0,stream::write)
            stream.play()
            var previous: BassAudio? = null
            var lastHead = 0L
            var lastProgress = SystemClock.elapsedRealtime()
            while (currentCoroutineContext().isActive) {
                val head = stream.head()
                if (head != lastHead) {
                    lastProgress = SystemClock.elapsedRealtime()
                    lastHead = head
                }
                check(SystemClock.elapsedRealtime()-lastProgress < 3000)
                val bar = queue.audible(head)
                if (previous !== bar.audio && head > 0) {
                    previous = bar.audio
                    setup = bar.audio.setup
                    pendingBpm = 0
                    if (bar.audio.command.isNotEmpty()) done = bar.audio.command
                    prefs.edit().putInt("bpm",setup.bpm).apply()
                }
                beat = bar.cursor(head)
                queue.fill(head,stream::write)
                delay(10)
            }
        } finally { stream.release() }
    }

    fun tempo(bpm: Int) {
        if (playMode == "bass" && bpm in 40..140) {
            queueTempo(bpm)
            return
        }
        if (running || bpm !in 40..140) return
        val part = drill
        if (part == null) {
            val range = selection
            configure(setup.copy(bpm = bpm))
            selection = range
        }
        else {
            drill = part.copy(setup = part.setup.copy(bpm = bpm))
            result = null
            summary = ""
        }
    }

    fun link(raw: String): Boolean {
        val (key,next) = runCatching { parseLink(raw) }.getOrNull() ?: return false
        voiceAccess(false)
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
        allowControl(false)
        consent(false)
        prefs.edit().remove("assignment").remove("token").remove("pending").apply()
    }

    fun resume() {
        window = uid()
        midi.start()
        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            while (isActive) {
                val key = token
                if (key.isNotEmpty()) {
                    try {
                        val sent = SystemClock.elapsedRealtime()
                        val sentVoice = voice
                        val sentWindow = activeWindow()
                        val body = heartbeat(tab,ack,setup,running,duetReady,
                            sentWindow,done,sending && pending.size < 24,demo,
                            sentVoice.request,sentVoice.connected,demoPlays,playMode,playingGuide,selection,looping)
                        val (code,json) = withContext(Dispatchers.IO) { transport.post("lesson-control",key,body) }
                        if (key == token) {
                            online = code == 200
                            connection = when (code) {
                                409 -> "Канал занят · закройте веб-урок и подождите 10 с"
                                200 -> {
                                    val response = JSONObject(json)
                                    val current = sentVoice.request == voice.request && sentWindow == activeWindow()
                                    voice = voice.update(sentVoice.request,response)
                                    val order = if (current) pendingOrder(response,tab,ack,SystemClock.elapsedRealtime()-sent) else null
                                    when {
                                        order == null -> if (remote && drill == null) "На связи · управление включено" else "Планшет на связи"
                                        order.action.isNotEmpty() -> control(order)
                                        running -> "Задание после попытки"
                                        else -> {
                                            configure(order.setup,order.id)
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
                delay(if (remote && linked) 1000 else 2000)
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
        if (!running || !ready || demo || attacks.size >= 1000) return
        val at = (track?.position() ?: return) + a.ms - System.nanoTime()/1e6
        val margin = if (current.score.duet) current.period/2 else current.unitMs/2
        if (at >= -margin && at < current.score.beats*current.unitMs - current.unitMs/2) attacks.add(a.copy(ms=at))
    }

    fun stop(reason: String = "Попытка остановлена") {
        window = uid()
        playJob?.cancel()
        bassQueue = null
        pendingBpm = 0
        if (external) midi.endChord()
        ready = false
        external = false
        demo = false
        playMode = ""
        looping = false
        practiceBars = 0
        answering = false
        track?.stop()
        track = null
        running = false
        summary = reason
    }

    fun start(listen: Boolean = false, yamaha: Boolean = false, command: String = "", repeats: Int = 1, mode: String = "", bars: Int = 0,
              guide: Guide = chosenGuide, loop: Boolean = false, goals: VelocityGoals = VelocityGoals()) {
        val stream = (pieceMode || loop) && bars == 0
        if (stream && (!listen || yamaha || mode !in listOf("","practice"))) return
        if (loop && repeats != 1) return
        if (current.score.duet && ((!listen && !duetReady) || yamaha)) return
        val practice = mode == "practice"
        if (bars != 0 && (!practice || bars !in 1..4)) return
        if (mode.isNotEmpty() && (!listen || yamaha)) return
        if (mode=="bass" && (current.score.hand!="left" || drill!=null)) return
        if (repeats !in 1..MAX_PLAYS || (repeats > 1 && (!listen || yamaha))) return
        if (running || (!practice && useMidi && !midi.ready)) return
        if (yamaha && (!listen || !midi.canSend)) return
        window = uid()
        val selected = when {
            practice -> Guide.NONE
            current.score.duet -> guide
            else -> Guide.BOTH
        }
        looping = loop
        playingGuide = selected
        practiceBars = bars
        playMode = mode
        answering = false
        demoPlays = repeats
        demoPass = 1
        demo = listen
        external = yamaha
        val assignment = ack
        attacks.clear()
        result = null
        duetSummary = null
        summary = ""
        if (pending.isEmpty()) delivery = ""
        beat = -4
        running = true
        val setup = current
        val timeline = Playback(setup,repeats,mode == "echo",bars)
        val sound = ClickTrack(setup)
        track = sound
        playJob = viewModelScope.launch {
            try {
                if (mode=="bass") {
                    playBass(setup,command)
                    return@launch
                }
                if (stream) {
                    val piece = Piece(setup,selection ?: 1..setup.score.bars,repeats,loop)
                    piece.play(selected) { position, pass ->
                        beat = position
                        demoPass = pass
                        if (command.isNotEmpty()) done = command
                    }
                    stop(if (practice) "Практика завершена · без оценки" else "Образец завершён")
                    return@launch
                }
                val samples = withContext(Dispatchers.Default) {
                    withWarmup(renderAudio(setup, listen && !yamaha && !practice, repeats, timeline.echo, practice, bars, selected))
                }
                sound.play(samples)
                ready = true
                if (command.isNotEmpty()) done = command
                var lastStep = -1
                val deadline = SystemClock.elapsedRealtime() + timeline.durationMs.toLong() + 2000
                while (true) {
                    val ms = sound.position()
                    val pos = ms / (if (ms < 0) setup.period else setup.period / timeline.division)
                    if (pos >= timeline.beats) break
                    check(SystemClock.elapsedRealtime() < deadline)
                    val indexBeat = floor(pos).toInt().coerceAtLeast(-4)
                    beat = timeline.localBeat(indexBeat)
                    demoPass = timeline.pass(indexBeat)
                    answering = timeline.answering(indexBeat)
                    if (yamaha && pos >= 0) {
                        val index = setup.score.starts.indexOfLast { it <= beat }
                        val step = setup.score.steps[index]
                        val off = setup.score.starts[index] + 0.9*setup.score.length(index)
                        if (index != lastStep) {
                            midi.endChord()
                            if (pos < off && !midi.beginChord(step.notes)) {
                                stop("Ошибка отправки на MIDI-выход")
                                return@launch
                            }
                            lastStep = index
                        }
                        if (pos >= off) midi.endChord()
                    }
                    delay(12)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { stop("Проверьте доступность звука"); return@launch }
            if (listen) {
                stop(if (practice) "Практика завершена · без оценки" else "Образец завершён · теперь можно сыграть")
                return@launch
            }
            ready = false
            sound.stop()
            track = null
            running = false
            window = uid()
            val id = command.ifEmpty { uid() }
            val payload = if (setup.score.duet) {
                val report = duetReport(setup,attacks,duetReady,demo,goals,id)
                if (report == null) {
                    summary = "Нет нажатий MIDI · без оценки"
                    return@launch
                }
                duetSummary = report
                summary = "${setup.bpm} BPM · обе руки · ±80 мс"
                report.payload(assignment)
            } else {
                val score = evaluate(setup,attacks)
                result = score
                summary = "${setup.bpm} BPM · " + score.summary
                if (drill != null) return@launch
                val mark = PracticeMark(setup,useMidi,score.inTime())
                comparison = mark.compare(lastMark)
                lastMark = mark
                score.payload(setup,if (useMidi) "midi" else "screen",id=id,assignment=assignment)
            }
            val edit = prefs.edit().putString("summary",summary.takeUnless { setup.score.duet })
            if (linked && sending) {
                if (pending.size < 24) {
                    pending.add(payload)
                    edit.putString("pending",pending.joinToString("\n"))
                    delivery = "В очереди на отправку: ${pending.size}"
                } else delivery = "Очередь заполнена · новая сводка только на экране"
            }
            edit.apply()
        }
    }
}
