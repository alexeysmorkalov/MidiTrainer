package ru.miditrainer

import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.UUID
import java.time.Instant
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

fun uid() = UUID.randomUUID().toString().replace("-", "")
const val HOST = "https://midi.xxxxxxxl.ru:8443"
val tasks = mapOf("pulse" to "Ровный пульс", "transition" to "Переход к аккорду")

data class Setup(val task: String = "pulse", val bpm: Int = 60, val exercise: Exercise? = null) {
    init {
        require(bpm in 40..140)
        require(if (exercise == null) task in tasks else task == "custom")
    }
    val period get() = 60000.0 / bpm
    val unitMs get() = period / score.division
    val score = exercise ?: Exercise(task,1,tasks.getValue(task),"right",List(12) {
        Step(if (task == "transition" && it >= 8) listOf(60,64,67) else listOf(60))
    })
}

fun parseLink(text: String): Pair<String, Setup> {
    val uri = URI(text.trim())
    require(uri.scheme == "https" && uri.host == "midi.xxxxxxxl.ru" && uri.port == 8443 &&
        uri.userInfo == null && uri.path == "/lesson" && uri.query == null)
    val params = uri.rawFragment.split("&").associate { it.substringBefore("=") to it.substringAfter("=") }
    val token = params.getValue("send")
    require(token.matches(Regex("[0-9a-f]{64}")))
    return token to Setup(params.getValue("task"), params.getValue("bpm").toInt())
}

data class Attack(val ms: Double, val note: Int, val channel: Int = 1, val velocity: Int? = null) {
    init { require(velocity == null || velocity in 1..127) }
}
data class Result(val offsets: List<Int?>, val extra: Int, val wrong: Int, val mistake: Correction? = null) {
    val summary: String get() {
        val hits = offsets.filterNotNull()
        val mean = if (hits.isEmpty()) "" else " · ошибка " + hits.map { abs(it) }.average().roundToInt() + " мс"
        return "В ритме ${hits.count { abs(it) <= 80 }}/${offsets.size} · пропусков ${offsets.size-hits.size} · лишних $extra (неверных $wrong)$mean"
    }
    fun payload(setup: Setup, source: String, id: String = uid(), assignment: String = "") = JSONObject()
        .put("id", id).put("source", source).put("task", setup.task).put("bpm", setup.bpm)
        .put("offsetsMs", JSONArray(offsets.map { it ?: JSONObject.NULL }))
        .put("extra", extra).put("wrong", wrong).apply {
            if (assignment.isNotEmpty()) put("assignmentId",assignment)
            setup.exercise?.let {
                if (it.rhythm.isNotEmpty()) put("rhythm",it.rhythm)
                put("exerciseId",it.id).put("revision",it.revision).put("targets",JSONArray(it.targets))
            }
        }.toString()
}

fun evaluate(setup: Setup, attacks: List<Attack>): Result {
    val score = setup.score
    val offsets = MutableList<Int?>(score.targets.size) { null }
    val period = setup.unitMs
    val groups = mutableListOf<MutableList<Attack>>()
    for (a in attacks.sortedBy { it.ms }) {
        val beat = (a.ms / period).roundToInt()
        if (beat !in 0 until score.beats) continue
        val group = groups.lastOrNull()
        val first = group?.first()
        if (first != null && a.ms-first.ms <= 90 && a.channel == first.channel &&
            beat == (first.ms / period).roundToInt() && group.none { it.note == a.note }) {
            group.add(a)
        } else groups.add(mutableListOf(a))
    }
    var wrong = 0
    var mistake: Correction? = null
    for (group in groups) {
        val at = group.first().ms
        val beat = (at / period).roundToInt()
        val i = score.targets.indexOf(beat)
        val expected = score.at(beat).notes
        if (i < 0 || group.map { it.note }.sorted() != expected) {
            if (mistake == null) mistake = wrongAttack(score,beat,group.map { it.note }.sorted())
            wrong++
            continue
        }
        if (offsets[i] != null && mistake == null) mistake = Correction(beat,"Лишний повтор. Сыграйте один раз.")
        val error = (at - beat * period).roundToInt()
        if (abs(error) < abs(offsets[i] ?: Int.MAX_VALUE)) offsets[i] = error
    }
    return Result(offsets, groups.size - offsets.count { it != null }, wrong, mistake)
}

data class Order(val id: String, val setup: Setup, val action: String = "", val window: String = "", val repeats: Int = 1, val mode: String = "", val bars: Int = 0, val cancelStart: String = "", val guide: Guide = Guide.BOTH, val range: IntRange? = null, val loop: Boolean = false, val goals: VelocityGoals = VelocityGoals()) {
    fun allowed(currentWindow: String, running: Boolean): Boolean =
        action in listOf("start","demo","stop","tempo") && window.isNotEmpty() &&
            window == currentWindow && (running == (action == "stop" || action == "tempo") ||
                (action == "stop" && !running && cancelStart.isNotEmpty()))
}
fun pendingOrder(response: JSONObject, tab: String, ack: String, elapsed: Long): Order? {
    val cmd = response.optJSONObject("command") ?: return null
    if (cmd.getString("state") != "pending" || tab != cmd.getString("tab") || cmd.getString("id") == ack) return null
    val remaining = Instant.parse(cmd.getString("until")).toEpochMilli() - Instant.parse(response.getString("now")).toEpochMilli()
    if (remaining <= elapsed) return null
    val repeats = if (cmd.has("repeats")) cmd.opt("repeats") as? Int ?: return null else 1
    if (repeats !in 1..MAX_PLAYS || (repeats > 1 && cmd.optString("action") != "demo")) return null
    val mode = cmd.optString("mode")
    val bars = if (cmd.has("bars")) cmd.opt("bars") as? Int ?: return null else 0
    if (cmd.has("bars") && (mode != "practice" || bars !in 1..4)) return null
    if (mode == "practice" && cmd.optString("action") != "demo") return null
    if (mode.isNotEmpty() && (mode !in listOf("echo","bass","practice") || cmd.optString("action") !in listOf("demo","tempo"))) return null
    val guide = Guide.entries.firstOrNull { it.name.lowercase() == cmd.optString("guide","both") } ?: return null
    val setup = Setup(cmd.getString("task"),cmd.getInt("bpm"),cmd.optJSONObject("exercise")?.let { Exercise.parse(it) })
    val range = if (cmd.has("from_bar") || cmd.has("to_bar")) {
        val first = cmd.opt("from_bar") as? Int ?: return null
        val last = cmd.opt("to_bar") as? Int ?: return null
        if (first !in 1..last || last > setup.score.bars) return null
        first..last
    } else null
    val loop = cmd.optBoolean("loop")
    val action = cmd.optString("action")
    if ((loop || range != null) && (action != "demo" || bars != 0)) return null
    if (loop && cmd.has("repeats")) return null
    if ((range != null || loop || setup.score.bars > 4) && (mode == "bass" || mode == "echo" || action == "start")) return null
    val goals = cmd.optJSONObject("velocityGoals")?.let {
        if (action != "start" || !setup.score.duet) return null
        VelocityGoals(it.opt("left") as? Int,it.opt("right") as? Int)
    } ?: VelocityGoals()
    return Order(cmd.getString("id"),setup,action,cmd.optString("window"),repeats,mode,bars,cmd.optString("cancelStart"),guide,range,loop,goals)
}
