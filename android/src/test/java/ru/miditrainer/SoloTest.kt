package ru.miditrainer

import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class SoloTest {
    @Test fun clicksOnly() {
        val score = Exercise("c-f-g",1,"Практика","left",listOf(48,53,55).map { Step(listOf(it),4) })
        for (bpm in listOf(60,65)) for (plays in listOf(1,4)) {
            val setup = Setup("custom",bpm,score)
            val timeline = Playback(setup,plays)
            val pcm = withWarmup(renderAudio(setup,false,plays,practice=true))
            val reference = renderAudio(setup,false)
            val frames = setup.period*RATE/1000
            assertEquals((4+12*plays)*setup.period,timeline.durationMs,0.0001)
            assertTrue((0 until WARMUP).all { pcm[it].toInt()==0 })
            for (i in 0 until 4+12*plays) {
                val start = WARMUP + (i*frames).roundToInt()
                val ref = ((i%4)*frames).roundToInt()
                assertArrayEquals(reference.copyOfRange(ref,ref+RATE/25),pcm.copyOfRange(start,start+RATE/25))
                assertTrue(pcm[start+1].toInt()!=0)
                val end = WARMUP + ((i+1)*frames).roundToInt()
                assertTrue((start+RATE/25 until end).all { pcm[it].toInt()==0 })
            }
            assertTrue(pcm.takeLast(RATE/3).all { it.toInt()==0 })
        }
        assertEquals("Такт 12/12 · круг 4/4 · доля 4/4",practiceProgress(3,4,4,11))
        assertEquals(16,Playback(Setup(),2,bars=2).quarters)
    }
}
