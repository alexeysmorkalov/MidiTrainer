package ru.miditrainer

import org.junit.Assert.*
import org.junit.Test

class BassTest {
    private val score = Exercise("bass",1,"Бас","left",
        List(16) { Step(listOf(if (it<8) 48 else 55)) },"shuffle")

    @Test fun continuousBarsAndDelayedTempoAck() {
        val first = BassAudio(Setup("custom",60,score))
        val slow = BassAudio(first.setup.copy(bpm=50),"command")
        val queue = BassQueue(first)
        val slices = mutableListOf<Pair<Int,Int>>()
        fun fill(head: Long) = queue.fill(head) { _, start, n ->
            slices.add(start to n)
            n
        }
        fill(0)
        val countIn = queue.audible(0)
        assertEquals(-4,countIn.cursor(0))
        fill(countIn.end-1000)
        val one = queue.audible(countIn.end)
        assertEquals(0,one.cursor(one.start))
        assertEquals(11,one.cursor(one.end-1))
        queue.pending = slow
        fill(one.end-1000)
        assertSame(first,queue.audible(one.end-1).audio)
        val two = queue.audible(one.end)
        assertEquals("command",two.audio.command)
        assertEquals(12,two.cursor(two.start))
        assertEquals(115200,two.size)
        fill(two.end-200)
        val again = queue.audible(two.end)
        assertEquals(0,again.number)
        assertSame(slow,again.audio)
        assertEquals(listOf(0,96000,230400,115200),slices.map { it.first })
    }

    @Test fun partialWritesKeepCursor() {
        val queue = BassQueue(BassAudio(Setup("custom",60,score)))
        var bytes = 0
        queue.fill(0) { _,offset,_ -> if (offset==0) 37 else 0 }
        queue.fill(0) { _,offset,n -> assertEquals(37,offset); bytes=n; n }
        assertEquals(96000-37,bytes)
    }
}
