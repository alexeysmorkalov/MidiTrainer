package ru.miditrainer

import org.junit.Assert.*
import org.junit.Test

class DuetAttackTest {
    private fun step(vararg notes: Int) = Step(notes.toList())
    private fun duet(right: List<Step>, left: List<Step>, rhythm: String = "", leftRhythm: String = "") =
        Setup("custom", 60, Exercise("test", 1, "Тест", "both", right, rhythm, left, leftRhythm))

    @Test fun usbToHeldBassAndQuarters() {
        val setup = duet(listOf(step(60),step(62),step(64),step(65)), listOf(Step(listOf(36),4)))
        val attacks = mutableListOf<Attack>()
        val stream = MidiStream { status, key, value, ns ->
            midiAttack(status,key,value,ns)?.let { attacks.add(it) }
        }
        fun send(ms: Long, vararg bytes: Int) =
            stream.accept(ByteArray(bytes.size) { bytes[it].toByte() },0,bytes.size,ms*1000000)
        send(100,0x92,36,1,60,127,60,0,0xb2,64,127)
        send(1080,0x9f,62,70,0x8f,62,35)
        send(2105,0x90,64,56,64,0)
        send(3100,65,88,0x82,36,40,0xb2,64,0)
        val r = evaluateDuet(setup,attacks.map { it.copy(ms=it.ms-100) })
        assertEquals(listOf(PlayedNote(0,36,Attack(0.0,36,3,1),0)),r.left)
        assertEquals(listOf(60,62,64,65),r.right.map { it.note })
        assertEquals(listOf(0,-20,5,0),r.right.map { it.offsetMs })
        assertEquals(listOf(127,70,56,88),r.right.map { it.attack?.velocity })
        assertEquals(16,r.right[1].attack?.channel)
        assertTrue(r.extras.isEmpty())
        assertNull(midiAttack(0x90,60,0,0))
    }

    @Test fun crossedHandsChordsSwapPitchAndKeepExtras() {
        val setup = duet(listOf(step(48,52),step(60),step(),step(60)),
            listOf(step(60),step(48),step(),step(48)))
        val wrong = Attack(0.0,55)
        val duplicate = Attack(940.0,60,1,40)
        val rest = Attack(2000.0,60)
        val r = evaluateDuet(setup,listOf(Attack(1010.0,60,1,75),duplicate,Attack(-22.0,52),
            Attack(21.0,48),Attack(0.0,60),Attack(1001.0,48),wrong,rest,Attack(3010.0,60)))
        assertEquals(listOf(21,-22,10,10),r.right.map { it.offsetMs })
        assertEquals(listOf(0,1,null),r.left.map { it.offsetMs })
        assertNull(r.left.last().attack)
        assertNull(r.left.first().attack!!.velocity)
        assertEquals(75,r.right[2].attack?.velocity)
        assertEquals(listOf(wrong,duplicate,rest),r.extras)
    }

    @Test fun independentEighthsAndTriplets() {
        val setup = duet(List(8){step(60)},List(12){step(36)},"eighth","triplet")
        val r = evaluateDuet(setup,listOf(Attack(610.0,60),Attack(320.0,36),Attack(661.0,36)))
        assertEquals(listOf(0,3,6),r.right.take(3).map { it.tick })
        assertEquals(listOf(0,2,4),r.left.take(3).map { it.tick })
        assertEquals(listOf(110),r.right.mapNotNull { it.offsetMs })
        assertEquals(listOf(-13,-6),r.left.mapNotNull { it.offsetMs })
        assertTrue(r.extras.isEmpty())
    }

    @Test fun oneAttackBetweenPartsCountsOnce() {
        val setup = duet(List(12){if(it==2) step(60) else step()},List(4){if(it==1) step(60) else step()},"triplet")
        val r = evaluateDuet(setup,listOf(Attack(800.0,60)))
        assertTrue(r.left.all { it.attack == null })
        assertEquals(listOf(133),r.right.mapNotNull { it.offsetMs })
        assertTrue(r.extras.isEmpty())
    }

    @Test fun singleHandScoringUnchanged() {
        val events = listOf(Attack(10.0,60),Attack(1050.0,60),Attack(2050.0,61))
        assertEquals(evaluate(Setup(),events),evaluate(Setup(),events.map { it.copy(velocity=88) }))
    }
}
