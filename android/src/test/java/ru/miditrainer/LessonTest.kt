package ru.miditrainer

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LessonTest {
    @Test fun timingAndChord() {
        val notes = (0..11).flatMap { i ->
            val start = i*800.0-10
            if (i < 8) listOf(Attack(start,60)) else
                listOf(Attack(start,67),Attack(start+35,60),Attack(start+90,64))
        }
        val result = evaluate(Setup("transition",75),notes)
        assertEquals(List(12){-10},result.offsets)
        assertEquals(0,result.extra)
    }

    @Test fun mistakes() {
        val s = Setup()
        val r = evaluate(s,listOf(Attack(0.0,61),Attack(1020.0,60),Attack(1001.0,60),
            Attack(1990.0,60),Attack(2040.0,64,2),Attack(11500.0,60)))
        assertEquals(listOf(null,1,-10),r.offsets.take(3))
        assertEquals(3,r.extra)
        assertEquals(2,r.wrong)
        assertTrue(JSONObject(r.payload(s,"screen")).getJSONArray("offsetsMs").isNull(0))
    }

    @Test fun midi() {
        val out = mutableListOf<Int>()
        val parser = MidiStream { s,_,_,_ -> out.add(s) }
        fun send(vararg bytes: Int) = parser.accept(ByteArray(bytes.size){bytes[it].toByte()},0,bytes.size,0)
        send(0x91,60)
        send(100,60,0xf8,0,0xb0,1,1,64,127,64,0,0xf0,6,7,0xf7,0x80,61,1)
        assertEquals(listOf(0x91,0x81,0xb0,0xb0,0x80),out)
    }

    @Test fun linkAndOrder() {
        val token = "b".repeat(64)
        val link = "$HOST/lesson#send=$token&task=pulse&bpm=60"
        assertEquals(token to Setup(),parseLink(link))
        for (invalid in listOf(link.replace(HOST,"https://other.invalid"),link+"0",link.replace(token,"short")))
            assertTrue(runCatching { parseLink(invalid) }.isFailure)
        val response = JSONObject("""{"now":"2026-01-01T10:00:00Z","command":{"state":"pending","id":"c","tab":"t","until":"2026-01-01T10:00:01Z","task":"pulse","bpm":76}}""")
        assertEquals(76,pendingOrder(response,"t","",10)?.setup?.bpm)
        assertNull(pendingOrder(response,"t","c",10))
        assertNull(pendingOrder(response,"t","",1000))
        assertNull(pendingOrder(response,"z","",10))
    }
}
