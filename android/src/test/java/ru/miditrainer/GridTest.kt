package ru.miditrainer

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class GridTest {
    @Test fun audioAndScoringUseTheSameGrid() {
        for (rhythm in listOf("eighth","triplet","shuffle")) {
            val perBeat = if (rhythm=="triplet") 3 else 2
            val score = Exercise("grid",1,"Тест","left",List(8*perBeat){ Step(listOf(48)) },rhythm)
            val s = Setup("custom",65,score)
            val expected = when (rhythm) {
                "eighth" -> listOf(0.0,0.5)
                "triplet" -> listOf(0.0,1.0/3,2.0/3)
                else -> listOf(0.0,2.0/3)
            }
            assertEquals(score,Exercise.parse(score.json()))
            assertEquals(4,s.drill(1).setup.score.quarters)
            val samples = renderAudio(s,true)
            val events = (0..7).flatMap { q -> expected.map { Attack((q+it)*s.period,48) } }
            events.forEachIndexed { i, attack ->
                assertEquals(attack.ms,score.targets[i]*s.unitMs,0.00001)
                val frame = ((4*s.period+attack.ms)*RATE/1000).roundToInt()
                assertEquals(0,samples[frame].toInt())
                assertTrue(samples[frame+3].toInt()!=0)
            }
            val result = evaluate(s,events)
            assertEquals(events.size,result.inTime())
            assertEquals(0,result.extra)
            assertEquals(rhythm,JSONObject(result.payload(s,"screen")).getString("rhythm"))
            assertEquals(1,evaluate(s,events.drop(1)).offsets.count { it==null })
        }
    }
    @Test fun invalidGroups() {
        for (rhythm in listOf("eighth","triplet","shuffle","unknown"))
            assertTrue(runCatching { Exercise("bad",1,"Тест","left",List(7){ Step(listOf(48)) },rhythm) }.isFailure)
    }
}
