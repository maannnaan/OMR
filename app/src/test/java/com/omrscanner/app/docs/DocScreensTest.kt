package com.omrscanner.app.docs

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.omrscanner.app.data.DocWithPages
import com.omrscanner.app.data.db.DocPageEntity
import com.omrscanner.app.data.db.DocumentEntity
import com.omrscanner.app.ui.docs.DocContent
import com.omrscanner.app.ui.docs.DocsHomeContent
import com.omrscanner.app.ui.docs.ExportContent
import com.omrscanner.app.ui.docs.LocalPageArt
import com.omrscanner.app.ui.docs.PageArt
import com.omrscanner.app.ui.docs.PageContent
import com.omrscanner.app.ui.docs.ScanSummary
import com.omrscanner.app.ui.docs.TrimContent
import com.omrscanner.app.ui.theme.Line
import com.omrscanner.app.ui.theme.OmrTheme
import com.omrscanner.app.ui.theme.PageBg
import org.junit.Rule
import org.junit.Test
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.imgproc.Imgproc
import java.util.Random

/**
 * The document screens drawn with sample pages (made-up phone photos of printed pages, cleaned up by the real
 * Clean), on the same small phone as ScreensTest, so their design can be looked at without one.
 */
class DocScreensTest {
    private val phone = DeviceConfig.PIXEL_5.copy(screenWidth = 1080, screenHeight = 2400, xdpi = 480, ydpi = 480, density = Density.XXHIGH, softButtons = false)

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = phone, theme = "android:Theme.Material.Light.NoActionBar", maxPercentDifference = 0.5)

    private fun shot(name: String, content: @Composable () -> Unit) {
        val art = SampleArt()
        paparazzi.snapshot(name) { OmrTheme { CompositionLocalProvider(LocalPageArt provides art) { content() } } }
    }

    private fun page(id: Long, doc: Long, pos: Int, look: Look, rotation: Int = 0, crop: String? = null) =
        DocPageEntity(id = id, docId = doc, position = pos, kind = "doc", imagePath = "/sample/$id.jpg", filter = look.id, rotation = rotation, crop = crop)

    private val notes = DocWithPages(
        DocumentEntity(1, "Physics notes · Chapter 3", 1_764_000_000_000),
        listOf(
            page(1, 1, 0, Look.CLEAN, crop = "0.01000,0.00800,0.99000,0.01000,0.99000,0.99000,0.01000,0.99200"),
            page(2, 1, 1, Look.CLEAN),
            page(3, 1, 2, Look.BW, rotation = 90),
            page(4, 1, 3, Look.GREY),
            page(5, 1, 4, Look.CLEAN, rotation = 270),
            page(6, 1, 5, Look.ORIGINAL),
        ),
    )

    private val home = listOf(
        notes,
        DocWithPages(DocumentEntity(2, "Admission form", 1_763_500_000_000), listOf(page(7, 2, 0, Look.BW))),
        DocWithPages(DocumentEntity(3, "Chemistry worksheet", 1_763_000_000_000), listOf(page(8, 3, 0, Look.CLEAN), page(9, 3, 1, Look.CLEAN))),
        DocWithPages(DocumentEntity(4, "Exam routine", 1_762_000_000_000), listOf(page(10, 4, 0, Look.GREY))),
        DocWithPages(DocumentEntity(5, "Notice for guardians", 1_761_000_000_000), listOf(page(11, 5, 0, Look.CLEAN))),
    )

    private val none: () -> Unit = {}

    @Test fun documents() = shot("10-documents") { DocsHomeContent(home, none, {}, none, none, {}, {}, {}) }

    @Test fun documentsEmpty() = shot("10-documents-empty") { DocsHomeContent(emptyList(), none, {}, none, none, {}, {}, {}) }

    /** Just scanned: two pages were sideways, and were turned upright. */
    @Test fun document() = shot("11-document") {
        DocContent(notes, ScanSummary(6, checking = false, turned = setOf(3, 5)), none, {}, {}, none, none, none, none, none, none, none, none, none)
    }

    @Test fun documentChecking() = shot("11-document-checking") {
        DocContent(notes, ScanSummary(6, checking = true, turned = emptySet()), none, {}, {}, none, none, none, none, none, none, none, none, none)
    }

    @Test fun page() = shot("12-page") { PageContent(notes, 0, none, { _, _ -> }, {}, {}, {}, {}, { _, _ -> }) }

    @Test fun trim() = shot("13-trim") {
        val photo = Samples.desk()
        TrimContent(
            photo.asImageBitmap(), Samples.deskQuad, 0f, finding = false, note = null,
            onQuad = {}, onSkew = {}, onAuto = none, onReset = none, onCancel = none, onDone = none, magnify = 1,
        )
    }

    @Test fun trimStraighten() = shot("13-trim-straighten") {
        TrimContent(
            Samples.desk().asImageBitmap(), Samples.deskQuad, -2.5f, finding = false, note = "Trimmed to the page's edges and straightened −2.5°",
            onQuad = {}, onSkew = {}, onAuto = none, onReset = none, onCancel = none, onDone = none,
        )
    }

    @Test fun export() = shot("14-export") {
        Box(Modifier.fillMaxSize().background(Color(0xFF6B6B6B))) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(PageBg)) {
                Box(Modifier.padding(vertical = 14.dp).size(32.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Line).align(Alignment.CenterHorizontally))
                ExportContent(
                    6, "Physics notes · Chapter 3", {}, PdfQuality.STANDARD, {}, PageSize.A4, {}, true, {},
                    mapOf(PdfQuality.SMALL to 612_000L, PdfQuality.STANDARD to 1_190_000L, PdfQuality.HIGH to 2_840_000L), null, none, none, none,
                )
            }
        }
    }

    /** Each sample page drawn in each look, as the phone's renderer would give them: not turned (the screens turn them). */
    private inner class SampleArt : PageArt {
        private val made = HashMap<Pair<Long, Look>, Bitmap>()
        // The screens ask for pages unturned, so how each sample page was scanned comes from the samples themselves.
        private val turns = home.flatMap { it.pages }.associate { it.id to it.rotation }
        override fun cached(page: DocPageEntity, maxDim: Int, look: Look): Bitmap = made.getOrPut(page.id to look) { Samples.bitmap(page.id, turns[page.id] ?: 0, look) }
        override suspend fun render(page: DocPageEntity, maxDim: Int, look: Look): Bitmap = cached(page, maxDim, look)
        override suspend fun picture(page: DocPageEntity, maxDim: Int): Bitmap = Samples.desk()
    }

    /** Sample pages, made once (OpenCV pictures outlive each test's drawing session; bitmaps don't). */
    private object Samples {
        private val photos = HashMap<Long, Mat>()

        /** Page [id] as photographed: Bangla or English, in warm light with a shadow across it. */
        private fun photo(id: Long): Mat = photos.getOrPut(id) {
            val rnd = Random(id)
            val script = if (id % 2 == 1L) "bn" else "en"
            val page = TestPages.text(script, 12f, id, dpi = 100, table = id % 3 == 0L)
            TestPages.photograph(page, TestPages.Light(doubleArrayOf(1.0, 0.95, 0.83), fall = 0.3, shadow = 0.6, blur = 0.5, noise = 3.0), rnd)
        }

        /** Page [id] in [look]; for a page shown turned [rotation]°, the picture as scanned (sideways, say). */
        fun bitmap(id: Long, rotation: Int, look: Look): Bitmap {
            val m = Clean.apply(photo(id), look)
            // Scanned the other way round: turned by [rotation], it comes out upright.
            val scanned = PageGeometry.turn(m, (360 - rotation) % 360)
            return toBitmap(scanned)
        }

        private var deskPhoto: Mat? = null

        /** A page lying on a wooden desk, photographed at a slant: what the trim screen shows. */
        fun desk(): Bitmap {
            val m = deskPhoto ?: TestPages.onDesk(
                TestPages.photograph(TestPages.text("bn", 12f, 9, dpi = 80, table = true), TestPages.Light(doubleArrayOf(1.0, 0.96, 0.88), fall = 0.2), Random(9)),
                deskCorners.map { Point(it.x * 900.0, it.y * 1200.0) }, 900, 1200, doubleArrayOf(112.0, 82.0, 58.0), Random(9),
            ).also { deskPhoto = it }
            return toBitmap(m)
        }

        private val deskCorners = listOf(Corner(0.12f, 0.10f), Corner(0.86f, 0.13f), Corner(0.90f, 0.90f), Corner(0.08f, 0.87f))

        /** The outline the teacher is dragging: close to the paper's corners, one of them still a little off. */
        val deskQuad = Quad(Corner(0.12f, 0.10f), Corner(0.84f, 0.155f), Corner(0.90f, 0.90f), Corner(0.08f, 0.87f))

        fun toBitmap(m: Mat): Bitmap {
            val rgb = if (m.channels() == 1) Mat().also { Imgproc.cvtColor(m, it, Imgproc.COLOR_GRAY2RGB) } else m
            val b = TestPages.bytes(rgb)
            val px = IntArray(rgb.cols() * rgb.rows()) { i ->
                (0xFF shl 24) or ((b[i * 3].toInt() and 255) shl 16) or ((b[i * 3 + 1].toInt() and 255) shl 8) or (b[i * 3 + 2].toInt() and 255)
            }
            return Bitmap.createBitmap(px, rgb.cols(), rgb.rows(), Bitmap.Config.ARGB_8888)
        }
    }

    companion object {
        init { nu.pattern.OpenCV.loadLocally() }
    }
}
