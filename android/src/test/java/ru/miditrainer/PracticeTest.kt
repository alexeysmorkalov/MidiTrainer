package ru.miditrainer

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PracticeTest {
    private val bass = Exercise.parse(JSONObject(File("../protocol/bass.json").readText()))
    private val full = Setup("custom",60,bass)
    private fun notes() = bass.targets.map { Attack(it*full.period,bass.at(it).notes.single()) }

    @Test fun leftHandAndBars() {
        assertEquals(48,bass.base)
        assertEquals(16,bass.beats)
        assertEquals(9,evaluate(full,notes()).inTime())
        assertNull(evaluate(full,notes()).correction(bass))
        val bar = full.drill(1).setup
        assertEquals(50,bar.bpm)
        assertEquals(60,full.bpm)
        assertEquals(4,bar.score.beats)
        assertEquals(listOf(0,2),bar.score.targets)
        assertEquals(40,full.copy(bpm=44).drill(2).setup.bpm)
        assertEquals(listOf(60,64,67),Setup("transition").drill(2).setup.score.at(0).notes)
        assertThrows(IllegalArgumentException::class.java) { full.drill(4) }
    }

    @Test fun wrongNoteStaysLocal() {
        val notes = notes().map { if (it.ms == 6000.0) it.copy(note=54) else it }
        val result = evaluate(full,notes)
        val tip = result.correction(bass)!!
        assertEquals(6,tip.beat)
        assertTrue(tip.label(0).startsWith("Такт 2, доля 3"))
        assertTrue(tip.text.contains("Фа♯3"))
        assertFalse(result.payload(full,"screen").contains("Фа"))
        assertEquals(1,result.wrong)
    }

    @Test fun restHoldDuplicateAndMissing() {
        fun extra(ms: Double) = evaluate(full,notes()+Attack(ms,48)).correction(bass)!!.text
        assertTrue(extra(5000.0).contains("Пауза"))
        assertTrue(extra(14000.0).contains("держать"))
        assertTrue(extra(100.0).contains("повтор"))
        assertTrue(evaluate(full,notes().drop(1)).correction(bass)!!.text.contains("Пропуск"))
    }

    @Test fun worstTimingAndTolerance() {
        val bar = full.drill(1).setup
        fun feedback(late: Double) = evaluate(bar,listOf(Attack(-80.0,48),
            Attack(2*bar.period+late,55))).correction(bar.score)
        assertNull(feedback(80.0))
        assertTrue(feedback(-100.0)!!.text.contains("раньше"))
        assertTrue(feedback(105.0)!!.label(1).contains("Такт 2, доля 3 · На 105 мс позже"))
    }

    @Test fun comparableAttemptsOnly() {
        val mark = PracticeMark(full,false,9)
        assertTrue(mark.compare(mark.copy(hits=7)).contains("+2"))
        assertEquals("",mark.compare(mark.copy(midi=true)))
        assertEquals("",mark.compare(mark.copy(setup=full.copy(bpm=65))))
        assertEquals("",mark.compare(mark.copy(setup=Setup())))
    }
}
