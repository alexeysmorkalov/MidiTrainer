package ru.miditrainer

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExerciseTest {
    private val score = Exercise.parse(JSONObject(java.io.File("../protocol/steps.json").readText()))
    private val setup = Setup("custom",60,score)

    @Test fun timing() {
        assertEquals(listOf(0,1,2,4,5,6),score.targets)
        val r = evaluate(setup,listOf(Attack(0.0,60),Attack(100.0,60),Attack(3000.0,62),
            Attack(6000.0,67),Attack(6070.0,60),Attack(6090.0,64),Attack(7000.0,60)))
        assertEquals(listOf(0,null,null,null,null,0),r.offsets)
        assertEquals(3,r.extra)
        assertEquals(2,r.wrong)
        assertEquals(score,Exercise.parse(score.json()))
    }

    @Test fun boundaries() {
        assertThrows(IllegalArgumentException::class.java) { score.copy(hand="left") }
        val bass = score.copy(hand="left",steps=listOf(Step(listOf(48),4)))
        assertEquals(48,bass.base)
        assertThrows(IllegalArgumentException::class.java) { bass.copy(steps=listOf(Step(emptyList(),4))) }
        assertThrows(IllegalArgumentException::class.java) { bass.copy(steps=listOf(Step(listOf(48,48),4))) }
    }

    @Test fun localAudio() {
        val clicks = renderAudio(setup,false)
        val demo = renderAudio(setup,true)
        assertArrayEquals(clicks.copyOf(4*RATE),demo.copyOf(4*RATE))
        fun heard(at: Int) = (at*RATE+RATE/5 until at*RATE+RATE/4).any { demo[it].toInt()!=0 }
        assertTrue(heard(4))
        assertFalse(heard(7))
        assertTrue(heard(11))
    }
}
