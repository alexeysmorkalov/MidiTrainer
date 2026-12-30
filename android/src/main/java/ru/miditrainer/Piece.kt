package ru.miditrainer

import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

// The hardware playback head, not producer progress, determines the cursor.
class Piece(val setup: Setup, val range: IntRange, val plays: Int, val loop: Boolean) {
    init {
        require(!range.isEmpty() && range.first >= 1 && range.last <= setup.score.bars)
        require(plays in 1..MAX_PLAYS && (!loop || plays == 1))
    }
    val frames = (4*setup.period*RATE/1000).roundToInt()
    private val count = range.last-range.first+1
    val end = if (loop) Long.MAX_VALUE else frames.toLong()*(1+count*plays)
    fun bar(block: Long) = if (block == 0L) 0 else range.first+((block-1)%count).toInt()
    fun pass(head: Long) = 1+((head/frames-1).coerceAtLeast(0)/count).toInt()
    fun cursor(head: Long): Int {
        if (head < frames) return -4+(head*4/frames).toInt()
        val units = setup.score.barUnits
        return (bar(head/frames)-1)*units + ((head%frames)*units/frames).toInt()
    }

    suspend fun play(guide: Guide, update: (Int,Int) -> Unit) = coroutineScope {
        val blocks = Channel<ShortArray>(2)
        launch(Dispatchers.Default) {
            var index = 0L
            while (isActive && index*frames < end) {
                blocks.send(renderAudio(setup,true,guide=guide,bar=bar(index++)))
            }
            blocks.close()
        }
        val stream = BassTrack()
        try {
            var written = 0L
            var data = blocks.receive()
            var last = 0L
            var progress = android.os.SystemClock.elapsedRealtime()
            stream.play()
            while (isActive) {
                val head = stream.head()
                if (head >= end) break
                val now = android.os.SystemClock.elapsedRealtime()
                if (head != last) {
                    last = head
                    progress = now
                }
                check(now-progress < 3000)
                update(cursor(head),pass(head))
                while (written < end) {
                    val offset = (written%frames).toInt()
                    val n = stream.write(data,offset,frames-offset)
                    check(n >= 0)
                    if (n == 0) break
                    written += n
                    if (written < end && written%frames == 0L) data = blocks.receive()
                }
                delay(10)
            }
        } finally { stream.release() }
    }
}
