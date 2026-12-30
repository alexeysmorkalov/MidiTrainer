package ru.miditrainer

import org.junit.Assert.*
import org.junit.Test

class StandTest {
    @Test fun bluesSpellingMatchesPositions() {
        val notes = listOf(60,63,65,66,67,65,60).map(::writtenPitch)
        assertEquals(listOf("C4","E♭4","F4","F♯4","G4","F4","C4"),notes.map { it.label(Hints.OCTAVE) })
        assertEquals(listOf(-2,0,1,1,2,1,-2),notes.map { it.degree(false) })
        assertEquals("E♭",notes[1].label(Hints.LETTER))
        assertTrue(notes.all { it.label(Hints.OFF).isEmpty() })
        assertEquals(listOf("C2","C3","C5","F5"),listOf(36,48,72,77).map { writtenPitch(it).label(Hints.OCTAVE) })
        assertEquals(3,writtenPitch(48).degree(true))
    }
    @Test fun manualInputIsExplicit() {
        assertTrue(standPractice(false,false))
        assertFalse(standPractice(true,false))
        assertFalse(standPractice(false,true))
        assertFalse(standPractice(true,true))
    }
}
