package ru.miditrainer

import kotlin.math.*

// One timeline for count-in, cursor, clicks and optional local practice tones.
const val RATE = 24000
fun renderAudio(setup: Setup, demo: Boolean): ShortArray {
    val frames = setup.period * RATE / 1000
    val samples = ShortArray(ceil((setup.score.beats+4) * frames).toInt() + RATE/3)
    repeat(setup.score.beats+4) { i ->
        val start = (frames * i).roundToInt()
        val hz = if (i % 4 == 0) 1350 else 850
        val level = if (demo && i >= 4) 3600 else 12000
        repeat(RATE / 25) { j ->
            samples[start+j] = (level * exp(-j / 190.0) * sin(2 * PI * j * hz / RATE)).toInt().toShort()
        }
    }
    if (demo) setup.score.steps.forEachIndexed { i, step ->
        val start = (frames * (4 + setup.score.starts[i])).roundToInt()
        val length = (frames * step.beats * 0.9).toInt()
        for (note in step.notes) {
            val phase = 2 * PI * 440 * 2.0.pow((note-69)/12.0) / RATE
            val gain = 9000.0 / sqrt(step.notes.size.toDouble())
            repeat(length) { j ->
                val envelope = min(1.0, min(j/120.0, (length-j)/800.0)) * exp(-2.2*j/RATE)
                val tone = sin(j*phase) + 0.24*sin(2*j*phase) + 0.11*sin(3*j*phase)
                samples[start+j] = (samples[start+j] + gain*envelope*tone).roundToInt()
                    .coerceIn(-32768,32767).toShort()
            }
        }
    }
    return samples
}
