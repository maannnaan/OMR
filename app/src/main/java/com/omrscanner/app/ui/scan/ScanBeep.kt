package com.omrscanner.app.ui.scan

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.media.ToneGenerator
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/**
 * The beep for a sheet read and saved with nothing to check, so the teacher can put down the next sheet
 * without looking: no beep means look at the screen. A short, bright tone, made once and kept as a small sound
 * file for Android's sound-effect player, which plays it again and again the same on every phone (the system's
 * own beep if that player can't be had). It plays at the media volume, which the volume keys change while
 * scanning, on vibrate too: the switch in Settings turns it off.
 */
class ScanBeep(context: Context) {
    private val pool: SoundPool? = runCatching {
        SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .build()
    }.getOrNull()
    @Volatile private var loaded = false
    /** Asked for before the sound was ready (Settings plays it as it's turned on): it plays once it is. */
    @Volatile private var waiting = false
    private val sound: Int = pool?.let { p ->
        runCatching {
            p.setOnLoadCompleteListener { sp, id, status ->
                if (status == 0) {
                    loaded = true
                    if (waiting) { waiting = false; sp.play(id, 1f, 1f, 1, 0, 1f) }
                }
            }
            p.load(file(context).path, 1)
        }.getOrDefault(0)
    } ?: 0
    private var tone: ToneGenerator? = null

    fun play() {
        val p = pool
        if (p != null && sound != 0) {
            if (!loaded) { waiting = true; return }
            if (p.play(sound, 1f, 1f, 1, 0, 1f) != 0) return
        }
        // no sound-effect player, or it wouldn't play: the system's beep
        runCatching {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 90).also { tone = it }
            t.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
        }
    }

    fun release() {
        pool?.release()
        tone?.release()
    }

    companion object {
        const val RATE = 44100

        /** The beep as a WAV file in the app's cache, written once. */
        private fun file(context: Context): File {
            val bytes = wavBytes(beepPcm(RATE), RATE)
            val f = File(context.cacheDir, "scan-beep.wav")
            if (f.length() != bytes.size.toLong()) f.writeBytes(bytes)
            return f
        }
    }
}

/**
 * The beep's samples, [rate] a second: a [hz] tone for [ms] milliseconds with a little of the octave above for
 * brightness, eased in over 6 ms and out over its last 40 %, so it starts and ends without a click. At [level]
 * 0.85 its loudest sample is about three quarters of the most a sample can be: loud, never clipped.
 */
fun beepPcm(rate: Int, hz: Double = 1760.0, ms: Int = 110, level: Double = 0.85): ShortArray {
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

/** [pcm], 16-bit mono at [rate] samples a second, as the bytes of a WAV file. */
fun wavBytes(pcm: ShortArray, rate: Int): ByteArray {
    val data = pcm.size * 2
    val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
    fun tag(s: String) = b.put(s.toByteArray(Charsets.US_ASCII))
    tag("RIFF"); b.putInt(36 + data); tag("WAVE")
    tag("fmt "); b.putInt(16); b.putShort(1); b.putShort(1)   // PCM, one channel
    b.putInt(rate); b.putInt(rate * 2); b.putShort(2); b.putShort(16)   // bytes a second, bytes a sample, bits
    tag("data"); b.putInt(data)
    pcm.forEach { b.putShort(it) }
    return b.array()
}
