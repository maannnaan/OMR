package com.omrscanner.app.omr

import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Finds the answer sheet in a camera frame by its four solid corner squares.
 *
 * Returns the squares' centres ordered TL, TR, BR, BL **in sheet terms** — the small orientation square
 * next to the printed top-left marker tells us which photo corner is the sheet's top-left, so a sheet
 * that is turned or upside down is still read the right way round.
 */
object OmrDetector {

    data class Detection(
        /** Marker centres TL, TR, BR, BL in full-frame pixel coordinates. */
        val corners: List<Point>,
        /** Rough camera tilt from the perspective distortion, in degrees. */
        val tilt: Double,
        /** 0, 90, 180 or 270 — how far the sheet is turned in the photo. */
        val rotation: Int,
        val frameW: Int,
        val frameH: Int,
    )

    /** A dark blob found on the reduced frame: centre, and size (the square root of its area). */
    private data class Blob(val c: Point, val size: Double)

    /** A solid square measured on the full frame: its centre to a fraction of a pixel, and its size. */
    private data class Square(val c: Point, val side: Double)

    /** Ink is darker than this share of the paper around it. A share, not a fixed step, so a shadow's edge isn't ink. */
    private const val INK = 0.5

    fun detect(gray: Mat): Detection? {
        val maxSide = max(gray.cols(), gray.rows()).toDouble()
        val scale = if (maxSide > 1200) 1200.0 / maxSide else 1.0
        val small = Mat()
        Imgproc.resize(gray, small, Size(gray.cols() * scale, gray.rows() * scale), 0.0, 0.0, Imgproc.INTER_AREA)
        Imgproc.GaussianBlur(small, small, Size(3.0, 3.0), 0.0)
        // ink against the paper around it: copes with shadows and with a desk darker than the paper
        val around = Mat()
        Imgproc.blur(small, around, Size(51.0, 51.0))
        Core.multiply(around, Scalar(INK), around)
        val bin = Mat()
        Core.compare(small, around, bin, Core.CMP_LT)
        around.release()

        // First pass, on the reduced frame: solid, squarish dark blobs. Loose, as squares only ~15 pixels
        // across have round corners here; the second pass decides. RETR_LIST, not RETR_EXTERNAL: on a
        // dark desk the markers sit inside the paper's outline.
        val contours = ArrayList<MatOfPoint>()
        Imgproc.findContours(bin.clone(), contours, Mat(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        val imgArea = small.cols().toDouble() * small.rows()
        val blobs = ArrayList<Blob>()
        for (ct in contours) {
            val area = Imgproc.contourArea(ct)
            if (area < imgArea * 0.00003 || area > imgArea * 0.02) continue
            val c2f = MatOfPoint2f(*ct.toArray())
            val box = Imgproc.minAreaRect(c2f)
            c2f.release()
            val w = box.size.width; val h = box.size.height
            if (w <= 0 || h <= 0 || w / h < 0.6 || w / h > 1.65) continue
            if (area / (w * h) < 0.75) continue                 // fills its turned box like a square or a round blob, not a line or a letter
            val hullIdx = org.opencv.core.MatOfInt()
            Imgproc.convexHull(ct, hullIdx)
            val pts = ct.toArray(); val hull = MatOfPoint(*hullIdx.toArray().map { pts[it] }.toTypedArray())
            val hullArea = Imgproc.contourArea(hull)
            hullIdx.release(); hull.release()
            if (hullArea > area * 1.15) continue                 // no notches
            if (!solid(bin, box.center, sqrt(area))) continue    // ink inside, not an outline round paper
            blobs += Blob(Point(box.center.x, box.center.y), sqrt(area))
        }
        small.release(); bin.release(); contours.forEach { it.release() }

        // Second pass, on the full frame: of the biggest blobs, the ones that really are solid squares, measured exactly
        val squares = ArrayList<Square>()
        for (bl in blobs.sortedByDescending { it.size }.take(12)) {
            val sq = square(gray, Point(bl.c.x / scale, bl.c.y / scale), bl.size / scale) ?: continue
            if (squares.none { hypot(it.c.x - sq.c.x, it.c.y - sq.c.y) < it.side * 0.5 }) squares += sq
        }
        if (squares.size < 4) return null

        // the four markers: the biggest quadrilateral made of similar-sized squares
        var best: List<Square>? = null
        var bestArea = 0.0
        val top = squares.take(10)
        for (a in 0 until top.size) for (b in a + 1 until top.size) for (c in b + 1 until top.size) for (d in c + 1 until top.size) {
            val four = listOf(top[a], top[b], top[c], top[d])
            val sMin = four.minOf { it.side }; val sMax = four.maxOf { it.side }
            if (sMin < sMax * 0.45) continue
            val area = quadArea(orderClockwise(four.map { it.c }))
            if (area > bestArea) { bestArea = area; best = four }
        }
        val markers = best ?: return null
        // too small in the frame to read: the squares (40 units) under 18 pixels across is under half a pixel a unit
        if (markers.minOf { it.side } < 18 || bestArea < gray.cols().toDouble() * gray.rows() * 0.06) return null
        val pts = orderClockwise(markers.map { it.c })
        val sides = pts.map { p -> markers.first { it.c == p }.side }

        // orientation: the small square printed beside the sheet's top-left marker
        val k = (0 until 4).maxBy { orientationInk(gray, pts, sides[it], it) }
        val full = List(4) { pts[(it + k) % 4] }
        return Detection(full, estimateTilt(full, gray.cols(), gray.rows()), k * 90, gray.cols(), gray.rows())
    }

    /** Whether the middle of the blob at [c] (about [size] across) is ink in [bin], as a solid square's is. */
    private fun solid(bin: Mat, c: Point, size: Double): Boolean {
        val h = max(1, (size * 0.25).toInt())
        val x0 = (c.x - h).toInt().coerceIn(0, bin.cols() - 1); val y0 = (c.y - h).toInt().coerceIn(0, bin.rows() - 1)
        val x1 = (c.x + h).toInt().coerceIn(x0 + 1, bin.cols()); val y1 = (c.y + h).toInt().coerceIn(y0 + 1, bin.rows())
        val roi = bin.submat(Rect(x0, y0, x1 - x0, y1 - y0))
        val ink = Core.countNonZero(roi)
        roi.release()
        return ink >= (x1 - x0) * (y1 - y0) * 0.8
    }

    /**
     * The solid square near [c] (about [side] pixels across) in the full-resolution frame, or null if what's
     * there isn't one. It is cut out of a small window with its own threshold, where even a far-off square's
     * corners are sharp, and told from a filled bubble by how much of the circle round it it fills. Its
     * centre of mass is the marker's centre to a fraction of a pixel; every bubble is placed from these four
     * points, so the more exact, the better.
     */
    private fun square(gray: Mat, c: Point, side: Double): Square? {
        val half = side * 1.3
        val x0 = max(0, (c.x - half).toInt()); val y0 = max(0, (c.y - half).toInt())
        val x1 = min(gray.cols(), (c.x + half).toInt() + 1); val y1 = min(gray.rows(), (c.y + half).toInt() + 1)
        if (x1 - x0 < 8 || y1 - y0 < 8) return null
        val roi = gray.submat(Rect(x0, y0, x1 - x0, y1 - y0))
        val bin = Mat()
        Imgproc.threshold(roi, bin, 0.0, 255.0, Imgproc.THRESH_BINARY_INV or Imgproc.THRESH_OTSU)
        val cs = ArrayList<MatOfPoint>()
        Imgproc.findContours(bin, cs, Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_NONE)
        val area = side * side
        val local = Point(c.x - x0, c.y - y0)
        var found: Square? = null
        var nearest = side * 0.5
        for (ct in cs) {
            val m = Imgproc.moments(ct)
            if (m.m00 < area * 0.35 || m.m00 > area * 1.8) continue
            val mc = Point(m.m10 / m.m00, m.m01 / m.m00)
            val d = hypot(mc.x - local.x, mc.y - local.y)
            if (d >= nearest) continue
            val c2f = MatOfPoint2f(*ct.toArray())
            val box = Imgproc.minAreaRect(c2f)
            val centre = Point(); val radius = FloatArray(1)
            Imgproc.minEnclosingCircle(c2f, centre, radius)
            c2f.release()
            val w = box.size.width; val h = box.size.height
            if (w <= 0 || h <= 0 || w / h < 0.5 || w / h > 2.0) continue
            // A square fills about two thirds of the circle round it (2/π), seen at a slant even less; a filled
            // bubble, round or (at a slant) oval, fills three quarters or more. In simulated photos up to 25°
            // off: corner squares 0.50–0.63, filled bubbles 0.76–0.91.
            if (m.m00 / (Math.PI * radius[0] * radius[0]) > 0.72) continue
            if (m.m00 / (w * h) < 0.7) continue                           // and fills its box: not a ragged blot
            found = Square(Point(mc.x + x0, mc.y + y0), sqrt(m.m00)); nearest = d
        }
        roi.release(); bin.release(); cs.forEach { it.release() }
        return found
    }

    /**
     * How dark the paper is where the orientation mark would be if corner [k] of [c] (clockwise) were the
     * sheet's top-left: beside it along the edge to the next corner, against the paper next to that spot.
     * [side] is the corner square's size in pixels, which gives the scale there. Only the real top-left has ink.
     */
    private fun orientationInk(gray: Mat, c: List<Point>, side: Double, k: Int): Double {
        val unit = side / SheetLayout.MARKER
        val p = c[k]; val next = c[(k + 1) % 4]; val prev = c[(k + 3) % 4]
        val ul = hypot(next.x - p.x, next.y - p.y); val vl = hypot(prev.x - p.x, prev.y - p.y)
        if (ul < 1 || vl < 1) return 0.0
        // sheet units from the corner's centre: [a] towards the next corner, [b] towards the previous one
        fun at(a: Double, b: Double) = Point(
            p.x + ((next.x - p.x) / ul * a + (prev.x - p.x) / vl * b) * unit,
            p.y + ((next.y - p.y) / ul * a + (prev.y - p.y) / vl * b) * unit,
        )
        val om = SheetLayout.orientationMark
        val dx = (om.left + om.right) / 2.0 - 50; val dy = (om.top + om.bottom) / 2.0 - 50
        val mark = meanAround(gray, at(dx, dy), 4 * unit)
        val paper = max(meanAround(gray, at(dx, dy + 24), 3 * unit), meanAround(gray, at(dx + 26, dy), 3 * unit))
        return if (paper <= 1) 0.0 else 1 - mark / paper
    }

    /** Mean grey of the box ([p] ± [half] pixels), cut to the frame. */
    private fun meanAround(gray: Mat, p: Point, half: Double): Double {
        val h = max(1.0, half)
        val x0 = (p.x - h).toInt().coerceIn(0, gray.cols() - 1); val y0 = (p.y - h).toInt().coerceIn(0, gray.rows() - 1)
        val x1 = (p.x + h).toInt().coerceIn(x0 + 1, gray.cols()); val y1 = (p.y + h).toInt().coerceIn(y0 + 1, gray.rows())
        val roi = gray.submat(Rect(x0, y0, x1 - x0, y1 - y0))
        val m = Core.mean(roi).`val`[0]
        roi.release()
        return m
    }

    /** Clockwise from the top-left-most point (image coordinates, y down). */
    private fun orderClockwise(p: List<Point>): List<Point> {
        val cx = p.sumOf { it.x } / 4; val cy = p.sumOf { it.y } / 4
        val sorted = p.sortedBy { kotlin.math.atan2(it.y - cy, it.x - cx) }   // -π..π : starts left, goes clockwise on screen
        val start = sorted.indices.minBy { sorted[it].x + sorted[it].y }
        return List(4) { sorted[(start + it) % 4] }
    }

    private fun quadArea(q: List<Point>): Double {
        var s = 0.0
        for (i in 0 until 4) { val a = q[i]; val b = q[(i + 1) % 4]; s += a.x * b.y - b.x * a.y }
        return abs(s) / 2
    }

    /**
     * How far the camera leans from straight over the sheet, in degrees, from where its corners are: the
     * perspective that maps a flat rectangle onto them gives the sheet's tilt towards the lens. That needs
     * the lens's focal length, taken as a phone's usual (about 0.7 of the frame's long side; its standard
     * camera is a 24–28 mm equivalent); a lens a little wider or longer moves the answer a few degrees.
     */
    private fun estimateTilt(q: List<Point>, w: Int, h: Int): Double {
        val src = MatOfPoint2f(Point(0.0, 0.0), Point(1.0, 0.0), Point(1.0, 1.0), Point(0.0, 1.0))
        val dst = MatOfPoint2f(*q.toTypedArray())
        val m = Imgproc.getPerspectiveTransform(src, dst)
        val f = 0.7 * max(w, h); val cx = w / 2.0; val cy = h / 2.0
        // the first two columns of the perspective, with the lens taken out, run along the sheet's edges
        fun edge(j: Int): DoubleArray {
            val a = m.get(0, j)[0]; val b = m.get(1, j)[0]; val c = m.get(2, j)[0]
            return doubleArrayOf((a - cx * c) / f, (b - cy * c) / f, c)
        }
        val e1 = edge(0); val e2 = edge(1)
        src.release(); dst.release(); m.release()
        // the sheet's normal is across both; its angle to the lens's axis is the tilt
        val nx = e1[1] * e2[2] - e1[2] * e2[1]; val ny = e1[2] * e2[0] - e1[0] * e2[2]; val nz = e1[0] * e2[1] - e1[1] * e2[0]
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len == 0.0) return 90.0
        return Math.toDegrees(acos((abs(nz) / len).coerceIn(0.0, 1.0)))
    }

    /** Has the sheet stayed put since the last frame? */
    fun isSteady(a: Detection?, b: Detection?): Boolean {
        if (a == null || b == null) return false
        val tol = max(a.frameW, a.frameH) * 0.012
        return a.corners.indices.all { hypot(a.corners[it].x - b.corners[it].x, a.corners[it].y - b.corners[it].y) < tol }
    }
}
