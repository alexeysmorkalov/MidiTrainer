package ru.miditrainer

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class RepeatTest {
    private val score = Exercise.parse(JSONObject(java.io.File("../protocol/steps.json").readText()))

    @Test fun oneCountInAndContinuousGrid() {
        for (bpm in listOf(60,65)) {
            val setup = Setup("custom",bpm,score)
            val timeline = Playback(setup,3)
            val samples = renderAudio(setup,true,3)
            assertEquals(24,timeline.beats)
            assertEquals(28*60000.0/bpm,timeline.durationMs,0.00001)
            assertEquals(-1,timeline.localBeat(-1))
            val frames = setup.period*RATE/1000
            assertEquals(ceil(28*frames).toInt()+RATE/3,samples.size)
            val single = renderAudio(setup,true)
            for (i in 0 until 28) {
                val start = (i*frames).roundToInt()
                val ref = ((if (i<4) i else 4+(i-4)%8)*frames).roundToInt()
                // Compare every attack including rests, chord and bar boundaries.
                assertArrayEquals(single.copyOfRange(ref,ref+RATE/5),samples.copyOfRange(start,start+RATE/5))
                if (i>=4) {
                    assertEquals((i-4)%8,timeline.localBeat(i-4))
                    assertEquals(1+(i-4)/8,timeline.pass(i-4))
                }
            }
            assertTrue(samples.takeLast(RATE/3).all { it.toInt()==0 })
        }
    }

    @Test fun limits() {
        for (n in listOf(0,9)) assertTrue(runCatching { renderAudio(Setup(),true,n) }.isFailure)
        assertTrue(runCatching { renderAudio(Setup(),false,2) }.isFailure)
        assertEquals(96,Playback(Setup(),8).beats)
    }
}
