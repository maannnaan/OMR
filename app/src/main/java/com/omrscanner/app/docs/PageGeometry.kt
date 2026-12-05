package com.omrscanner.app.docs

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.util.Locale
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A point on a picture as fractions of its width and height: (0, 0) top left, (1, 1) bottom right. */
data class Corner(val x: Float, val y: Float) {
    /** The same point once the picture is turned [degrees] clockwise, a quarter turn at a time. */
    fun turned(degrees: Int): Corner = when (((degrees % 360) + 360) % 360) {
        90 -> Corner(1 - y, x)
        180 -> Corner(1 - x, 1 - y)
        270 -> Corner(y, 1 - x)
        else -> this
    }
}

/** Where the page is in a picture: its four corners, clockwise from the top left. */
data class Quad(val tl: Corner, val tr: Corner, val br: Corner, val bl: Corner) {

    val corners: List<Corner> get() = listOf(tl, tr, br, bl)

    /** The whole picture, give or take [slack] on every side: nothing to trim. */
    fun isFull(slack: Float = 0.004f): Boolean =
        abs(tl.x) <= slack && abs(tl.y) <= slack && abs(1 - tr.x) <= slack && abs(tr.y) <= slack &&
            abs(1 - br.x) <= slack && abs(1 - br.y) <= slack && abs(bl.x) <= slack && abs(1 - bl.y) <= slack

    /** As doc_pages.crop stores it: "x,y" four times, clockwise from the top left. */
    fun encode(): String = corners.joinToString(",") { String.format(Locale.US, "%.5f,%.5f", it.x, it.y) }

    /**
     * This outline on the picture turned [degrees] clockwise: how the trim screen shows a page that is turned
     * (the crop is stored on the picture as scanned). turned(-degrees) takes it back.
     */
    fun turned(degrees: Int): Quad = if (((degrees % 360) + 360) % 360 == 0) this else ordered(corners.map { it.turned(degrees) })

    /** The share of the picture inside the outline (0 to 1). */
    fun area(): Float {
        val p = corners
        var twice = 0f
        for (i in 0 until 4) twice += p[i].x * p[(i + 1) % 4].y - p[(i + 1) % 4].x * p[i].y
        return abs(twice) / 2
    }

    companion object {
        val FULL = Quad(Corner(0f, 0f), Corner(1f, 0f), Corner(1f, 1f), Corner(0f, 1f))

        fun decode(s: String?): Quad? {
            val v = s?.split(',')?.mapNotNull { it.trim().toFloatOrNull() } ?: return null
            if (v.size != 8) return null
            return Quad(Corner(v[0], v[1]), Corner(v[2], v[3]), Corner(v[4], v[5]), Corner(v[6], v[7]))
        }

        /** Four corners in any order, put clockwise from the one nearest the top left. */
        fun ordered(points: List<Corner>): Quad {
            require(points.size == 4)
            val cx = points.sumOf { it.x.toDouble() } / 4
            val cy = points.sumOf { it.y.toDouble() } / 4
            // Clockwise on screen (y grows downwards) is increasing angle.
            val round = points.sortedBy { atan2(it.y - cy, it.x - cx) }
            val first = round.indices.minBy { round[it].x + round[it].y }
            val p = List(4) { round[(first + it) % 4] }
            return Quad(p[0], p[1], p[2], p[3])
        }
    }
}

/**
 * The page's place in a picture: finding its edges, cutting it out square, and straightening it. OpenCV Mats
 * only, so it runs the same on the phone and in the tests on a computer.
 */
object PageGeometry {

    /** The longest side edges are looked for at. Edges are big things; a small copy finds them as well. */
    private const val WORK = 720.0

    /** A page has to cover at least this share of the picture to be taken for one. */
    private const val MIN_AREA = 0.18

    /** How much brighter (or darker) the paper has to be than what is around it, in grey levels. */
    private const val MIN_CONTRAST = 18.0

    /**
     * Finds the page in [rgb]: the largest four-sided outline in it that is clearly paper against something
     * else, or null if there is none worth trusting. Lit paper against a darker surface, as the scanning tips
     * ask for, gives a clean outline; failing that, the bright paper is told from what is around it by
     * brightness alone.
     */
    fun detect(rgb: Mat): Quad? {
        val gray = Mat()
        if (rgb.channels() == 1) rgb.copyTo(gray) else Imgproc.cvtColor(rgb, gray, Imgproc.COLOR_RGB2GRAY)
        val scale = min(1.0, WORK / max(gray.cols(), gray.rows()))
        if (scale < 1.0) Imgproc.resize(gray, gray, Size(), scale, scale, Imgproc.INTER_AREA)
        // Text and pictures on the page are a forest of edges that hide its outline; a closing a little wider
        // than any stroke paints them over with the paper around them, leaving one bright, plain sheet.
        val k = odd((max(gray.cols(), gray.rows()) / 60.0).roundToInt().coerceAtLeast(5))
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(k.toDouble(), k.toDouble()))
        val plain = Mat()
        Imgproc.morphologyEx(gray, plain, Imgproc.MORPH_CLOSE, kernel)
        kernel.release()
        Imgproc.GaussianBlur(plain, plain, Size(5.0, 5.0), 0.0)
        val w = gray.cols(); val h = gray.rows()
        gray.release()

        val found = fromEdges(plain, 40.0, 120.0) ?: fromEdges(plain, 15.0, 45.0) ?: fromBrightness(plain)
        plain.release()
        return found?.let { pts ->
            Quad.ordered(pts.map { Corner((it.x / (w - 1)).toFloat().coerceIn(0f, 1f), (it.y / (h - 1)).toFloat().coerceIn(0f, 1f)) })
        }
    }

    /** The largest believable four-sided outline among the picture's edges. */
    private fun fromEdges(plain: Mat, low: Double, high: Double): List<Point>? {
        val edges = Mat()
        Imgproc.Canny(plain, edges, low, high)
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
        Imgproc.dilate(edges, edges, kernel)
        kernel.release()
        val found = bestQuad(edges, plain)
        edges.release()
        return found
    }

    /** The bright sheet told from a darker surround by brightness alone, for an outline too soft to give edges. */
    private fun fromBrightness(plain: Mat): List<Point>? {
        val bin = Mat()
        Imgproc.threshold(plain, bin, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        val found = bestQuad(bin, plain)
        bin.release()
        return found
    }

    private fun bestQuad(mask: Mat, plain: Mat): List<Point>? {
        val imageArea = plain.cols() * plain.rows().toDouble()
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        hierarchy.release()
        var best: List<Point>? = null
        var bestArea = 0.0
        for (c in contours.sortedByDescending { Imgproc.contourArea(it) }.take(8)) {
            val hullIdx = MatOfInt()
            Imgproc.convexHull(c, hullIdx)
            val pts = c.toArray()
            val hull = MatOfPoint2f(*hullIdx.toArray().map { Point(pts[it].x, pts[it].y) }.toTypedArray())
            hullIdx.release()
            val area = Imgproc.contourArea(hull)
            if (area < imageArea * MIN_AREA || area <= bestArea) { hull.release(); continue }
            val quad = fourCorners(hull)
            hull.release()
            if (quad != null && believable(quad) && standsOut(plain, quad)) {
                best = quad
                bestArea = area
            }
        }
        contours.forEach { it.release() }
        return best
    }

    /** The hull simplified to four corners, loosening the fit until it is (or giving up). */
    private fun fourCorners(hull: MatOfPoint2f): List<Point>? {
        val perimeter = Imgproc.arcLength(hull, true)
        var eps = 0.015
        while (eps <= 0.08) {
            val approx = MatOfPoint2f()
            Imgproc.approxPolyDP(hull, approx, eps * perimeter, true)
            val n = approx.rows()
            if (n == 4) return approx.toArray().toList().also { approx.release() }
            approx.release()
            if (n < 4) return null
            eps += 0.01
        }
        return null
    }

    /** A sheet of paper seen at a slant: convex, and no corner sharper than 45° or blunter than 135°. */
    private fun believable(q: List<Point>): Boolean {
        val m = MatOfPoint(*q.toTypedArray())
        val convex = Imgproc.isContourConvex(m)
        m.release()
        if (!convex) return false
        for (i in 0 until 4) {
            val a = q[(i + 3) % 4]; val b = q[i]; val c = q[(i + 1) % 4]
            val v1x = a.x - b.x; val v1y = a.y - b.y
            val v2x = c.x - b.x; val v2y = c.y - b.y
            val n = hypot(v1x, v1y) * hypot(v2x, v2y)
            if (n == 0.0) return false
            val angle = Math.toDegrees(acos(((v1x * v2x + v1y * v2y) / n).coerceIn(-1.0, 1.0)))
            if (angle < 45 || angle > 135) return false
        }
        return true
    }

    /**
     * Whether the inside of [q] really differs from what is just outside it, along the edges that are not the
     * picture's own: a fold, a shadow or a picture on the page has an outline too, but not paper-against-table
     * contrast all the way round. True if [q] is the whole picture (nothing outside to compare).
     */
    private fun standsOut(plain: Mat, q: List<Point>): Boolean {
        val band = max(3, (max(plain.cols(), plain.rows()) * 0.015).roundToInt())
        val inside = Mat.zeros(plain.size(), CvType.CV_8U)
        Imgproc.fillConvexPoly(inside, MatOfPoint(*q.toTypedArray()), Scalar(255.0))
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(band * 2.0 + 1, band * 2.0 + 1))
        val grown = Mat(); val shrunk = Mat()
        Imgproc.dilate(inside, grown, kernel)
        Imgproc.erode(inside, shrunk, kernel)
        kernel.release()
        val outer = Mat(); val inner = Mat()
        Core.subtract(grown, inside, outer)
        Core.subtract(inside, shrunk, inner)
        grown.release(); shrunk.release(); inside.release()
        val outside = Core.countNonZero(outer)
        val result = if (outside < band * 20) true else {
            val o = Core.mean(plain, outer).`val`[0]
            val i = Core.mean(plain, inner).`val`[0]
            abs(i - o) >= MIN_CONTRAST
        }
        outer.release(); inner.release()
        return result
    }

    /**
     * The page inside [quad] cut out of [src] and squared up: a straight-on view, as wide as the quad's
     * longer top or bottom edge and as tall as its longer side.
     */
    fun warp(src: Mat, quad: Quad): Mat {
        if (quad.isFull()) return src.clone()
        val w = src.cols() - 1.0; val h = src.rows() - 1.0
        val p = quad.corners.map { Point(it.x * w, it.y * h) }
        val outW = max(dist(p[0], p[1]), dist(p[3], p[2])).roundToInt().coerceAtLeast(1)
        val outH = max(dist(p[0], p[3]), dist(p[1], p[2])).roundToInt().coerceAtLeast(1)
        val from = MatOfPoint2f(*p.toTypedArray())
        val to = MatOfPoint2f(
            Point(0.0, 0.0), Point(outW - 1.0, 0.0), Point(outW - 1.0, outH - 1.0), Point(0.0, outH - 1.0),
        )
        val m = Imgproc.getPerspectiveTransform(from, to)
        from.release(); to.release()
        val out = Mat()
        Imgproc.warpPerspective(src, out, m, Size(outW.toDouble(), outH.toDouble()), Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)
        m.release()
        return out
    }

    /**
     * [src] turned [degrees] clockwise (a small angle: the straighten slider), on a canvas grown to keep every
     * part of it, the uncovered corners filled white.
     */
    fun straighten(src: Mat, degrees: Float): Mat {
        if (abs(degrees) < 0.05f) return src.clone()
        val w = src.cols().toDouble(); val h = src.rows().toDouble()
        val rad = Math.toRadians(degrees.toDouble())
        val c = abs(cos(rad)); val s = abs(sin(rad))
        val nw = (w * c + h * s).roundToInt(); val nh = (w * s + h * c).roundToInt()
        // OpenCV turns counter-clockwise for a positive angle.
        val m = Imgproc.getRotationMatrix2D(Point(w / 2, h / 2), -degrees.toDouble(), 1.0)
        m.put(0, 2, m.get(0, 2)[0] + (nw - w) / 2)
        m.put(1, 2, m.get(1, 2)[0] + (nh - h) / 2)
        val out = Mat()
        val white = if (src.channels() == 1) Scalar(255.0) else Scalar(255.0, 255.0, 255.0, 255.0)
        Imgproc.warpAffine(src, out, m, Size(nw.toDouble(), nh.toDouble()), Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, white)
        m.release()
        return out
    }

    /**
     * How many degrees clockwise the lines of text on [rgbOrGray] need turning to lie level (within ±15°): 0
     * when they already do, null when there are too few lines to tell. Lines lie level when the ink, summed
     * along the rows, comes in the sharpest bands; that is tried over the range of angles on a sample of the
     * ink's own points, which is quick, rather than by turning the picture each time.
     */
    fun skew(rgbOrGray: Mat): Float? {
        val gray = Mat()
        if (rgbOrGray.channels() == 1) rgbOrGray.copyTo(gray) else Imgproc.cvtColor(rgbOrGray, gray, Imgproc.COLOR_RGB2GRAY)
        val scale = min(1.0, 1400.0 / max(gray.cols(), gray.rows()))
        if (scale < 1.0) Imgproc.resize(gray, gray, Size(), scale, scale, Imgproc.INTER_AREA)
        val marks = IntArray(1)
        val ink = Orientation.inkOf(gray, marks)
        gray.release()
        val level = Orientation.levelAngle(ink, rows = true, range = 15.0)
        ink.release()
        // Too few marks, or ink that hardly bands at any angle: not lines of text.
        if (marks[0] < 30 || level.score < 1.3) return null
        return ((level.angle * 10).roundToInt() / 10.0).toFloat()
    }

    /**
     * The size of a [w] × [h] picture once trimmed to [quad] and straightened by [skew] degrees: what [warp] and
     * [straighten] will make of it, worked out without doing either.
     */
    fun outputSize(w: Int, h: Int, quad: Quad?, skew: Float): Pair<Int, Int> {
        var ow = w.toDouble(); var oh = h.toDouble()
        if (quad != null && !quad.isFull()) {
            val p = quad.corners.map { Point(it.x * (w - 1.0), it.y * (h - 1.0)) }
            ow = max(dist(p[0], p[1]), dist(p[3], p[2])).coerceAtLeast(1.0)
            oh = max(dist(p[0], p[3]), dist(p[1], p[2])).coerceAtLeast(1.0)
        }
        if (abs(skew) >= 0.05f) {
            val r = Math.toRadians(skew.toDouble())
            val c = abs(cos(r)); val s = abs(sin(r))
            val nw = ow * c + oh * s; val nh = ow * s + oh * c
            ow = nw; oh = nh
        }
        return ow.roundToInt().coerceAtLeast(1) to oh.roundToInt().coerceAtLeast(1)
    }

    /** [src] scaled so its longer side is [longest] pixels (itself, if it already is). */
    fun fit(src: Mat, longest: Int): Mat {
        val m = max(src.cols(), src.rows())
        if (m == longest || longest <= 0) return src
        val s = longest.toDouble() / m
        return resize(src, (src.cols() * s).roundToInt().coerceAtLeast(1), (src.rows() * s).roundToInt().coerceAtLeast(1))
    }

    /** [src] scaled to [w] × [h]: averaged down when shrinking (no shimmer), smoothly up when growing. */
    fun resize(src: Mat, w: Int, h: Int): Mat {
        if (w == src.cols() && h == src.rows()) return src
        val out = Mat()
        val shrink = w.toLong() * h < src.cols().toLong() * src.rows()
        Imgproc.resize(src, out, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, if (shrink) Imgproc.INTER_AREA else Imgproc.INTER_CUBIC)
        return out
    }

    /** [src] turned [degrees] clockwise, a quarter turn at a time (0, 90, 180, 270): exact, nothing resampled. */
    fun turn(src: Mat, degrees: Int): Mat {
        val code = when (((degrees % 360) + 360) % 360) {
            90 -> Core.ROTATE_90_CLOCKWISE
            180 -> Core.ROTATE_180
            270 -> Core.ROTATE_90_COUNTERCLOCKWISE
            else -> return src
        }
        val out = Mat()
        Core.rotate(src, out, code)
        return out
    }

    private fun dist(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)

    private fun odd(n: Int) = if (n % 2 == 0) n + 1 else n
}
