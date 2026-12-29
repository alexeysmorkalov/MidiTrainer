package ru.miditrainer

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EchoTest {
    @Test fun threePairsOneCountIn() {
        val setup = Setup("custom",60,Exercise.parse(JSONObject(java.io.File("../protocol/steps.json").readText())))
        val clock = Playback(setup,3,true)
        assertEquals(52000.0,clock.durationMs,0.0)
        val audio = renderAudio(setup,true,3,true)
        val sample = renderAudio(setup,true)
        repeat(6) { turn ->
            val start = RATE*(4+turn*8)
            assertEquals(turn/2+1,clock.pass(turn*8))
            assertEquals(turn%2==1,clock.answering(turn*8))
            if (turn%2==0) assertArrayEquals(sample.copyOfRange(4*RATE,12*RATE),audio.copyOfRange(start,start+8*RATE))
            else repeat(8) { beat ->
                val at = start+RATE*beat
                assertTrue(audio[at+1].toInt()!=0)
                assertTrue((at+RATE/25 until at+RATE).all { audio[it].toInt()==0 })
            }
        }
    }
}
