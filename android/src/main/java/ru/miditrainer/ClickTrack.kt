package ru.miditrainer

import android.media.*


// One PCM buffer keeps all clicks on the same timeline regardless of UI or network delays.
class ClickTrack(private val setup: Setup) {
    private val rate = RATE
    private var track: AudioTrack? = null
    fun play(samples: ShortArray) {
        val sound = AudioTrack.Builder().setTransferMode(AudioTrack.MODE_STATIC)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(samples.size * 2).build()
        track = sound
        check(sound.write(samples,0,samples.size) == samples.size)
        sound.play()
    }
    fun position() = (track!!.playbackHeadPosition - WARMUP) * 1000.0 / rate - 4 * setup.period
    fun stop() { track?.release(); track = null }
}

// Short nonblocking writes keep Stop responsive while the system buffers audio.
class BassTrack {
    private val format = AudioFormat.CHANNEL_OUT_MONO
    private val encoding = AudioFormat.ENCODING_PCM_16BIT
    private val track = AudioTrack.Builder().setTransferMode(AudioTrack.MODE_STREAM)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(encoding)
            .setChannelMask(format).build())
        .setBufferSizeInBytes(maxOf(RATE/3,AudioTrack.getMinBufferSize(RATE,format,encoding)))
        .build()
    private val silence = ShortArray(WARMUP)
    private var primed = 0
    fun head() = ((track.playbackHeadPosition.toLong() and 0xffffffffL) - WARMUP).coerceAtLeast(0)
    fun write(data: ShortArray, offset: Int, size: Int): Int {
        if (primed < WARMUP) {
            val n = track.write(silence, primed, WARMUP-primed, AudioTrack.WRITE_NON_BLOCKING)
            check(n >= 0)
            primed += n
            if (primed < WARMUP) return 0
        }
        return track.write(data,offset,size,AudioTrack.WRITE_NON_BLOCKING)
    }
    fun play() = track.play()
    fun release() {
        try {
            track.pause()
            track.flush()
        } finally { track.release() }
    }
}
