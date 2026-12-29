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
    fun position() = track!!.playbackHeadPosition * 1000.0 / rate - 4 * setup.period
    fun stop() { track?.release(); track = null }
}
