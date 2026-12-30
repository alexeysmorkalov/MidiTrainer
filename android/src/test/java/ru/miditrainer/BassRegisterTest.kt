package ru.miditrainer

import kotlin.math.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BassRegisterTest {
    private val score = Exercise.parse(JSONObject(java.io.File("../protocol/duet.json").readText()))

    @Test fun lowCProjectsAboveSpeakerCutoff() {
        val pcm = renderAudio(Setup("custom",60,score),true,guide=Guide.LEFT)
        val root = 440.0 * 2.0.pow((36-69)/12.0)
        // Hann-windowed amplitude in a click-free half second.
        fun amplitude(harmonic: Int, quarter: Int): Double {
            var re = 0.0
            var im = 0.0
            val n = RATE/2
            for (j in 0 until n) {
                val angle = 2*PI*j*harmonic*root/RATE
                val v = pcm[(4+quarter)*RATE+RATE/10+j]*(1-cos(2*PI*j/n))
                re += v*cos(angle)
                im += v*sin(angle)
            }
            return 2*hypot(re,im)/n
        }
        val fundamental = amplitude(1,0)
        assertTrue(fundamental > 3000)
        for (h in 4..6) assertTrue(amplitude(h,0) > fundamental*0.12)
        assertTrue(amplitude(4,3) > 60)
        assertTrue(pcm.none { it==Short.MIN_VALUE || it==Short.MAX_VALUE })
    }
}
