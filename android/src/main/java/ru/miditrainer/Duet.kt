package ru.miditrainer

import kotlin.math.abs
import kotlin.math.roundToInt

// One entry per written note, including each member of a chord. A null attack is a miss.
internal data class PlayedNote(val tick: Int, val note: Int, val attack: Attack?, val offsetMs: Int?)
internal data class DuetResult(val right: List<PlayedNote>, val left: List<PlayedNote>, val extras: List<Attack>)

private data class Target(val tick: Int, val note: Int)

internal fun evaluateDuet(setup: Setup, attacks: List<Attack>): DuetResult {
    val score = setup.score
    require(score.duet)
    val tickMs = setup.unitMs
    fun targets(part: Part) = part.steps.flatMapIndexed { i, step ->
        step.notes.map { Target(part.starts[i], it) }
    }
    val right = targets(score.parts.first())
    val left = targets(score.parts.last())
    // Exercise forbids the same key in both parts at the same time.
    val expected = score.parts.zip(listOf(right.toHashSet(), left.toHashSet()))
    val matches = mutableMapOf<Target, Attack>()
    val extras = mutableListOf<Attack>()
    fun error(a: Attack, t: Target) = a.ms - t.tick * tickMs

    for (a in attacks.sortedBy { it.ms }) {
        // Round on each part's own subdivision, then compare in shared ticks.
        // Adding triplets to the other hand must not shrink the eighth-note window.
        val target = expected.mapNotNull { (part, notes) ->
            val tick = (a.ms / (tickMs * part.scale)).roundToInt() * part.scale
            Target(tick, a.note).takeIf { it in notes }
        }.minByOrNull { abs(error(a, it)) }
        if (target == null) {
            extras.add(a)
            continue
        }
        val previous = matches[target]
        if (previous == null || abs(error(a, target)) < abs(error(previous, target))) {
            if (previous != null) extras.add(previous)
            matches[target] = a
        } else extras.add(a)
    }

    fun results(notes: List<Target>) = notes.map { t ->
        val a = matches[t]
        PlayedNote(t.tick, t.note, a, a?.let { error(it, t).roundToInt() })
    }
    return DuetResult(results(right), results(left), extras.sortedBy { it.ms })
}
