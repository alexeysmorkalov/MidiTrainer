package ru.miditrainer

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PieceTest {
    private val score = Exercise.parse(JSONObject(java.io.File("../protocol/blues.json").readText()))
    @Test fun lengths() {
        for (n in listOf(1,4,5,12,64,65)) {
            val steps = List(n*4) { Step(listOf(60)) }
            assertEquals(n<=64,runCatching { score.copy(steps=steps) }.isSuccess)
            assertFalse(runCatching { score.copy(steps=steps.dropLast(1)) }.isSuccess)
        }
        assertEquals(4,barsPerRow(1120f,54f,4))
        assertEquals(2,barsPerRow(1120f,54f,8))
        assertEquals(1,barsPerRow(480f,54f,12))
    }

    @Test fun edges() {
        val setup = Setup("custom",73,score)
        val piece = Piece(setup,5..8,3,false)
        val bar = piece.frames.toLong()
        assertEquals(13*bar,piece.end)
        assertEquals(-4,piece.cursor(0))
        assertEquals(-1,piece.cursor(bar-1))
        assertEquals(16,piece.cursor(bar))
        assertEquals(31,piece.cursor(5*bar-1))
        assertEquals(16,piece.cursor(5*bar))
        assertEquals(2,piece.pass(5*bar))
        assertEquals(3,piece.pass(piece.end-1))
        assertEquals(31,piece.cursor(piece.end-1))
        val loop = Piece(setup,12..12,1,true)
        assertEquals(44,loop.cursor(500*bar))
        assertEquals(Long.MAX_VALUE,loop.end)
    }

    @Test fun sound() {
        val setup = Setup("custom",60,score)
        val piece = Piece(setup,5..8,3,false)
        val pcm = renderAudio(setup,true,bar=5)
        assertEquals(piece.frames,pcm.size)
        assertArrayEquals(renderAudio(setup,true,bar=0),renderAudio(setup,true,guide=Guide.NONE,bar=5))
        assertFalse(pcm.contentEquals(renderAudio(setup,true,bar=0)))
        val whole = renderAudio(setup,true)
        assertArrayEquals(whole.copyOfRange(5*piece.frames,6*piece.frames),pcm)
    }
}
