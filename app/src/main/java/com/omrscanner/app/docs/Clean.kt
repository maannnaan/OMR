package com.omrscanner.app.docs

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** How a page is drawn. [id] is what doc_pages.filter stores, so the names of old rows still read. */
enum class Look(val id: String, val label: String) {
    CLEAN("enhanced", "Clean"),
    GREY("gray", "Grey"),
    BW("bw", "B & W"),
    ORIGINAL("original", "Original");

    companion object {
        fun of(id: String?): Look = entries.firstOrNull { it.id == id } ?: CLEAN
    }
}

/**
 * Turning a photographed page into something that looks like a good photocopy — on OpenCV Mats only, so it
 * runs the same on the phone and in the tests on a computer.
 *
 * Everything starts from one idea: work out the paper's own lighting and divide it away. A shadow across the
 * page, a yellow lamp, paper that has gone grey — each is a slow change in brightness over the page, while
 * ink is a fast one. Lift the ink out (a grey "closing": the dark strokes are replaced by the paper around
 * them), blur what is left wide, and you have the light falling on blank paper at every point. The page
 * divided by that is the page under perfectly even white light: paper at 255, ink as dark as it really is.
 *
 * That estimate is made on a small copy and scaled back up — lighting is smooth, so nothing is lost, and the
 * expensive part costs a fraction of the work on a full-size page.
 */
object Clean {

    /** The longest side the lighting is estimated at. */
    private const val WORK = 900.0

    /**
     * A big dark area (a black box, a dark photograph) is not lighting, but the closing cannot tell: it would be
     * divided away into grey. The lighting is never taken to be darker than this share of the paper's own
     * brightness, so shadows (rarely below a third) are corrected and solid dark areas stay dark.
     */
    private const val FLOOR = 0.3

    /** [rgb] (8UC3, RGB order) drawn as [look]: 8UC3 for Clean and Original, 8UC1 for Grey and B & W. */
    fun apply(rgb: Mat, look: Look): Mat = when (look) {
        Look.ORIGINAL -> rgb.clone()
        Look.CLEAN -> clean(rgb)
        Look.GREY -> grey(rgb)
        Look.BW -> blackAndWhite(rgb)
    }

    /**
     * [rgb], an ID card, drawn as [look]. A card is small and evenly lit, and mostly colour and photograph, which
     * the lighting fix would wash out (a big area of colour looks to it like lighting): so Clean and Grey only
     * set the levels and sharpen. Black and white is the same as for a page.
     */
    fun card(rgb: Mat, look: Look): Mat = when (look) {
        Look.ORIGINAL -> rgb.clone()
        Look.BW -> blackAndWhite(rgb)
        Look.CLEAN, Look.GREY -> {
            val src = if (look == Look.GREY) Mat().also { Imgproc.cvtColor(rgb, it, Imgproc.COLOR_RGB2GRAY) } else rgb
            val lum = if (src.channels() == 1) src else Mat().also { Imgproc.cvtColor(src, it, Imgproc.COLOR_RGB2GRAY) }
            val black = percentile(lum, 0.005).coerceIn(0.0, 70.0)
            val white = percentile(lum, 0.995).coerceIn(170.0, 255.0)
            if (lum !== src) lum.release()
            val out = Mat()
            stretch(src, out, black, max(white, black + 80.0))
            if (src !== rgb) src.release()
            sharpen(out)
            out
        }
    }

    /** Colour kept: the lighting divided away, the ink brought up to black, the edges sharpened. */
    fun clean(rgb: Mat): Mat {
        val flat = flatten(rgb)
        val lum = Mat()
        Imgproc.cvtColor(flat, lum, Imgproc.COLOR_RGB2GRAY)
        val (black, white) = levels(lum)
        lum.release()
        val out = Mat()
        stretch(flat, out, black, white)
        flat.release()
        deepen(out)
        sharpen(out)
        return out
    }

    /** The same, in grey. */
    fun grey(rgb: Mat): Mat {
        val g = Mat()
        Imgproc.cvtColor(rgb, g, Imgproc.COLOR_RGB2GRAY)
        val flat = flatten(g)
        g.release()
        val (black, white) = levels(flat)
        val out = Mat()
        stretch(flat, out, black, white)
        flat.release()
        deepen(out)
        sharpen(out)
        return out
    }

    /**
     * Black ink on white paper and nothing else. After the lighting is divided away the paper is even, so one
     * threshold for the whole page is right everywhere — no hollow strokes and no black blotches in a shadow,
     * which is what a threshold that adapts to its neighbourhood does to a thick heading or a dark corner.
     * Then specks too small to be any letter or dot are removed.
     */
    fun blackAndWhite(rgb: Mat): Mat {
        val g = Mat()
        if (rgb.channels() == 1) rgb.copyTo(g) else Imgproc.cvtColor(rgb, g, Imgproc.COLOR_RGB2GRAY)
        val flat = flatten(g)
        g.release()
        // The grain smoothed away first: otherwise a thin stroke in a dim corner breaks up into crumbs (and the
        // crumbs are then taken for specks), and every letter gets a ragged edge.
        Imgproc.GaussianBlur(flat, flat, Size(0.0, 0.0), max(0.5, max(flat.cols(), flat.rows()) / 3200.0))
        // Black from white just past halfway between the page's ink and its paper: halfway keeps every stroke
        // as thick as it is, and a little towards the paper keeps the faint middle of a thin one. (Otsu's
        // method, the usual choice, sits far towards the paper on a page that is mostly paper, and thickens
        // every letter until its holes fill in.) Held to a sane band, so a blank page does not turn its grain
        // to ink and a page of pencil still comes out.
        val ink = percentile(flat, 0.004)
        val paper = percentile(flat, 0.55)
        val t = (ink + 0.56 * (paper - ink)).coerceIn(110.0, 205.0)
        val bin = Mat()
        Imgproc.threshold(flat, bin, t, 255.0, Imgproc.THRESH_BINARY)
        // Hairlines too: the thin strokes of a calligraphic font (the tail of ে) or a fine pen are a pixel or two
        // wide and come out only grey, lighter than the line above. A "black hat" (the page with everything
        // that thin filled in, less the page) finds exactly them — never the edge of a thicker stroke, which
        // stays where it is.
        val hk = if (max(flat.cols(), flat.rows()) > 2800) 5.0 else 3.0
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(hk, hk))
        val hat = Mat()
        Imgproc.morphologyEx(flat, hat, Imgproc.MORPH_BLACKHAT, kernel)
        kernel.release()
        Imgproc.threshold(hat, hat, 32.0, 255.0, Imgproc.THRESH_BINARY)
        val inked = Mat()
        Imgproc.threshold(flat, inked, 218.0, 255.0, Imgproc.THRESH_BINARY_INV)
        Core.bitwise_and(hat, inked, hat)
        inked.release()
        bin.setTo(Scalar(0.0), hat)
        hat.release()
        flat.release()
        despeckle(bin)
        return bin
    }

    /**
     * The page under even white light: [src] (1 or 3 channels) divided by its own lighting, per channel, so a
     * tint goes too and coloured ink keeps its colour.
     */
    fun flatten(src: Mat): Mat {
        val bg = background(src)
        val out = Mat()
        Core.divide(src, bg, out, 255.0)
        bg.release()
        return out
    }

    /** The light falling on blank paper at every point of [src] (same size and channels). */
    fun background(src: Mat): Mat {
        val longest = max(src.cols(), src.rows()).toDouble()
        val scale = min(1.0, WORK / longest)
        val small = Mat()
        Imgproc.resize(src, small, Size(), scale, scale, Imgproc.INTER_AREA)
        // Grain first, or the closing (a local maximum, at heart) would take the paper for as bright as its
        // brightest specks of noise, and paper in a shadow, where noise is strongest, would come out grey.
        Imgproc.GaussianBlur(small, small, Size(0.0, 0.0), 1.5)
        // A closing a little wider than any stroke of body text or a heading on the small copy lifts the ink out.
        val k = odd((max(small.cols(), small.rows()) / 30.0).roundToInt().coerceAtLeast(9))
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(k.toDouble(), k.toDouble()))
        val closed = Mat()
        Imgproc.morphologyEx(small, closed, Imgproc.MORPH_CLOSE, kernel)
        kernel.release()
        small.release()
        // A median, not a wide blur, smooths what is left: it keeps the edge of a shadow where it is, where a
        // blur would spread it and leave a grey band along the shadow's dark side.
        val smooth = Mat()
        Imgproc.medianBlur(closed, smooth, k)
        closed.release()
        Imgproc.GaussianBlur(smooth, smooth, Size(0.0, 0.0), 2.0)
        // Never darker than FLOOR of the paper itself (its brightest tenth, per channel): see FLOOR.
        val floors = DoubleArray(4)
        for (c in 0 until smooth.channels()) {
            val ch = Mat()
            Core.extractChannel(smooth, ch, c)
            floors[c] = percentile(ch, 0.9) * FLOOR
            ch.release()
        }
        Core.max(smooth, Scalar(floors[0], floors[1], floors[2], floors[3]), smooth)
        val full = Mat()
        Imgproc.resize(smooth, full, src.size(), 0.0, 0.0, Imgproc.INTER_LINEAR)
        smooth.release()
        return full
    }

    /**
     * Where the stretch puts black and white, from the page's own brightness: black at the darkest ink (the
     * darkest 0.4% of the page), white a little under the paper, so the paper's grain goes to white with it
     * while anything fainter than paper — pencil, a highlighter — stays. Held to sane bounds, so a blank page
     * or a photograph is not stretched into noise.
     */
    fun levels(gray: Mat): Pair<Double, Double> {
        val black = percentile(gray, 0.004).coerceIn(0.0, 110.0)
        val white = (percentile(gray, 0.55) - 12.0).coerceIn(200.0, 243.0)
        return black to max(white, black + 80.0)
    }

    /** Maps [black] → 0 and [white] → 255, saturating. */
    private fun stretch(src: Mat, dst: Mat, black: Double, white: Double) {
        val a = 255.0 / (white - black)
        src.convertTo(dst, -1, a, -black * a)
    }

    /** A gentle curve that darkens the half-tones along the edges of strokes, so text reads bolder; white stays white. */
    private fun deepen(img: Mat) {
        val lut = Mat(1, 256, CvType.CV_8U)
        val table = ByteArray(256) { i -> (255.0 * (i / 255.0).pow(1.35)).roundToInt().coerceIn(0, 255).toByte() }
        lut.put(0, 0, table)
        Core.LUT(img, lut, img)
        lut.release()
    }

    /** A light unsharp mask: edges of letters crisp, the paper left alone. */
    private fun sharpen(img: Mat) {
        val blur = Mat()
        Imgproc.GaussianBlur(img, blur, Size(0.0, 0.0), 1.0)
        Core.addWeighted(img, 1.5, blur, -0.5, 0.0, img)
        blur.release()
    }

    /**
     * Removes stray specks from a black-on-white [bin] (8UC1, 0 or 255), in place: marks smaller than a full
     * stop with no other ink near them. Size alone would not do: the dot of র, ড় and য়, a decimal point, the
     * dots of ঃ are as small as any speck, and so are the crumbs a faint thin stroke can break into — but they
     * all sit right beside other ink, and specks of dust or paper grain sit alone.
     */
    fun despeckle(bin: Mat) {
        val longest = max(bin.cols(), bin.rows()).toDouble()
        val minArea = max(4, ((longest / 1600.0).pow(2) * 8.0).roundToInt())
        val near = max(3, (longest / 400.0).roundToInt())
        val ink = Mat()
        Core.bitwise_not(bin, ink)
        val labels = Mat(); val stats = Mat(); val centroids = Mat()
        val n = Imgproc.connectedComponentsWithStats(ink, labels, stats, centroids, 8, CvType.CV_32S)
        centroids.release()
        val st = IntArray(n * stats.cols())
        stats.get(0, 0, st)
        val area = IntArray(n) { st[it * stats.cols() + Imgproc.CC_STAT_AREA] }
        stats.release()
        val small = BooleanArray(n) { it > 0 && area[it] < minArea }
        if (small.none { it }) { ink.release(); labels.release(); return }
        // The ink grown by `near`: marks that end up in one blob are near each other.
        val grown = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(near * 2.0 + 1, near * 2.0 + 1))
        Imgproc.dilate(ink, grown, kernel)
        kernel.release()
        ink.release()
        val groups = Mat()
        val gn = Imgproc.connectedComponents(grown, groups, 8, CvType.CV_32S)
        grown.release()
        val w = bin.cols(); val h = bin.rows()
        val row = IntArray(w); val grp = IntArray(w)
        val px = ByteArray(w)
        val groupInk = LongArray(gn)
        val groupOf = IntArray(n) { -1 }
        for (y in 0 until h) {
            labels.get(y, 0, row)
            groups.get(y, 0, grp)
            for (x in 0 until w) {
                val l = row[x]
                if (l == 0) continue
                groupInk[grp[x]]++
                if (small[l] && groupOf[l] < 0) groupOf[l] = grp[x]
            }
        }
        groups.release()
        // A small mark with its blob to itself is a speck.
        val speck = BooleanArray(n) { small[it] && groupOf[it] >= 0 && groupInk[groupOf[it]] <= area[it] }
        if (speck.any { it }) for (y in 0 until h) {
            labels.get(y, 0, row)
            var touched = false
            for (x in 0 until w) if (speck[row[x]]) { if (!touched) { bin.get(y, 0, px); touched = true }; px[x] = 255.toByte() }
            if (touched) bin.put(y, 0, px)
        }
        labels.release()
    }

    /** The value below which [share] of the pixels of a 1-channel 8-bit [gray] lie. */
    fun percentile(gray: Mat, share: Double): Double {
        val m = if (gray.type() == CvType.CV_8UC1) gray else Mat().also { gray.convertTo(it, CvType.CV_8U) }
        val hist = IntArray(256)
        val bytes = ByteArray(m.cols())
        for (y in 0 until m.rows()) {
            m.get(y, 0, bytes)
            for (b in bytes) hist[b.toInt() and 255]++
        }
        if (m !== gray) m.release()
        val total = m.rows().toLong() * m.cols()
        val target = (total * share).toLong()
        var acc = 0L
        for (v in 0..255) { acc += hist[v]; if (acc > target) return v.toDouble() }
        return 255.0
    }

    private fun odd(n: Int) = if (n % 2 == 0) n + 1 else n

    /** JPEG bytes of [img] (RGB 8UC3 or grey 8UC1) at [quality]. */
    fun jpeg(img: Mat, quality: Int): ByteArray {
        val bgr = if (img.channels() == 3) Mat().also { Imgproc.cvtColor(img, it, Imgproc.COLOR_RGB2BGR) } else img
        val buf = MatOfByte()
        org.opencv.imgcodecs.Imgcodecs.imencode(".jpg", bgr, buf, org.opencv.core.MatOfInt(org.opencv.imgcodecs.Imgcodecs.IMWRITE_JPEG_QUALITY, quality))
        if (bgr !== img) bgr.release()
        val out = buf.toArray()
        buf.release()
        return out
    }
}
