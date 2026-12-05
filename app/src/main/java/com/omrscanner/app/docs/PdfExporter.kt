package com.omrscanner.app.docs

import com.omrscanner.app.data.db.DocPageEntity
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.max

/** Builds a PDF with one page per scanned page, in the order given (see PdfWriter, PdfLayout). */
object PdfExporter {

    /** Writes [pages] to [out] as a PDF; returns its size in bytes. */
    fun export(pages: List<DocPageEntity>, out: File, size: PageSize, quality: PdfQuality, pageNumbers: Boolean, title: String?): Long {
        out.parentFile?.mkdirs()
        out.outputStream().buffered(1 shl 16).use { os ->
            val pdf = PdfWriter(os)
            pages.forEachIndexed { i, page ->
                val pl = placement(page, size, pageNumbers) ?: return@forEachIndexed
                val look = Look.of(page.filter)
                val m = render(page, pl, look, quality) ?: return@forEachIndexed
                val image = PdfLayout.image(m, look, quality.jpeg)
                m.release()
                pdf.page(pl.pageW, pl.pageH, image, pl.x, pl.y, pl.w, pl.h, if (pageNumbers) "${i + 1}" else null)
            }
            pdf.finish(title)
        }
        return out.length()
    }

    private fun placement(page: DocPageEntity, size: PageSize, numbers: Boolean): Placement? {
        val (w, h) = ImageOps.renderedSize(page) ?: return null
        return PdfLayout.place(w, h, size, fullBleed = page.kind == "id", numbers = numbers)
    }

    /** The page at the pixels [quality] asks for where it sits on paper; black and white may be drawn up to them. */
    private fun render(page: DocPageEntity, pl: Placement, look: Look, quality: PdfQuality): Mat? {
        val bw = look == Look.BW
        return ImageOps.renderMat(page, pl.pixels(if (bw) quality.bwDpi else quality.dpi), look, upscale = bw)
    }

    /**
     * What the PDF of [pages] will weigh at each quality, measured: up to three of its pages (first, middle,
     * last) drawn once at the sharpest quality, scaled down for the others and compressed at each, then scaled
     * up to the whole document.
     */
    fun estimate(pages: List<DocPageEntity>, size: PageSize, pageNumbers: Boolean): Map<PdfQuality, Long> {
        if (pages.isEmpty()) return PdfQuality.entries.associateWith { 0L }
        val sample = listOf(0, pages.size / 2, pages.size - 1).distinct().map { pages[it] }
        val sums = PdfQuality.entries.associateWith { 0L }.toMutableMap()
        var measured = 0
        for (page in sample) {
            val pl = placement(page, size, pageNumbers) ?: continue
            val look = Look.of(page.filter)
            val top = render(page, pl, look, PdfQuality.HIGH) ?: continue
            for (q in PdfQuality.entries) {
                val px = pl.pixels(if (look == Look.BW) q.bwDpi else q.dpi)
                val m = if (px >= max(top.cols(), top.rows())) top else PageGeometry.fit(top, px).also {
                    if (look == Look.BW) Imgproc.threshold(it, it, 127.0, 255.0, Imgproc.THRESH_BINARY)
                }
                sums[q] = sums.getValue(q) + PdfLayout.image(m, look, q.jpeg).bytes
                if (m !== top) m.release()
            }
            top.release()
            measured++
        }
        if (measured == 0) return PdfQuality.entries.associateWith { 0L }
        // Each page's own objects and the file's table add a little besides the pictures.
        return sums.mapValues { (_, sum) -> sum * pages.size / measured + 1500L + 400L * pages.size }
    }
}
