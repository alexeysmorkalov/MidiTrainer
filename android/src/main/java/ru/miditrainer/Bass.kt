package ru.miditrainer

import kotlin.math.roundToInt

// Render once per tempo. A slice references the original PCM, without the trailing silence.
class BassAudio(val setup: Setup, val command: String = "") {
    init { require(setup.score.hand == "left") }
    val pcm = renderAudio(setup,true)
    fun edge(n: Int) = (n * 4 * setup.period * RATE / 1000).roundToInt()
}

class BassBar(val audio: BassAudio, val number: Int, val start: Long) {
    val offset = audio.edge(number+1)
    val size = audio.edge(number+2)-offset
    val end = start+size
    fun cursor(head: Long): Int {
        val units = if (number < 0) 4 else audio.setup.score.barUnits
        val index = ((head-start)*units/size).toInt().coerceIn(0,units-1)
        return number*units+index
    }
}

// Separate the write cursor from the audible bar. Commit a tempo change only
// when the playback head reaches the first frame of the new bar.
class BassQueue(first: BassAudio) {
    private val bars = ArrayDeque<BassBar>().apply { add(BassBar(first,-1,0)) }
    private var written = 0
    var pending: BassAudio? = null
    fun audible(head: Long): BassBar {
        while (bars.size>1 && head >= bars.first().end) bars.removeFirst()
        return bars.first()
    }
    fun fill(head: Long, write: (ShortArray,Int,Int)->Int) {
        while (true) {
            var bar = bars.last()
            if (written == bar.size) {
                if (bar.end-head > RATE/4) return
                val next = pending ?: bar.audio
                val number = (bar.number+1) % (next.setup.score.quarters/4)
                bar = BassBar(next,number,bar.end)
                bars.add(bar)
                pending = null
                written = 0
            }
            val count = write(bar.audio.pcm,bar.offset+written,bar.size-written)
            check(count in 0..bar.size-written)
            if (count==0) return
            written += count
        }
    }
}
