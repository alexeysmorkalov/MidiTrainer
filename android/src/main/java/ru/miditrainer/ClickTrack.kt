package ru.miditrainer

import android.media.*
import kotlin.math.*

// One PCM buffer keeps all 16 clicks on the same timeline regardless of UI or network delays.
class ClickTrack(private val setup: Setup) {
    private val rate = 24000
    private var track: AudioTrack? = null
    fun play() {
        val frames = setup.period * rate / 1000
        val samples = ShortArray(ceil(16 * frames).toInt())
        repeat(16) { i ->
            val start = (frames * i).roundToInt()
            val hz = if (i % 4 == 0) 1350 else 850
            repeat(rate / 25) { j ->
                samples[start+j] = (12000 * exp(-j / 190.0) * sin(2 * PI * j * hz / rate)).toInt().toShort()
            }
        }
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
