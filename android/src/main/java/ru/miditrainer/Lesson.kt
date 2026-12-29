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

data class Setup(val task: String = "pulse", val bpm: Int = 60) {
    init { require(task in tasks && bpm in 40..140) }
    val period get() = 60000.0 / bpm
    fun chord(i: Int) = task == "transition" && i >= 8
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

data class Attack(val ms: Double, val note: Int, val channel: Int = 1)
data class Result(val offsets: List<Int?>, val extra: Int, val wrong: Int) {
    val summary: String get() {
        val hits = offsets.filterNotNull()
        val mean = if (hits.isEmpty()) "" else " · ошибка " + hits.map { abs(it) }.average().roundToInt() + " мс"
        return "В ритме ${hits.count { abs(it) <= 80 }}/12 · пропусков ${12-hits.size} · лишних $extra (неверных $wrong)$mean"
    }
    fun payload(setup: Setup, source: String, id: String = uid()) = JSONObject()
        .put("id", id).put("source", source).put("task", setup.task).put("bpm", setup.bpm)
        .put("offsetsMs", JSONArray(offsets.map { it ?: JSONObject.NULL }))
        .put("extra", extra).put("wrong", wrong).toString()
}

fun evaluate(setup: Setup, attacks: List<Attack>): Result {
    val offsets = MutableList<Int?>(12) { null }
    val period = setup.period
    val groups = mutableListOf<MutableList<Attack>>()
    for (a in attacks.sortedBy { it.ms }) {
        val beat = (a.ms / period).roundToInt()
        if (beat !in offsets.indices) continue
        val group = groups.lastOrNull()
        val first = group?.first()
        if (first != null && a.ms-first.ms <= 90 && a.channel == first.channel &&
            beat == (first.ms / period).roundToInt() && group.none { it.note == a.note }) {
            group.add(a)
        } else groups.add(mutableListOf(a))
    }
    var wrong = 0
    for (group in groups) {
        val at = group.first().ms
        val i = (at / period).roundToInt()
        val expected = if (setup.chord(i)) listOf(60,64,67) else listOf(60)
        if (group.map { it.note }.sorted() != expected) {
            wrong++
            continue
        }
        val error = (at - i * period).roundToInt()
        if (abs(error) < abs(offsets[i] ?: Int.MAX_VALUE)) offsets[i] = error
    }
    return Result(offsets, groups.size - offsets.count { it != null }, wrong)
}

data class Order(val id: String, val setup: Setup)
fun pendingOrder(response: JSONObject, tab: String, ack: String, elapsed: Long): Order? {
    val cmd = response.optJSONObject("command") ?: return null
    if (cmd.getString("state") != "pending" || tab != cmd.getString("tab") || cmd.getString("id") == ack) return null
    val remaining = Instant.parse(cmd.getString("until")).toEpochMilli() - Instant.parse(response.getString("now")).toEpochMilli()
    if (remaining <= elapsed) return null
    return Order(cmd.getString("id"), Setup(cmd.getString("task"), cmd.getInt("bpm")))
}
