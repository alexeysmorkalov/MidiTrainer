package ru.miditrainer

import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

data class VelocityGoals(val left: Int? = null, val right: Int? = null) {
    init { require(listOfNotNull(left,right).all { it in 1..127 }) }
}

private fun List<PlayedNote>.jsonNotes() = JSONArray(map {
    JSONObject().put("tick",it.tick).put("note",it.note)
        .put("offsetMs",it.offsetMs ?: JSONObject.NULL)
        .put("velocity",it.attack?.velocity ?: JSONObject.NULL)
})

// Do not transmit the pitch or velocity of unexpected keys.
private fun List<PlayedNote>.extraTimes() = JSONArray(map {
    JSONObject().put("tick",it.tick).put("offsetMs",it.offsetMs)
})

internal data class HandReport(val notes: List<PlayedNote>, val extras: List<PlayedNote>, val goal: Int?) {
    fun json() = JSONObject().put("notes",notes.jsonNotes()).put("extras",extras.extraTimes())
        .put("targetVelocity",goal)

    fun summary(): String {
        val hits = notes.mapNotNull { it.offsetMs }
        val velocities = notes.mapNotNull { it.attack?.velocity }
        val strength = if (velocities.isEmpty()) "" else " · сила ${velocities.average().roundToInt()}" +
            (goal?.let { " (цель $it)" } ?: "")
        return "Верно ${hits.size}/${notes.size} · в ритме ${hits.count { abs(it) <= 80 }} · " +
            "пропусков ${notes.size-hits.size} · лишних ${extras.size}$strength"
    }
}

internal data class DuetReport(val setup: Setup, val right: HandReport, val left: HandReport,
                               val unassigned: List<PlayedNote>, val id: String) {
    fun detail(n: PlayedNote, goal: Int? = null): String {
        val d = setup.score.division
        val fraction = if (n.tick%d == 0) "" else " + ${n.tick%d}/$d"
        val where = "Такт ${n.tick/(4*d)+1} · доля ${n.tick/d%4+1}$fraction · ${pitchLabel(n.note)}"
        val offset = n.offsetMs ?: return "$where · пропуск"
        val v = requireNotNull(n.attack?.velocity)
        val delta = goal?.let { " (Δ %+d)".format(v-it) }.orEmpty()
        return "$where · %+d мс · сила $v$delta".format(offset)
    }

    fun payload(assignment: String) = JSONObject().put("id",id).put("task","custom").put("source","midi")
        .put("bpm",setup.bpm).put("exerciseId",setup.score.id).put("revision",setup.score.revision)
        .apply { if (assignment.isNotEmpty()) put("assignmentId",assignment) }
        .put("duet",JSONObject().put("bars",setup.score.bars).put("division",setup.score.division)
            .put("right",right.json()).put("left",left.json()).put("unassigned",unassigned.extraTimes())).toString()
}

internal fun duetReport(setup: Setup, attacks: List<Attack>, midi: Boolean, demo: Boolean,
                        goals: VelocityGoals = VelocityGoals(), id: String = uid()): DuetReport? {
    if (!midi || demo || !setup.score.duet || setup.score.bars > 4 || attacks.isEmpty() ||
        attacks.any { it.velocity == null }) return null
    val result = evaluateDuet(setup,attacks)
    val left = mutableListOf<PlayedNote>()
    val right = mutableListOf<PlayedNote>()
    val unknown = mutableListOf<PlayedNote>()
    // Only a repeat of an already matched target has a known hand.
    for (a in result.extras) {
        val tick = (a.ms/setup.unitMs).roundToInt().coerceIn(0,setup.score.beats-1)
        val n = PlayedNote(tick,a.note,a,(a.ms-tick*setup.unitMs).roundToInt())
        fun repeatOf(notes: List<PlayedNote>) = notes.any { it.tick == tick && it.note == a.note && it.attack != null }
        when {
            repeatOf(result.left) -> left.add(n)
            repeatOf(result.right) -> right.add(n)
            else -> unknown.add(n)
        }
    }
    return DuetReport(setup,HandReport(result.right,right,goals.right),
        HandReport(result.left,left,goals.left),unknown,id)
}
