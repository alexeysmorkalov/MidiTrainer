package ru.miditrainer

import kotlin.math.*

// One timeline for count-in, cursor, clicks and optional local practice tones.
const val RATE = 24000
const val MAX_PLAYS = 8

class Playback(val setup: Setup, val plays: Int) {
    init { require(plays in 1..MAX_PLAYS) }
    val beats = setup.score.beats * plays
    val durationMs = (beats + 4) * setup.period
    fun localBeat(index: Int) = if (index < 0) index else index % setup.score.beats
    fun pass(index: Int) = 1 + index.coerceAtLeast(0) / setup.score.beats
}

fun renderAudio(setup: Setup, demo: Boolean, plays: Int = 1): ShortArray {
    require(demo || plays == 1)
    val timeline = Playback(setup, plays)
    val frames = setup.period * RATE / 1000
    val samples = ShortArray(ceil((timeline.beats+4) * frames).toInt() + RATE/3)
    repeat(timeline.beats+4) { i ->
        val start = (frames * i).roundToInt()
        val hz = if (i % 4 == 0) 1350 else 850
        val level = if (demo && i >= 4) 3600 else 12000
        repeat(RATE / 25) { j ->
            samples[start+j] = (level * exp(-j / 190.0) * sin(2 * PI * j * hz / RATE)).toInt().toShort()
        }
    }
    if (demo) setup.score.steps.forEachIndexed { i, step ->
        // Round each absolute onset separately, even at fractional frames per beat.
        val starts = IntArray(plays) { pass ->
            (frames * (4 + pass * setup.score.beats + setup.score.starts[i])).roundToInt()
        }
        val length = (frames * step.beats * 0.9).toInt()
        for (note in step.notes) {
            val phase = 2 * PI * 440 * 2.0.pow((note-69)/12.0) / RATE
            val gain = 9000.0 / sqrt(step.notes.size.toDouble())
            repeat(length) { j ->
                val envelope = min(1.0, min(j/120.0, (length-j)/800.0)) * exp(-2.2*j/RATE)
                val tone = sin(j*phase) + 0.24*sin(2*j*phase) + 0.11*sin(3*j*phase)
                val amplitude = gain*envelope*tone
                for (start in starts) {
                    samples[start+j] = (samples[start+j] + amplitude).roundToInt()
                        .coerceIn(-32768,32767).toShort()
                }
            }
        }
    }
    return samples
}
