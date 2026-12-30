package ru.miditrainer

import kotlin.math.*

// One timeline for count-in, cursor, clicks and optional local practice tones.
const val RATE = 24000
const val MAX_PLAYS = 8

class Playback(val setup: Setup, val plays: Int, val echo: Boolean = false, val bars: Int = 0) {
    init { require(plays in 1..MAX_PLAYS && bars in 0..4 && (!echo || bars == 0)) }
    val division = if (bars == 0) setup.score.division else 1
    val cycle = if (bars == 0) setup.score.beats else bars*4
    val passes = plays * if (echo) 2 else 1
    val beats = cycle * passes
    fun answering(index: Int) = echo && index >= 0 && (index/cycle)%2 == 1
    val quarters = beats/division
    val durationMs = (quarters + 4) * setup.period
    fun localBeat(index: Int) = if (index < 0) index else index % cycle
    fun pass(index: Int) = 1 + index.coerceAtLeast(0) / cycle / (if (echo) 2 else 1)
}

// Start the audio path before the first attack. The cursor subtracts exactly this prefix.
const val WARMUP = RATE / 5
fun withWarmup(pcm: ShortArray) = pcm.copyInto(ShortArray(WARMUP + pcm.size), WARMUP)
fun practiceProgress(cycleBars: Int, pass: Int, plays: Int, quarter: Int): String {
    val bar = (pass-1)*cycleBars + quarter/4 + 1
    return "Такт $bar/${cycleBars*plays} · круг $pass/$plays · доля ${quarter%4+1}/4"
}

enum class Guide(val title: String) {
    BOTH("Обе руки"), LEFT("Левая"), RIGHT("Правая"), NONE("Метроном");
    fun includes(hand: String) = this == BOTH || name.equals(hand,true)
}

fun renderAudio(setup: Setup, demo: Boolean, plays: Int = 1, echo: Boolean = false, practice: Boolean = false, bars: Int = 0, guide: Guide = Guide.BOTH,
                bar: Int? = null): ShortArray {
    require(if (practice) !demo && !echo else bars == 0 && (demo || (plays == 1 && !echo)))
    val audible = demo && guide != Guide.NONE
    val timeline = Playback(setup, plays, echo, bars)
    val frames = setup.period * RATE / 1000
    // A streamed block is either the count-in (0) or one original bar (1..64).
    if (bar != null) require(bar in 0..setup.score.bars && plays == 1 && !echo && bars == 0)
    val quarters = if (bar == null) timeline.quarters+4 else 4
    val samples = ShortArray(if (bar == null) ceil(quarters*frames).toInt()+RATE/3 else (4*frames).roundToInt())
    repeat(quarters) { i ->
        val start = (frames * i).roundToInt()
        val hz = if (i % 4 == 0) 1350 else 850
        val level = if (audible && (i >= 4 || (bar ?: 0) > 0)) 3600 else 12000
        repeat(RATE / 25) { j ->
            samples[start+j] = (level * exp(-j / 190.0) * sin(2 * PI * j * hz / RATE)).toInt().toShort()
        }
    }
    if (audible && bar != 0) for (part in setup.score.parts) {
        if (!guide.includes(part.hand)) continue
        val volume = if (setup.score.duet) 4800.0 else 9000.0
        part.steps.forEachIndexed { i, step ->
            val local = part.starts[i]
            if (bar != null && local/part.barUnits != bar-1) return@forEachIndexed
            // Round each absolute onset separately, even at fractional frames per beat.
            val starts = IntArray(plays) { pass ->
                if (bar != null) (frames * (local%part.barUnits) / part.division).roundToInt()
                else (frames * (4 + pass * (if (echo) 2 else 1) * setup.score.quarters + part.starts[i].toDouble()/setup.score.division)).roundToInt()
            }
            val duration = frames * part.length(i) / setup.score.division
            for (note in step.notes) {
                val phase = 2 * PI * 440 * 2.0.pow((note-69)/12.0) / RATE
                // Fade the extra upper partials out by C3. Adjacent harmonics
                // preserve the pitch cue even when the speaker rolls off the root.
                val bass = ((48-note)/12.0).coerceIn(0.0,1.0)
                val decay = 2.2 - 1.42*bass
                val gain = volume * (1 + 0.08*bass) / sqrt(step.notes.size.toDouble())
                val length = (duration * (0.9 + 0.09*bass)).toInt()
                repeat(length) { j ->
                    val envelope = min(1.0, min(j/120.0, (length-j)/800.0)) * exp(-decay*j/RATE)
                    val x = j*phase
                    var tone = sin(x) + 0.24*sin(2*x) + 0.11*sin(3*x)
                    if (bass > 0) {
                        tone += bass * (0.10*sin(3*x) - 0.26*sin(4*x) +
                            0.20*sin(5*x) + 0.14*sin(6*x) - 0.09*sin(7*x))
                    }
                    val amplitude = gain*envelope*tone
                    for (start in starts) {
                        samples[start+j] = (samples[start+j] + amplitude).roundToInt()
                            .coerceIn(-32768,32767).toShort()
                    }
                }
            }
        }
    }
    return samples
}
