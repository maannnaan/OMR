package com.omrscanner.app.docs

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import java.util.Random

/**
 * Auto-turn on pages of Bangla and English, at several text sizes, scanned the right way up, sideways either
 * way and upside down. What it has to give: never a confident wrong turn (a page turned the wrong way is worse
 * than one left alone), the right turn for nearly every page, and no turn at all for a page with no text.
 */
class OrientationTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, theme = "android:Theme.Material.Light.NoActionBar")

    private val lights = listOf(
        TestPages.Light(doubleArrayOf(1.0, 0.97, 0.9), fall = 0.25, blur = 0.7, noise = 3.0),
        TestPages.Light(doubleArrayOf(1.0, 0.95, 0.8), fall = 0.35, shadow = 0.55, blur = 0.9, noise = 5.0),
        TestPages.Light(fall = 0.1, blur = 1.3, noise = 4.0),
    )

    @Test fun textPagesComeOutUpright() {
        val rnd = Random(21)
        var right = 0; var wrong = 0; var unsure = 0; var total = 0
        val report = StringBuilder()
        for (script in listOf("bn", "en")) for (pt in listOf(8f, 10f, 12f, 14f, 16f)) for (seed in 1L..3L) {
            // Seed 2 has a table in it; seed 3 is a little crooked, as a page pressed flat by hand often is.
            val page = TestPages.text(script, pt, seed * 31 + pt.toLong(), dpi = if (seed == 1L) 200 else 150, table = seed == 2L)
            val lit = TestPages.photograph(page, lights[(seed.toInt() + pt.toInt()) % lights.size], rnd)
            val photo = if (seed == 3L) PageGeometry.straighten(lit, if (pt.toInt() % 4 == 0) 1.2f else -1.2f) else lit
            for (scanned in listOf(0, 90, 180, 270)) {
                val m = PageGeometry.turn(photo, scanned)
                val got = Orientation.detect(m)
                val want = (360 - scanned) % 360
                total++
                val verdict = when {
                    !got.sure -> { unsure++; "unsure" }
                    got.turn == want -> { right++; "right" }
                    else -> { wrong++; "WRONG (turned ${got.turn})" }
                }
                report.appendLine("%-3s %4.0fpt seed %d scanned %3d°: %-18s lines %2d, agreement %.2f".format(script, pt, seed, scanned, verdict, got.lines, got.agreement))
                if (m !== photo) m.release()
            }
        }
        report.appendLine("right $right, unsure $unsure, wrong $wrong of $total")
        println(report)
        assertEquals("pages turned the wrong way\n$report", 0, wrong)
        assertTrue("too few turned right\n$report", right >= total * 0.95)
    }

    /** A note of a few lines: turned right or left alone, never turned wrong. */
    @Test fun shortNotesAreNeverTurnedWrong() {
        val rnd = Random(23)
        for (script in listOf("bn", "en")) for (lines in listOf(2, 4, 6)) {
            val page = TestPages.photograph(TestPages.text(script, 12f, lines.toLong(), maxLines = lines), lights[0], rnd)
            for (scanned in listOf(0, 90, 180, 270)) {
                val got = Orientation.detect(PageGeometry.turn(page, scanned))
                assertTrue("$script, $lines lines, scanned $scanned°: turned ${got.turn}", !got.sure || got.turn == (360 - scanned) % 360)
            }
        }
    }

    @Test fun pagesWithoutTextAreLeftAlone() {
        val rnd = Random(22)
        val pages = listOf("blank" to blank(), "photo" to photo(rnd), "boxes" to boxes(rnd))
        for ((name, page) in pages) for (scanned in listOf(0, 90, 180, 270)) {
            val got = Orientation.detect(PageGeometry.turn(page, scanned))
            assertTrue("$name scanned $scanned° was turned ${got.turn}", !got.sure || got.turn == 0)
        }
    }

    private fun blank(): Mat = Mat(1754, 1240, CvType.CV_8UC3, Scalar(250.0, 248.0, 240.0))

    /** Something like a photograph: soft blobs of colour and light. */
    private fun photo(rnd: Random): Mat {
        val m = Mat(1754, 1240, CvType.CV_8UC3, Scalar(120.0, 140.0, 160.0))
        repeat(40) {
            val c = Scalar(rnd.nextDouble() * 255, rnd.nextDouble() * 255, rnd.nextDouble() * 255)
            Imgproc.circle(m, Point(rnd.nextDouble() * 1240, rnd.nextDouble() * 1754), 40 + rnd.nextInt(260), c, -1)
        }
        Imgproc.GaussianBlur(m, m, org.opencv.core.Size(0.0, 0.0), 25.0)
        return m
    }

    /** A form with empty boxes and rules, and no words. */
    private fun boxes(rnd: Random): Mat {
        val m = Mat(1754, 1240, CvType.CV_8UC3, Scalar(255.0, 255.0, 255.0))
        var y = 120
        while (y < 1650) {
            val h = 40 + rnd.nextInt(60)
            Imgproc.rectangle(m, Point(100.0, y.toDouble()), Point(1140.0, (y + h).toDouble()), Scalar(30.0, 30.0, 30.0), 2)
            y += h + 30 + rnd.nextInt(40)
        }
        return m
    }

    companion object {
        init { nu.pattern.OpenCV.loadLocally() }
    }
}
