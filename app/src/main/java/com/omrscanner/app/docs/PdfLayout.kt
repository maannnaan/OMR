package com.omrscanner.app.docs

import org.opencv.core.Mat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PageSize(val label: String, val w: Int, val h: Int) {
    A4("A4", 595, 842), LETTER("Letter", 612, 792), FIT("Fit to scan", 0, 0)
}

/**
 * How sharp, and so how big, a PDF comes out: [dpi] dots to the inch of paper for colour and grey pages, saved
 * as JPEG at [jpeg] quality, and [bwDpi] for black-and-white pages, which at one bit a pixel can afford to be
 * sharper.
 */
enum class PdfQuality(val label: String, val hint: String, val dpi: Int, val jpeg: Int, val bwDpi: Int) {
    SMALL("For WhatsApp", "Small, clear on a phone", 150, 60, 200),
    STANDARD("Standard", "Sharp on any screen", 200, 72, 240),
    HIGH("For printing", "Sharpest, biggest", 300, 82, 300),
}

/** Where a picture goes on its PDF page, in points from the page's bottom left. */
data class Placement(val pageW: Double, val pageH: Double, val x: Double, val y: Double, val w: Double, val h: Double) {
    /** Pixels along the picture's longer side to give [dpi] dots to the inch on paper. */
    fun pixels(dpi: Int): Int = (max(w, h) / 72.0 * dpi).roundToInt().coerceAtLeast(1)
}

object PdfLayout {

    const val MARGIN = 22.0
    const val NUMBER_SPACE = 18.0

    /**
     * A [imgW] × [imgH] picture placed on a page of [size]: as large as fits inside the margins, centred, with
     * room kept at the foot for page [numbers]. [fullBleed] pages (an ID card page, already laid out at true
     * size on A4) fill the page, so a printout is life-size. Fit to scan makes the page the picture's shape.
     */
    fun place(imgW: Int, imgH: Int, size: PageSize, fullBleed: Boolean, numbers: Boolean): Placement {
        val pw = if (size == PageSize.FIT) 595.0 else size.w.toDouble()
        val ph = if (size == PageSize.FIT) (595.0 * imgH / imgW) else size.h.toDouble()
        val margin = if (size == PageSize.FIT || fullBleed) 0.0 else MARGIN
        val bottom = if (numbers && size != PageSize.FIT && !fullBleed) NUMBER_SPACE else 0.0
        val boxW = pw - 2 * margin
        val boxH = ph - 2 * margin - bottom
        val s = min(boxW / imgW, boxH / imgH)
        val w = imgW * s
        val h = imgH * s
        val x = (pw - w) / 2
        val top = margin + (boxH - h) / 2
        return Placement(pw, ph, x, ph - top - h, w, h)
    }

    /**
     * A finished page as a PDF picture: black-and-white ([look] B & W) at one bit a pixel, colour and grey as
     * JPEG at [jpegQuality].
     */
    fun image(img: Mat, look: Look, jpegQuality: Int): PdfImage = when {
        look == Look.BW && img.channels() == 1 -> PdfImage.Bits.of(packBits(img), img.cols(), img.rows())
        else -> PdfImage.Jpeg(Clean.jpeg(img, jpegQuality), img.cols(), img.rows(), gray = img.channels() == 1)
    }

    /** A black-and-white [bin] (8UC1; ≥ 128 is white) packed one bit a pixel, 1 for white, rows padded to bytes. */
    fun packBits(bin: Mat): ByteArray {
        val w = bin.cols()
        val h = bin.rows()
        val rowBytes = (w + 7) / 8
        val out = ByteArray(rowBytes * h)
        val row = ByteArray(w)
        for (y in 0 until h) {
            bin.get(y, 0, row)
            val base = y * rowBytes
            var acc = 0
            for (x in 0 until w) {
                if ((row[x].toInt() and 255) >= 128) acc = acc or (0x80 ushr (x and 7))
                if (x and 7 == 7) { out[base + (x shr 3)] = acc.toByte(); acc = 0 }
            }
            if (w and 7 != 0) out[base + (w shr 3)] = acc.toByte()
        }
        return out
    }
}
