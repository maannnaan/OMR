package com.omrscanner.app.docs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.omrscanner.app.data.db.DocPageEntity
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Scanned pages from picture file to finished page, on the phone: the picture is loaded no bigger than needed,
 * then trimmed, straightened, drawn in its look and turned — every step kept beside the picture, never cut into
 * it, so each can be changed or undone. The image work itself is in Clean, PageGeometry and Orientation (plain
 * OpenCV, tested on a computer); this is where Android's bitmaps meet it.
 */
object ImageOps {

    /** Finished pages drawn lately, by everything that changes how they look: going back to a page is instant. */
    private val cache = object : LruCache<String, Bitmap>(min(Runtime.getRuntime().maxMemory() / 6, 96L shl 20).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private fun key(p: DocPageEntity, maxDim: Int, look: Look, what: String) =
        "$what|${p.id}|${p.imagePath}|${p.backImagePath}|${look.id}|${p.rotation}|${p.crop}|${p.skew}|$maxDim"

    /** Decode a file no larger than needed for [maxDim] on its longest side (a power-of-two step above it). */
    fun load(path: String, maxDim: Int): Bitmap? {
        val (w, h) = bounds(path) ?: return null
        var sample = 1
        while (max(w, h) / (sample * 2) >= maxDim) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** A picture file's width and height, without decoding it. */
    fun bounds(path: String): Pair<Int, Int>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
    }

    fun toMat(b: Bitmap): Mat {
        val rgba = Mat()
        val src = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
        Utils.bitmapToMat(src, rgba)
        if (src !== b) src.recycle()
        val rgb = Mat()
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
        rgba.release()
        return rgb
    }

    /** RGB, grey or black-and-white [m] as a bitmap. */
    fun toBitmap(m: Mat): Bitmap {
        val out = Bitmap.createBitmap(m.cols(), m.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(m, out)
        return out
    }

    private inline fun Mat.into(step: (Mat) -> Mat): Mat {
        val next = step(this)
        if (next !== this) release()
        return next
    }

    /** The finished page's width and height in the picture's own pixels (an ID page: A4's shape). */
    fun renderedSize(page: DocPageEntity): Pair<Int, Int>? {
        val (w, h) = if (page.kind == "id") ID_W to ID_H else {
            val (sw, sh) = bounds(page.imagePath) ?: return null
            PageGeometry.outputSize(sw, sh, Quad.decode(page.crop), page.skew)
        }
        return if (page.rotation % 180 != 0) h to w else w to h
    }

    /**
     * The page as it will be in the PDF: trimmed, straightened, drawn in [look] and turned, its longer side
     * [maxDim] pixels — or the picture's own size if that is smaller, unless [upscale] (black and white is drawn
     * sharper from a bigger grey picture than from a small one blown up).
     */
    fun renderMat(page: DocPageEntity, maxDim: Int, look: Look = Look.of(page.filter), upscale: Boolean = false): Mat? =
        if (page.kind == "id") idPage(page, maxDim, look) else docPage(page, maxDim, look, upscale)

    private fun docPage(page: DocPageEntity, maxDim: Int, look: Look, upscale: Boolean): Mat? {
        val (sw, sh) = bounds(page.imagePath) ?: return null
        val quad = Quad.decode(page.crop)?.takeUnless { it.isFull() }
        val (fw, fh) = PageGeometry.outputSize(sw, sh, quad, page.skew)
        val longest = max(fw, fh)
        val target = if (upscale) maxDim else min(maxDim, longest)
        val bmp = load(page.imagePath, ceil(max(sw, sh) * target.toDouble() / longest).toInt()) ?: return null
        var m = toMat(bmp)
        bmp.recycle()
        if (quad != null) m = m.into { PageGeometry.warp(it, quad) }
        if (abs(page.skew) >= 0.05f) m = m.into { PageGeometry.straighten(it, page.skew) }
        m = m.into { PageGeometry.fit(it, target) }
        m = m.into { Clean.apply(it, look) }
        return m.into { PageGeometry.turn(it, page.rotation) }
    }

    /**
     * Front above back on an A4-shaped white page at true card size (85.6 × 54 mm), so a printout of the page
     * is a life-size photocopy of the card. Each card keeps its colours: see Clean.card.
     */
    private fun idPage(page: DocPageEntity, maxDim: Int, look: Look): Mat? {
        val pageH = maxDim
        val pageW = (maxDim * ID_W.toDouble() / ID_H).roundToInt()
        val cardW = (85.6 / 297.0 * pageH).roundToInt()
        val front = card(page.imagePath, cardW, look) ?: return null
        val back = page.backImagePath?.let { card(it, cardW, look) }
        val grey = front.channels() == 1
        val canvas = Mat(pageH, pageW, if (grey) CvType.CV_8UC1 else CvType.CV_8UC3, if (grey) Scalar(255.0) else Scalar(255.0, 255.0, 255.0))
        val cards = listOfNotNull(front, back)
        val gap = (pageH * 0.06).roundToInt()
        var y = max(0, (pageH - cards.sumOf { it.rows() } - gap * (cards.size - 1)) / 2)
        for (c in cards) {
            val x = max(0, (pageW - c.cols()) / 2)
            val h = min(c.rows(), pageH - y)
            if (h > 0) c.submat(0, h, 0, min(c.cols(), pageW)).copyTo(canvas.submat(Rect(x, y, min(c.cols(), pageW), h)))
            y += c.rows() + gap
            c.release()
        }
        return canvas.into { PageGeometry.turn(it, page.rotation) }
    }

    private fun card(path: String, cardW: Int, look: Look): Mat? {
        val bmp = load(path, cardW) ?: return null
        var m = toMat(bmp)
        bmp.recycle()
        val h = (m.rows() * cardW.toDouble() / m.cols()).roundToInt().coerceAtLeast(1)
        m = m.into { PageGeometry.resize(it, cardW, h) }
        return m.into { Clean.card(it, look) }
    }

    /** The finished page if it was drawn lately (see [renderPage]), at once and without drawing it. */
    fun cachedPage(page: DocPageEntity, maxDim: Int, look: Look = Look.of(page.filter)): Bitmap? = cache.get(key(page, maxDim, look, "page"))

    /** The finished page for the screen, from the cache when it was drawn lately. Shared: never recycle it. */
    fun renderPage(page: DocPageEntity, maxDim: Int, look: Look = Look.of(page.filter)): Bitmap? {
        val k = key(page, maxDim, look, "page")
        cache.get(k)?.let { return it }
        val m = renderMat(page, maxDim, look) ?: return null
        val b = toBitmap(m)
        m.release()
        cache.put(k, b)
        return b
    }

    /**
     * The picture as it was scanned, untrimmed and in its own colours, turned as the page is: what the trim
     * screen draws its corners on. Shared: never recycle it.
     */
    fun renderPicture(page: DocPageEntity, maxDim: Int): Bitmap? {
        val k = key(page.copy(crop = null, skew = 0f, filter = Look.ORIGINAL.id), maxDim, Look.ORIGINAL, "picture")
        cache.get(k)?.let { return it }
        val bmp = load(page.imagePath, maxDim) ?: return null
        var m = toMat(bmp)
        bmp.recycle()
        m = m.into { PageGeometry.fit(it, min(maxDim, max(it.cols(), it.rows()))) }
        m = m.into { PageGeometry.turn(it, page.rotation) }
        val b = toBitmap(m)
        m.release()
        cache.put(k, b)
        return b
    }

    /** Which way up the picture at [path] reads, for turning new pages upright (see Orientation). */
    fun orientation(path: String): PageOrientation? {
        val bmp = load(path, 1600) ?: return null
        val m = toMat(bmp)
        bmp.recycle()
        return Orientation.detect(m).also { m.release() }
    }

    /** Where the page's edges are in its picture (see PageGeometry.detect), as stored, before turning. */
    fun findEdges(page: DocPageEntity): Quad? {
        val bmp = load(page.imagePath, 1000) ?: return null
        val m = toMat(bmp)
        bmp.recycle()
        return PageGeometry.detect(m).also { m.release() }
    }

    /** The angle that lays the page's lines of text level, once trimmed (see PageGeometry.skew). */
    fun findSkew(page: DocPageEntity): Float? {
        val m = renderMat(page.copy(skew = 0f, rotation = 0, kind = "doc"), 1400, Look.ORIGINAL) ?: return null
        return PageGeometry.skew(m).also { m.release() }
    }

    /** A4 at 200 dpi: the shape (and, for size guesses, the size) of an ID page. */
    private const val ID_W = 1654
    private const val ID_H = 2339
}
