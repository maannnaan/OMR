package com.omrscanner.app.docs

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.opencv.core.Point
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Finding the page in a photo (Trim → Auto), squaring it up, and levelling its lines (Straighten → Auto), on
 * pages photographed lying on a desk: at a slant, turned, on a dark, a grey and a light surface.
 */
class PageGeometryTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, theme = "android:Theme.Material.Light.NoActionBar")

    private val fw = 1500
    private val fh = 2000

    private fun turned(cx: Double, cy: Double, w: Double, h: Double, deg: Double): List<Point> {
        val r = Math.toRadians(deg)
        return listOf(-w / 2 to -h / 2, w / 2 to -h / 2, w / 2 to h / 2, -w / 2 to h / 2).map { (x, y) ->
            Point(cx + x * cos(r) - y * sin(r), cy + x * sin(r) + y * cos(r))
        }
    }

    private val cases = listOf(
        Triple("slant on wood", listOf(Point(180.0, 160.0), Point(1330.0, 210.0), Point(1390.0, 1850.0), Point(130.0, 1800.0)), doubleArrayOf(95.0, 62.0, 40.0)),
        Triple("turned 8° on grey", turned(750.0, 1000.0, 1100.0, 1555.0, 8.0), doubleArrayOf(110.0, 110.0, 112.0)),
        Triple("steep slant on wood", listOf(Point(300.0, 220.0), Point(1200.0, 200.0), Point(1440.0, 1900.0), Point(60.0, 1880.0)), doubleArrayOf(80.0, 55.0, 35.0)),
        Triple("turned −5° on a light table", turned(760.0, 990.0, 1200.0, 1700.0, -5.0), doubleArrayOf(196.0, 190.0, 178.0)),
    )

    @Test fun findsThePageWithinTwoPercent() {
        val rnd = Random(31)
        val page = TestPages.text("bn", 11f, 4, table = true)
        val report = StringBuilder()
        var worst = 0.0
        for ((name, corners, desk) in cases) {
            val photo = TestPages.photograph(TestPages.onDesk(page, corners, fw, fh, desk, rnd), TestPages.Light(fall = 0.3, blur = 0.8, noise = 4.0), rnd)
            val q = PageGeometry.detect(photo)
            assertNotNull("$name: no page found", q)
            val err = q!!.corners.zip(corners).maxOf { (got, want) -> maxOf(abs(got.x - want.x / (fw - 1)), abs(got.y - want.y / (fh - 1))).toDouble() }
            worst = maxOf(worst, err)
            report.appendLine("%-28s corners off by at most %.2f%%".format(name, err * 100))
            // Squared up by the corners found, the page comes out the shape the true corners give.
            val flat = PageGeometry.warp(photo, q)
            val truth = Quad.ordered(corners.map { Corner((it.x / (fw - 1)).toFloat(), (it.y / (fh - 1)).toFloat()) })
            val (tw, th) = PageGeometry.outputSize(fw, fh, truth, 0f)
            val ratio = flat.rows().toDouble() / flat.cols()
            val want = th.toDouble() / tw
            report.appendLine("%-28s squared up: %d × %d, height/width %.3f (true corners give %.3f)".format("", flat.cols(), flat.rows(), ratio, want))
            assertTrue("$name: squared-up page is ${flat.cols()} × ${flat.rows()}, want about $tw × $th", abs(ratio / want - 1) < 0.03)
        }
        println(report)
        assertTrue("corners too far off\n$report", worst <= 0.02)
    }

    /**
     * A picture Google's scanner already cropped to the page: nothing for Auto to trim. It may find nothing, or
     * the whole picture, but never cut into the page.
     */
    @Test fun leavesAnAlreadyTrimmedPageAlone() {
        val rnd = Random(32)
        for (script in listOf("bn", "en")) {
            val photo = TestPages.photograph(TestPages.text(script, 11f, 7, table = true), TestPages.Light(doubleArrayOf(1.0, 0.96, 0.88), fall = 0.35, shadow = 0.6, blur = 0.7, noise = 4.0), rnd)
            val q = PageGeometry.detect(photo) ?: continue
            val cut = maxOf(q.tl.x, q.tl.y, 1 - q.tr.x, q.tr.y, 1 - q.br.x, 1 - q.br.y, q.bl.x, 1 - q.bl.y)
            assertTrue("$script: would cut ${"%.1f".format(cut * 100)}% into the page: $q", cut <= 0.03f)
        }
    }

    @Test fun levelsCrookedText() {
        val page = TestPages.text("en", 11f, 8)
        for (tilt in listOf(-6f, -2.5f, 1.5f, 4f, 9f)) {
            val crooked = PageGeometry.straighten(page, tilt)
            val s = PageGeometry.skew(crooked)
            assertNotNull("tilt $tilt: no answer", s)
            assertEquals("tilt $tilt", -tilt.toDouble(), s!!.toDouble(), 0.3)
        }
        val bn = PageGeometry.straighten(TestPages.text("bn", 12f, 9), -3f)
        assertEquals(3.0, PageGeometry.skew(bn)!!.toDouble(), 0.3)
    }

    @Test fun outputSizeIsWhatWarpAndStraightenMake() {
        val page = TestPages.text("en", 10f, 10)
        val q = Quad(Corner(0.1f, 0.05f), Corner(0.92f, 0.08f), Corner(0.95f, 0.97f), Corner(0.04f, 0.9f))
        for (skew in listOf(0f, 3.5f, -7f)) {
            val made = PageGeometry.straighten(PageGeometry.warp(page, q), skew)
            val (w, h) = PageGeometry.outputSize(page.cols(), page.rows(), q, skew)
            assertTrue("skew $skew: ${made.cols()}×${made.rows()} vs $w×$h", abs(made.cols() - w) <= 2 && abs(made.rows() - h) <= 2)
        }
    }

    @Test fun cornersKeepTheirOrderAndRoundTrip() {
        val q = Quad(Corner(0.1f, 0.05f), Corner(0.92f, 0.08f), Corner(0.95f, 0.97f), Corner(0.04f, 0.9f))
        assertEquals(q, Quad.ordered(listOf(q.br, q.tl, q.bl, q.tr)))
        val back = Quad.decode(q.encode())!!
        q.corners.zip(back.corners).forEach { (a, b) -> assertTrue(abs(a.x - b.x) < 1e-4 && abs(a.y - b.y) < 1e-4) }
        assertEquals(null, Quad.decode("1,2,3"))
        assertTrue(Quad.FULL.isFull())
        assertEquals(1f, Quad.FULL.area(), 1e-6f)
        assertEquals(0.25f, Quad(Corner(0.25f, 0.25f), Corner(0.75f, 0.25f), Corner(0.75f, 0.75f), Corner(0.25f, 0.75f)).area(), 1e-6f)
    }

    /**
     * The trim screen shows a turned page's picture turned, and its corners with it; what it saves goes back onto
     * the picture as scanned. Trimmed there and turned, the page must be just what trimming the turned picture
     * shows.
     */
    @Test fun aTurnedPageTrimsTheSameAsItShows() {
        val page = TestPages.text("en", 10f, 12, dpi = 80)
        val q = Quad(Corner(0.1f, 0.05f), Corner(0.92f, 0.08f), Corner(0.95f, 0.97f), Corner(0.04f, 0.9f))
        for (r in listOf(0, 90, 180, 270)) {
            val shown = q.turned(r)
            shown.turned(-r).corners.zip(q.corners).forEach { (a, b) ->
                assertTrue("$r°: back on the scan $a, was $b", abs(a.x - b.x) < 1e-5 && abs(a.y - b.y) < 1e-5)
            }
            val trimmedThenTurned = PageGeometry.turn(PageGeometry.warp(page, q), r)
            val turnedThenTrimmed = PageGeometry.warp(PageGeometry.turn(page, r), shown)
            assertTrue(
                "$r°: ${trimmedThenTurned.cols()}×${trimmedThenTurned.rows()} vs ${turnedThenTrimmed.cols()}×${turnedThenTrimmed.rows()}",
                abs(trimmedThenTurned.cols() - turnedThenTrimmed.cols()) <= 2 && abs(trimmedThenTurned.rows() - turnedThenTrimmed.rows()) <= 2,
            )
            val a = PageGeometry.resize(TestPages.gray(trimmedThenTurned), 200, 260)
            val b = PageGeometry.resize(TestPages.gray(turnedThenTrimmed), 200, 260)
            val pa = TestPages.bytes(a); val pb = TestPages.bytes(b)
            val diff = pa.indices.sumOf { abs((pa[it].toInt() and 255) - (pb[it].toInt() and 255)) } / pa.size.toDouble()
            assertTrue("$r°: the two differ by $diff grey levels on average", diff < 6)
        }
    }

    companion object {
        init { nu.pattern.OpenCV.loadLocally() }
    }
}
