package ru.miditrainer

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardTest {
    @Test fun whiteKeysShowTheOctaveOfEachMidiNote() {
        val offsets = listOf(0,2,4,5,7,9,11,12)
        for ((hand, expected) in mapOf(
            "left" to "C3 D3 E3 F3 G3 A3 B3 C4",
            "right" to "C4 D4 E4 F4 G4 A4 B4 C5"
        )) {
            val base = Exercise("keys",1,"Тест",hand,listOf(Step(listOf(60),4))).base
            val keys = offsets.map { base + it }
            assertEquals("До Ре Ми Фа Соль Ля Си До", keys.joinToString(" ", transform = ::noteName))
            assertEquals(expected, keys.joinToString(" ", transform = ::pitchLabel))
        }
    }
}
