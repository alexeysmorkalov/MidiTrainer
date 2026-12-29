package ru.miditrainer

import kotlin.math.abs

// Local practice changes neither the assignment nor its tempo.
data class Drill(val bar: Int, val setup: Setup)

fun Setup.drill(bar: Int): Drill {
    require(bar in 0 until score.quarters / 4)
    val steps = score.steps.filterIndexed { i,_ -> score.starts[i]/score.barUnits == bar }
    require(steps.any { it.notes.isNotEmpty() })
    val fragment = score.copy(title = "Такт ${bar+1}",steps = steps)
    return Drill(bar,Setup("custom",(bpm-10).coerceAtLeast(40),fragment))
}

data class Correction(val beat: Int, val text: String) {
    fun label(firstBar: Int, division: Int = 1): String {
        val part = if (division == 1) "" else " · часть ${beat%division+1}/$division"
        return "Такт ${firstBar+beat/division/4+1}, доля ${beat/division%4+1}$part · $text"
    }
}

private fun List<Int>.names() = joinToString(" + ") { "${noteName(it)}${it/12-1}" }

fun wrongAttack(score: Exercise, beat: Int, actual: List<Int>): Correction {
    val step = score.at(beat)
    val text = when {
        step.notes.isEmpty() -> "Пауза. Пропустите удар."
        beat !in score.targets -> "Продолжайте держать ${step.notes.names()} без нового удара."
        else -> "Нужно ${step.notes.names()}. Сыграно ${actual.names()}."
    }
    return Correction(beat,text)
}

fun Result.correction(score: Exercise): Correction? {
    val missing = score.targets.filterIndexed { i,_ -> offsets[i] == null }
    val first = missing.firstOrNull()
    if (first != null && (mistake == null || mistake.beat > first)) {
        return Correction(first,"Пропуск. Сыграйте ${score.at(first).notes.names()}.")
    }
    if (mistake != null) return mistake
    val i = offsets.indices.maxByOrNull { abs(offsets[it] ?: 0) } ?: return null
    val ms = offsets[i] ?: return null
    if (abs(ms) <= 80) return null
    val direction = if (ms < 0) "раньше" else "позже"
    return Correction(score.targets[i],"На ${abs(ms)} мс $direction нужного момента.")
}

fun Result.inTime() = offsets.count { it != null && abs(it) <= 80 }

// Same score, tempo and input only. Touch and USB timing may differ.
data class PracticeMark(val setup: Setup, val midi: Boolean, val hits: Int) {
    fun compare(previous: PracticeMark?): String {
        if (previous == null || setup != previous.setup || midi != previous.midi) return ""
        val delta = hits - previous.hits
        return "В ритме за две попытки: ${previous.hits} → $hits из ${setup.score.targets.size}" +
            if (delta > 0) " (+$delta)" else ""
    }
}
