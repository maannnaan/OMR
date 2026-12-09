package com.omrscanner.app.ui.scan

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.media.ToneGenerator
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** A note of a scan sound: [hz] for [ms] milliseconds, then [rest] milliseconds of silence. */
data class Note(val hz: Double, val ms: Int, val rest: Int = 0)

/**
 * The sounds of the scan screen, one for each way a sheet can go, so the teacher can tell without looking.
 * They differ in rhythm as well as pitch: one beep, two beeps, a tone that falls. [overtones]: the strength of
 * the tone itself, then of twice, three times… its pitch, which small phone speakers carry best.
 */
enum class ScanSound(val notes: List<Note>, val overtones: List<Double>) {
    /** Emerald, saved with nothing to check: one short, high beep. */
    SAVED(listOf(Note(1760.0, 110)), listOf(1.0, 0.25)),
    /** Violet, the same sheet scanned again: two quick beeps, a little lower. */
    AGAIN(listOf(Note(1319.0, 80, rest = 70), Note(1319.0, 80)), listOf(1.0, 0.25)),
    /** Red, something on the sheet to put right: a low tone falling, "uh-oh". */
    FIX(listOf(Note(880.0, 140, rest = 30), Note(587.0, 240)), listOf(1.0, 0.5, 0.33));

    /** Its samples, [rate] a second (see [tonePcm]). */
    fun pcm(rate: Int): ShortArray = tonePcm(rate, notes, overtones)
}

/**
 * The scan screen's sounds ([ScanSound]), made once and kept as small sound files for Android's sound-effect
 * player, which plays them again and again the same on every phone (the phone's own tones if that player can't be
 * had). They play at the media volume, which the volume keys change while scanning, on vibrate too: the switch
 * in Settings turns them off.
 */
class ScanBeep(context: Context) {
    private val pool: SoundPool? = runCatching {
        SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .build()
    }.getOrNull()
    private val loaded: MutableSet<Int> = Collections.synchronizedSet(mutableSetOf())
    /** A sound asked for before it was ready (Settings plays them as it's turned on): it plays once it is. */
    @Volatile private var waiting = 0
    private val ids: Map<ScanSound, Int> = pool?.let { p ->
        p.setOnLoadCompleteListener { sp, id, status ->
            if (status == 0) {
                loaded += id
                if (waiting == id) { waiting = 0; sp.play(id, 1f, 1f, 1, 0, 1f) }
            }
        }
        ScanSound.entries.associateWith { s -> runCatching { p.load(file(context, s).path, 1) }.getOrDefault(0) }
    }.orEmpty()
    private var tone: ToneGenerator? = null

    fun play(sound: ScanSound) {
        val p = pool
        val id = ids[sound] ?: 0
        if (p != null && id != 0) {
            if (id !in loaded) { waiting = id; return }
            if (p.play(id, 1f, 1f, 1, 0, 1f) != 0) return
        }
        // no sound-effect player, or it wouldn't play: the phone's own tone for it
        runCatching {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 90).also { tone = it }
            when (sound) {
                ScanSound.SAVED -> t.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                ScanSound.AGAIN -> t.startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
                ScanSound.FIX -> t.startTone(ToneGenerator.TONE_PROP_NACK, 400)
            }
        }
    }

    fun release() {
        pool?.release()
        tone?.release()
    }

    companion object {
        const val RATE = 44100

        /** [s] as a WAV file in the app's cache, written once. */
        private fun file(context: Context, s: ScanSound): File {
            val bytes = wavBytes(s.pcm(RATE), RATE)
            val f = File(context.cacheDir, "scan-${s.name.lowercase()}.wav")
            if (f.length() != bytes.size.toLong()) f.writeBytes(bytes)
            return f
        }
    }
}

/** The loudest sample of every scan sound, as a share of the most a sample can be: loud, never clipped. */
const val SOUND_PEAK = 0.75

/**
 * A sound's samples, [rate] a second: its [notes] one after another, each a tone with [overtones] eased in over
 * 6 ms and out over its last 40 %, so it starts and ends without a click, then its rest in silence. Scaled so its
 * loudest sample is [SOUND_PEAK], so every sound is as loud as the others.
 */
fun tonePcm(rate: Int, notes: List<Note>, overtones: List<Double> = listOf(1.0)): ShortArray {
    val wave = DoubleArray(notes.sumOf { rate * it.ms / 1000 + rate * it.rest / 1000 })
    var at = 0
    for (note in notes) {
        val n = rate * note.ms / 1000
        val attack = rate * 6 / 1000
        val release = n * 2 / 5
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val ease = when {
                i < attack -> i.toDouble() / attack
                i >= n - release -> (n - 1 - i).toDouble() / release
                else -> 1.0
            }
            wave[at + i] = ease * overtones.withIndex().sumOf { (k, a) -> a * sin(2 * PI * note.hz * (k + 1) * t) }
        }
        at += n + rate * note.rest / 1000
    }
    val peak = wave.maxOf { abs(it) }.takeIf { it > 0 } ?: 1.0
    return ShortArray(wave.size) { (wave[it] / peak * SOUND_PEAK * Short.MAX_VALUE).toInt().toShort() }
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
