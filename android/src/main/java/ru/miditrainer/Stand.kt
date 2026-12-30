package ru.miditrainer

enum class Hints(val title: String) {
    OCTAVE("С октавами"), LETTER("Только ноты"), OFF("Без подписей")
}

// A MIDI number carries no enharmonic spelling. Keep one spelling for the
// staff position, accidental and caption until the score supplies its own.
private val names = listOf("C","D♭","D","E♭","E","F","F♯","G","A♭","A","B♭","B")
internal data class WrittenPitch(val name: String, val octave: Int) {
    val accidental = name.getOrNull(1)
    fun degree(left: Boolean) = octave*7 + "CDEFGAB".indexOf(name.first()) - if (left) 18 else 30
    fun label(hints: Hints) = when (hints) {
        Hints.OCTAVE -> "$name$octave"
        Hints.LETTER -> name
        Hints.OFF -> ""
    }
}

internal fun writtenPitch(note: Int) = WrittenPitch(names[note%12],note/12-1)
internal fun standPractice(keyboard: Boolean, midi: Boolean) = !keyboard && !midi
