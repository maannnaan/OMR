package com.omrscanner.app.docs

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.util.Random

/**
 * The clean-up on pages "photographed" badly: a yellow lamp, light falling off across the page, the soft
 * edge of a shadow, blur and noise. What each look has to give:
 * - Clean: even white paper (no shadow left, no tint, no grain) with the text dark.
 * - Black and white: white paper and black text, nothing lost (not the dot of র, not a decimal point), no
 *   specks added, and a thick black band solid, not hollow.
 */
class CleanTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, theme = "android:Theme.Material.Light.NoActionBar")

    private val lights = listOf(
        "even" to TestPages.Light(fall = 0.1, blur = 0.6, noise = 3.0),
        "lamp+shadow" to TestPages.Light(doubleArrayOf(1.0, 0.95, 0.78), fall = 0.35, shadow = 0.55, blur = 0.7, noise = 5.0),
        // Down to a third of the light in the far corner of the shadow, and grainy (more than a phone leaves after
        // its own noise reduction): the one case where a little grain may stay in that corner.
        "dim+deep shadow" to TestPages.Light(doubleArrayOf(0.95, 0.93, 0.9), fall = 0.3, shadow = 0.45, blur = 1.0, noise = 6.0),
    )

    private class Masks(page: Mat) {
        val gray = TestPages.gray(page)
        /** Paper at least a few pixels from any ink. */
        val paper = Mat().also {
            Imgproc.threshold(gray, it, 254.0, 255.0, Imgproc.THRESH_BINARY)
            Imgproc.erode(it, it, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0)))
        }
        /** The middle of strokes. */
        val ink = Mat().also {
            Imgproc.threshold(gray, it, 70.0, 255.0, Imgproc.THRESH_BINARY_INV)
            Imgproc.erode(it, it, Imgproc.getStructuringElement(Imgproc.MORPH_CROSS, Size(3.0, 3.0)))
        }
        /** Everything inked, as drawn. */
        val drawn = Mat().also { Imgproc.threshold(gray, it, 160.0, 255.0, Imgproc.THRESH_BINARY_INV) }
    }

    @Test fun cleanGivesEvenWhitePaperAndDarkText() {
        val rnd = Random(11)
        val report = StringBuilder()
        var ok = true
        for (script in listOf("bn", "en")) for ((name, light) in lights) {
            val page = TestPages.text(script, 11f, 5, table = true, bar = true)
            val m = Masks(page)
            val out = Clean.clean(TestPages.photograph(page, light, rnd))
            val lum = TestPages.gray(out)
            val paper = values(lum, m.paper)
            val ink = values(lum, m.ink)
            val whiteShare = paper.count { it >= 235 }.toDouble() / paper.size
            val darkest = paper.sorted()[paper.size / 1000]
            val inkMean = ink.average()
            val tint = tint(out, m.paper)
            val line = "%-3s %-16s paper ≥235: %5.1f%%  darkest 0.1%%: %3d  ink mean: %5.1f  tint: %4.1f".format(script, name, whiteShare * 100, darkest, inkMean, tint)
            report.appendLine(line)
            val deep = name.startsWith("dim")
            if (whiteShare < (if (deep) 0.97 else 0.985) || darkest < (if (deep) 185 else 200) || inkMean > 90 || tint > 4) {
                ok = false; report.appendLine("    ^ not good enough")
            }
        }
        println(report)
        assertTrue(report.toString(), ok)
    }

    @Test fun blackAndWhiteKeepsEveryMarkAndAddsNone() {
        val rnd = Random(12)
        val report = StringBuilder()
        var ok = true
        for (script in listOf("bn", "en")) for ((name, light) in lights) {
            val page = TestPages.text(script, 11f, 6, dpi = 200, table = true, bar = true)
            val m = Masks(page)
            val bw = Clean.blackAndWhite(TestPages.photograph(page, light, rnd))
            val ink = Mat().also { Core.bitwise_not(bw, it) }
            val paperWhite = values(bw, m.paper).count { it == 255 }.toDouble() / Core.countNonZero(m.paper)
            val inkBlack = values(bw, m.ink).count { it == 0 }.toDouble() / Core.countNonZero(m.ink)
            val lost = unmatched(m.drawn, ink, 1, "$script-$name", m.gray, bw)
            val specks = unmatched(ink, m.drawn, 2)
            val solid = barSolid(m.gray, bw)
            // Strokes as thick as drawn: black area over the area drawn darker than half-way.
            val half = Mat().also { Imgproc.threshold(m.gray, it, 127.0, 255.0, Imgproc.THRESH_BINARY_INV) }
            val weight = Core.countNonZero(ink).toDouble() / Core.countNonZero(half)
            val line = "%-3s %-16s paper white: %6.2f%%  ink black: %5.1f%%  marks lost: %d  specks: %d  band solid: %5.1f%%  stroke weight: %.2f"
                .format(script, name, paperWhite * 100, inkBlack * 100, lost, specks, solid * 100, weight)
            report.appendLine(line)
            if (paperWhite < 0.995 || inkBlack < 0.95 || lost > 0 || specks > 2 || solid < 0.99 || weight !in 0.85..1.35) {
                ok = false; report.appendLine("    ^ not good enough")
            }
        }
        println(report)
        assertTrue(report.toString(), ok)
    }

    /** The grey levels of [img] (1 channel) where [mask] is set. */
    private fun values(img: Mat, mask: Mat): IntArray {
        val a = TestPages.bytes(img); val k = TestPages.bytes(mask)
        val out = IntArray(Core.countNonZero(mask))
        var j = 0
        for (i in a.indices) if (k[i].toInt() != 0) out[j++] = a[i].toInt() and 255
        return out
    }

    /** How far the paper is from neutral, as a colour cast: |mean R − mean B| over [mask] (noise averages out). */
    private fun tint(rgb: Mat, mask: Mat): Double {
        val a = TestPages.bytes(rgb); val k = TestPages.bytes(mask)
        var sum = 0.0; var n = 0
        for (i in k.indices) if (k[i].toInt() != 0) { sum += (a[i * 3].toInt() and 255) - (a[i * 3 + 2].toInt() and 255); n++ }
        return kotlin.math.abs(sum / n)
    }

    /** Marks (connected pieces of [of]) with nothing of [inside] within [grow] pixels. */
    private fun unmatched(of: Mat, inside: Mat, grow: Int, tag: String? = null, a: Mat? = null, b: Mat? = null): Int {
        val reach = Mat()
        Imgproc.dilate(inside, reach, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(grow * 2.0 + 1, grow * 2.0 + 1)))
        val labels = Mat(); val stats = Mat(); val cent = Mat()
        val n = Imgproc.connectedComponentsWithStats(of, labels, stats, cent, 8, CvType.CV_32S)
        val hit = BooleanArray(n)
        val w = of.cols()
        val row = IntArray(w); val r = ByteArray(w)
        for (y in 0 until of.rows()) {
            labels.get(y, 0, row); reach.get(y, 0, r)
            for (x in 0 until w) if (row[x] > 0 && r[x].toInt() != 0) hit[row[x]] = true
        }
        // Pieces of 4 pixels or less are gaps the font's own anti-aliasing leaves in a hairline, not marks: the
        // smallest real one, the dot of র or a decimal point, is bigger than that even at 150 dpi.
        val missing = (1 until n).filter { !hit[it] && stats.get(it, Imgproc.CC_STAT_AREA)[0] >= 5 }
        if (tag != null && a != null && b != null) missing.take(6).forEachIndexed { i, l ->
            val lx = stats.get(l, Imgproc.CC_STAT_LEFT)[0].toInt(); val ly = stats.get(l, Imgproc.CC_STAT_TOP)[0].toInt()
            val lw = stats.get(l, Imgproc.CC_STAT_WIDTH)[0].toInt(); val lh = stats.get(l, Imgproc.CC_STAT_HEIGHT)[0].toInt()
            println("  lost in $tag: at $lx,$ly ${lw}×$lh, ${stats.get(l, Imgproc.CC_STAT_AREA)[0].toInt()} px, darkest ${darkest(a, labels, l, lx, ly, lw, lh)}")
            val x0 = (lx + lw / 2 - 30).coerceAtLeast(0); val y0 = (ly + lh / 2 - 20).coerceAtLeast(0)
            val x1 = (x0 + 60).coerceAtMost(a.cols()); val y1 = (y0 + 40).coerceAtMost(a.rows())
            val left = a.submat(y0, y1, x0, x1).clone()
            Imgproc.rectangle(left, org.opencv.core.Point(lx - x0 - 1.0, ly - y0 - 1.0), org.opencv.core.Point(lx - x0 + lw + 0.0, ly - y0 + lh + 0.0), org.opencv.core.Scalar(160.0), 1)
            val both = Mat(); org.opencv.core.Core.hconcat(listOf(left, b.submat(y0, y1, x0, x1)), both)
            Imgproc.resize(both, both, Size(), 6.0, 6.0, Imgproc.INTER_NEAREST)
            java.io.File("build/doc-look").mkdirs()
            org.opencv.imgcodecs.Imgcodecs.imwrite("build/doc-look/lost-$tag-$i.png".replace(" ", "_").replace("+", "_"), both)
        }
        return missing.size
    }

    private fun darkest(gray: Mat, labels: Mat, l: Int, x: Int, y: Int, w: Int, h: Int): Int {
        var d = 255
        val row = IntArray(w); val px = ByteArray(w)
        for (yy in y until y + h) {
            labels.get(yy, x, row); gray.get(yy, x, px)
            for (i in 0 until w) if (row[i] == l) d = minOf(d, px[i].toInt() and 255)
        }
        return d
    }

    /** The share of the thick black band's inside that stayed black. */
    private fun barSolid(gray: Mat, bw: Mat): Double {
        val dark = Mat().also { Imgproc.threshold(gray, it, 60.0, 255.0, Imgproc.THRESH_BINARY_INV) }
        val labels = Mat(); val stats = Mat(); val cent = Mat()
        val n = Imgproc.connectedComponentsWithStats(dark, labels, stats, cent, 8, CvType.CV_32S)
        val biggest = (1 until n).maxBy { stats.get(it, Imgproc.CC_STAT_AREA)[0] }
        val x = stats.get(biggest, Imgproc.CC_STAT_LEFT)[0].toInt() + 4
        val y = stats.get(biggest, Imgproc.CC_STAT_TOP)[0].toInt() + 4
        val w = stats.get(biggest, Imgproc.CC_STAT_WIDTH)[0].toInt() - 8
        val h = stats.get(biggest, Imgproc.CC_STAT_HEIGHT)[0].toInt() - 8
        val inner = bw.submat(y, y + h, x, x + w)
        return 1.0 - Core.countNonZero(inner).toDouble() / (w * h)
    }

    companion object {
        init { nu.pattern.OpenCV.loadLocally() }
    }
}
