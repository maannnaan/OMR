package com.omrscanner.app.docs

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The PDFs the document export writes, opened with an independent reader (Apache PDFBox) as a viewer would:
 * they must be well-formed, hold each page the way it was meant (JPEG for colour and grey, one bit a pixel
 * for black and white), draw what was put in, carry page numbers and a Bangla title — and be small.
 */
class PdfWriterTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, theme = "android:Theme.Material.Light.NoActionBar")

    private val title = "পদার্থবিজ্ঞান নোট — অধ্যায় ৩"

    private fun pages(dpi: Int): List<Pair<Look, Mat>> {
        val rnd = Random(41)
        val light = TestPages.Light(doubleArrayOf(1.0, 0.96, 0.85), fall = 0.3, blur = 0.6, noise = 3.0)
        val photo = TestPages.photograph(TestPages.text("bn", 11f, 12, dpi = dpi, table = true), light, rnd)
        return listOf(Look.CLEAN, Look.GREY, Look.BW).map { it to Clean.apply(photo, it) }
    }

    private fun write(pages: List<Pair<Look, Mat>>, size: PageSize, quality: PdfQuality, numbers: Boolean): Pair<ByteArray, List<Placement>> {
        val out = ByteArrayOutputStream()
        val pdf = PdfWriter(out)
        val placed = pages.mapIndexed { i, (look, img) ->
            val pl = PdfLayout.place(img.cols(), img.rows(), size, fullBleed = false, numbers = numbers)
            val px = pl.pixels(if (look == Look.BW) quality.bwDpi else quality.dpi)
            val fitted = PageGeometry.fit(img, px).also { if (look == Look.BW && it !== img) Imgproc.threshold(it, it, 127.0, 255.0, Imgproc.THRESH_BINARY) }
            pdf.page(pl.pageW, pl.pageH, PdfLayout.image(fitted, look, quality.jpeg), pl.x, pl.y, pl.w, pl.h, if (numbers) "${i + 1}" else null)
            pl
        }
        pdf.finish(title)
        return out.toByteArray() to placed
    }

    @Test fun wellFormedAndOpensAsWritten() {
        val pages = pages(150)
        val (bytes, _) = write(pages, PageSize.A4, PdfQuality.STANDARD, numbers = true)
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.trimEnd().endsWith("%%EOF"))
        // Every object is where the table says it is.
        val xref = text.substringAfterLast("startxref").trim().lines().first().toInt()
        assertTrue(text.startsWith("xref", xref))
        val table = text.substring(xref).lines()
        val count = table[1].split(" ")[1].toInt()
        for (id in 1 until count) {
            val offset = table[2 + id].substring(0, 10).toInt()
            assertTrue("object $id at $offset", text.startsWith("$id 0 obj", offset))
        }

        PDDocument.load(bytes).use { doc ->
            assertEquals(3, doc.numberOfPages)
            assertEquals(title, doc.documentInformation.title)
            val filters = doc.pages.map { page ->
                assertEquals(595f, page.mediaBox.width, 0.01f)
                assertEquals(842f, page.mediaBox.height, 0.01f)
                val name = page.resources.xObjectNames.single()
                val img = page.resources.getXObject(name) as PDImageXObject
                "${img.cosObject.getDictionaryObject(COSName.FILTER)}/${img.bitsPerComponent}/${img.colorSpace.name}"
            }
            assertEquals(listOf("COSName{DCTDecode}/8/DeviceRGB", "COSName{DCTDecode}/8/DeviceGray", "COSName{FlateDecode}/1/DeviceGray"), filters)
            assertEquals(listOf("1", "2", "3"), (1..3).map { p ->
                PDFTextStripper().apply { startPage = p; endPage = p }.getText(doc).trim()
            })
        }
        // Each page draws what was put on it, where it was put. (Without page numbers: to draw Helvetica, which
        // the file names but does not hold, PDFBox would go through every font on the computer for a stand-in.)
        val (plain, at) = write(pages, PageSize.A4, PdfQuality.STANDARD, numbers = false)
        PDDocument.load(plain).use { doc ->
            pages.forEachIndexed { i, (look, img) ->
                val diff = difference(render(doc, i), img, at[i])
                println("page ${i + 1} (${look.label}): mean difference from what was put in %.1f grey levels".format(diff))
                assertTrue("page ${i + 1} (${look.label}) draws differently: $diff", diff < 14)
            }
        }
    }

    @Test fun smallButSharp() {
        val report = StringBuilder()
        // One page at each look and quality, drawn from a 300 dpi photo of a full page of text.
        val pages = pages(300)
        val sizes = HashMap<Pair<Look, PdfQuality>, Int>()
        for (q in PdfQuality.entries) for (p in pages) {
            val (bytes, _) = write(listOf(p), PageSize.A4, q, numbers = true)
            sizes[p.first to q] = bytes.size
            report.appendLine("%-6s %-13s %4d KB".format(p.first.label, q.label, bytes.size / 1024))
        }
        println(report)
        // The page is packed with small text, so this is about the most a page of words should take.
        assertTrue("B & W for printing (300 dpi): ${sizes[Look.BW to PdfQuality.HIGH]!! / 1024} KB\n$report", sizes[Look.BW to PdfQuality.HIGH]!! < 130 * 1024)
        assertTrue("Clean for WhatsApp: ${sizes[Look.CLEAN to PdfQuality.SMALL]!! / 1024} KB\n$report", sizes[Look.CLEAN to PdfQuality.SMALL]!! < 300 * 1024)
        for (look in Look.entries.filter { it != Look.ORIGINAL }) {
            val s = PdfQuality.entries.map { sizes[look to it]!! }
            assertTrue("${look.label}: sizes should grow with quality: $s", s[0] < s[1] && s[1] < s[2])
        }
    }

    @Test fun layoutKeepsMarginsAndRoomForNumbers() {
        val a4 = PdfLayout.place(1240, 1754, PageSize.A4, fullBleed = false, numbers = true)
        assertTrue(a4.x >= PdfLayout.MARGIN - 0.01 && a4.y >= PdfLayout.MARGIN + PdfLayout.NUMBER_SPACE - 0.01)
        assertTrue(a4.x + a4.w <= 595 - PdfLayout.MARGIN + 0.01 && a4.y + a4.h <= 842 - PdfLayout.MARGIN + 0.01)
        assertEquals(1240.0 / 1754, a4.w / a4.h, 1e-6)
        val id = PdfLayout.place(1654, 2339, PageSize.A4, fullBleed = true, numbers = true)
        assertEquals(0.0, id.x, 0.5); assertEquals(595.0, id.w, 0.5)
        val fit = PdfLayout.place(1000, 500, PageSize.FIT, fullBleed = false, numbers = false)
        assertEquals(595.0, fit.pageW, 1e-6); assertEquals(297.5, fit.pageH, 1e-6)
        // Pixels along the longer side: an A4 page at 300 dpi.
        assertEquals(3508, PdfLayout.place(2480, 3508, PageSize.A4, true, false).pixels(300), 2.0)
    }

    @Test fun bitsArePackedWhiteAsOne() {
        val m = Mat(2, 10, org.opencv.core.CvType.CV_8UC1)
        m.put(0, 0, ByteArray(20) { if (it % 3 == 0) 0 else 255.toByte() })
        val packed = PdfLayout.packBits(m)
        // Row 0: pixels 0,3,6,9 black → 0110 1101 10xx xxxx; rows padded to 2 bytes each.
        assertEquals(4, packed.size)
        assertEquals(0b01101101, packed[0].toInt() and 255)
        assertEquals(0b10000000, packed[1].toInt() and 0xC0)
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Double) = assertTrue("$actual, want $expected", abs(expected - actual) <= tolerance)

    /** A page drawn at 72 dpi, as grey levels row by row, with its width. */
    private class Drawn(val w: Int, val grey: IntArray)

    /**
     * The unit tests compile against Android's classes, which have no java.awt, so PDFBox's picture of the page
     * (a BufferedImage) is only reached by reflection; the JVM running the tests has it.
     */
    private fun render(doc: PDDocument, page: Int): Drawn {
        val int = Int::class.javaPrimitiveType
        val img = PDFRenderer::class.java.getMethod("renderImageWithDPI", int, Float::class.javaPrimitiveType, ImageType::class.java)
            .invoke(PDFRenderer(doc), page, 72f, ImageType.RGB)
        val w = img.javaClass.getMethod("getWidth").invoke(img) as Int
        val h = img.javaClass.getMethod("getHeight").invoke(img) as Int
        val rgb = img.javaClass.getMethod("getRGB", int, int, int, int, IntArray::class.java, int, int).invoke(img, 0, 0, w, h, null, 0, w) as IntArray
        return Drawn(w, IntArray(rgb.size) { val p = rgb[it]; (((p shr 16) and 255) * 299 + ((p shr 8) and 255) * 587 + (p and 255) * 114) / 1000 })
    }

    /** Mean grey difference between the rendered page and [img] scaled into its place on it. */
    private fun difference(drawn: Drawn, img: Mat, pl: Placement): Double {
        val g = TestPages.gray(img)
        val w = pl.w.roundToInt(); val h = pl.h.roundToInt()
        val small = Mat()
        Imgproc.resize(g, small, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        val px = TestPages.bytes(small)
        val left = pl.x.roundToInt(); val top = (pl.pageH - pl.y - pl.h).roundToInt()
        var sum = 0.0; var n = 0
        for (y in 2 until h - 2) for (x in 2 until w - 2) {
            val want = px[y * w + x].toInt() and 255
            val got = drawn.grey[(top + y) * drawn.w + left + x]
            sum += abs(want - got); n++
        }
        return sum / n
    }

    companion object {
        init { nu.pattern.OpenCV.loadLocally() }
    }
}
