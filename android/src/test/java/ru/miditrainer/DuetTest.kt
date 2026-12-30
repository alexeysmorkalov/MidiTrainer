package ru.miditrainer

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DuetTest {
    private val score = Exercise.parse(JSONObject(java.io.File("../protocol/duet.json").readText()))
    private val setup = Setup("custom",60,score)

    @Test fun independentParts() {
        assertEquals(score,Exercise.parse(score.json()))
        assertEquals(listOf(60,36),score.activeNotes(0))
        assertEquals(listOf(66,36),score.activeNotes(3))
        assertEquals(listOf(67,72,41),score.activeNotes(5))
        assertEquals(listOf(41),score.activeNotes(6))
        val grid = score.copy(rhythm="eighth",steps=List(8) { Step(listOf(60+it)) },
            leftRhythm="triplet",leftSteps=List(12) { Step(listOf(36+it)) })
        assertEquals(6,grid.division)
        assertEquals(listOf(61,37),grid.activeNotes(3))
        assertEquals(listOf(67,47),grid.activeNotes(23))
        val timeline = Playback(Setup("custom",65,grid),4)
        assertEquals(96,timeline.beats)
        assertEquals(0,timeline.localBeat(24))
        assertEquals(4,timeline.pass(95))
        assertThrows(IllegalArgumentException::class.java) { score.copy(leftSteps=score.leftSteps!!.take(1)) }
        assertThrows(IllegalArgumentException::class.java) { score.copy(leftSteps=List(2) { Step(listOf(60),4) }) }
        assertThrows(IllegalArgumentException::class.java) { score.copy(hand="right") }
    }

    @Test fun oneCountAndFourMixes() {
        fun pcm(g: Guide) = renderAudio(setup,true,2,guide=g)
        val both = pcm(Guide.BOTH)
        val left = pcm(Guide.LEFT)
        val right = pcm(Guide.RIGHT)
        val none = pcm(Guide.NONE)
        assertArrayEquals(none,renderAudio(setup,false,2,practice=true))
        assertArrayEquals(none.copyOf(4*RATE),both.copyOf(4*RATE))
        for (start in listOf(4*RATE,12*RATE)) {
            val attack = start+RATE/10 until start+RATE/5
            assertTrue(attack.any { left[it].toInt()!=0 })
            assertTrue(attack.any { right[it].toInt()!=0 })
            assertTrue(attack.all { both[it].toInt()==left[it]+right[it] })
            val rest = start+6*RATE+RATE/10 until start+6*RATE+RATE/5
            assertTrue(rest.all { right[it].toInt()==0 && both[it]==left[it] })
            assertTrue(rest.any { left[it].toInt()!=0 })
        }
    }
}
