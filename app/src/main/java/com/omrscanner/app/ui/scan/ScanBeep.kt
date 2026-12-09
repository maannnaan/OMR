package com.omrscanner.app.ui.scan

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin

/**
 * The beep for a sheet read and saved with nothing to check, so the teacher can put down the next sheet
 * without looking: no beep means look at the screen. A short, soft tone, made once in memory. Quiet when the
 * phone is on silent or vibrate; as loud as the media volume, which the volume keys change while scanning.
 */
class ScanBeep(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val track: AudioTrack? = runCatching { make() }.getOrNull()

    private fun make(): AudioTrack {
        val pcm = beepPcm(RATE)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
            .also { it.write(pcm, 0, pcm.size) }
    }

    fun play() {
        if (audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val t = track ?: return
        // a static track plays its buffer once: back to the start, then again
        runCatching { t.stop(); t.reloadStaticData(); t.play() }
    }

    fun release() {
        track?.release()
    }

    companion object {
        const val RATE = 44100
    }
}

/**
 * The beep's samples, [rate] a second: a [hz] tone for [ms] milliseconds with a little of the octave above for
 * brightness, eased in over 6 ms and out over its last 40 %, so it starts and ends without a click.
 */
fun beepPcm(rate: Int, hz: Double = 1760.0, ms: Int = 110, level: Double = 0.5): ShortArray {
    val n = rate * ms / 1000
    val attack = rate * 6 / 1000
    val release = n * 2 / 5
    return ShortArray(n) { i ->
        val t = i.toDouble() / rate
        val ease = when {
            i < attack -> i.toDouble() / attack
            i >= n - release -> (n - 1 - i).toDouble() / release
            else -> 1.0
        }
        val wave = (sin(2 * PI * hz * t) + sin(4 * PI * hz * t) / 4) / 1.25
        (wave * ease * level * Short.MAX_VALUE).toInt().toShort()
    }
}
