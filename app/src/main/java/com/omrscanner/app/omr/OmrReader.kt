package com.omrscanner.app.omr

import android.graphics.Bitmap
import android.graphics.PointF
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Reads a detected sheet: straightens it with a perspective transform, checks that it is the sheet it
 * should be, lines each row of bubbles up with its printed rings, then measures how dark each bubble is
 * and decides the marks.
 *
 * It would rather refuse a sheet than read it wrong: a sheet printed for another layout, one it can't
 * tell which way up, or one whose bubbles aren't where they should be (crumpled, or not the paper it
 * seems) is refused with the reason, and the teacher scans it again.
 */
object OmrReader {

    data class Result(
        val marks: List<Mark>,
        /** Read roll; "?" where a column was blank or had more than one bubble filled. */
        val roll: String,
        /** Each roll column with more than one bubble filled, as "column:digits", comma-separated ("1:25,2:38"); else "". */
        val rollAlt: String,
        val set: String,
        val setAlt: String,
        val tilt: Int,
        val rotation: Int,
        /** The straightened sheet, for the teacher to look at in review. */
        val image: Bitmap,
    )

    sealed interface Outcome {
        data class Read(val result: Result) : Outcome
        /** Not read: why, in a sentence for the teacher; [printedFor], the layout its code says when it was printed for another. */
        data class Refused(val reason: String, val printedFor: SheetCode.Read? = null) : Outcome
    }

    /** What [readMarks] found: the marks and the straightened sheet, or why it won't read the sheet. */
    sealed interface Reading {
        class Sheet(
            val marks: List<Mark>, val roll: String, val rollAlt: String, val set: String, val setAlt: String,
            /** The sheet's design: 1, the full-page sheet of app 1.2 and before, or 2, the short one. */
            val design: Int,
            /** The straightened sheet, [SheetLayout.W] wide; the caller releases it. */
            val flat: Mat,
            /** How dark each answer bubble measured, 0 (paper) to 1 (black), per question. */
            val levels: List<DoubleArray>,
            /** How clearly each row and roll / set-code column sat on its printed rings, and how far it was moved to, in units. */
            val fits: FloatArray, val shifts: FloatArray,
            /** How dark each roll and set-code bubble measured, per column (roll first), digits 0–9. */
            val idLevels: List<DoubleArray>,
        ) : Reading
        /** [detail]: the measurements behind it, for tests; not for the teacher. [printedFor]: as in [Outcome.Refused]. */
        data class Refused(val reason: String, val detail: String = "", val printedFor: SheetCode.Read? = null) : Reading
    }

    // Measured against the paper around it (see readMarks), an empty bubble comes out about 0–0.08 dark (its
    // outline and letter), an erased mark 0.09–0.27 and a pen fill 0.38–0.86, in the simulated photos of every
    // sheet, light and angle in OmrSimulationTest. The thresholds sit in those gaps.

    /** A bubble counts as filled when it is this much darker than the emptiest bubble in its row. */
    private const val FILLED = 0.28
    /** A second mark below this is just noise (pencil smudge, label glyph). */
    private const val PRESENT = 0.10
    /** Even the emptiest bubble of the row is this dark: none is empty or erased, every one is filled. */
    private const val ALL_FILLED = 0.32

    /** How far a row of bubbles may sit from where the corner squares put it (paper not lying flat, lens), in units. */
    private const val REACH = 8

    // why a sheet wasn't read: short, they show on the camera screen
    const val UNCLEAR_CODE = "Can't read the code between the bottom squares. Keep it flat, lit and unmarked."
    const val UPSIDE = "Can't tell which way up the sheet is. Keep the small top-left square clear."
    const val CORNERS = "The corner squares aren't clear. Keep all four in view, out of shadow."
    const val CREASED = "The bubbles don't line up. Flatten the sheet and scan again."
    const val OTHER_LAYOUT = "This sheet has more questions or choices than this exam: it was printed for another exam."

    fun read(gray: Mat, det: OmrDetector.Detection, layout: Layout, eraseRatio: Double): Outcome =
        when (val r = readMarks(gray, det, layout, eraseRatio)) {
            is Reading.Refused -> Outcome.Refused(r.reason, r.printedFor)
            is Reading.Sheet -> {
                val rgba = Mat()
                Imgproc.cvtColor(r.flat, rgba, Imgproc.COLOR_GRAY2RGBA)
                val bmp = Bitmap.createBitmap(rgba.cols(), rgba.rows(), Bitmap.Config.ARGB_8888)
                Utils.matToBitmap(rgba, bmp)
                rgba.release(); r.flat.release()
                Outcome.Read(Result(r.marks, r.roll, r.rollAlt, r.set, r.setAlt, det.tilt.toInt(), det.rotation, bmp))
            }
        }

    /** Everything [read] does except making the picture, so it runs off the phone too (tests). */
    fun readMarks(gray: Mat, det: OmrDetector.Detection, layout: Layout, eraseRatio: Double): Reading {
        // Which design? Straighten it as the short sheet and look between the bottom corner squares: only the
        // short sheet prints its code there. The code row lies on the line through the bottom squares, so it
        // lands in the same place whatever the sheet's real height.
        val short = SheetLayout(layout.copy(version = 2))
        var flat = warp(gray, det, short)
        var bright = Plane.of(flat)
        val design = when (val code = readCode(bright, short)) {
            is Code.Blank -> 1
            is Code.Unclear -> { flat.release(); return Reading.Refused(UNCLEAR_CODE, code.detail) }
            is Code.Read -> {
                if (!SheetCode.matches(code.read, layout)) { flat.release(); return Reading.Refused(otherLayout(code.read, layout), printedFor = code.read) }
                2
            }
        }
        val sl = if (design == 2) short else SheetLayout(layout.copy(version = 1))
        if (design == 1) { flat.release(); flat = warp(gray, det, sl); bright = Plane.of(flat) }

        checkFrame(bright, sl)?.let { flat.release(); return Reading.Refused(it) }

        // for lining up: even out shadows and uneven light by dividing by a heavily blurred copy
        val bg = Mat()
        Imgproc.GaussianBlur(flat, bg, Size(0.0, 0.0), 22.0)
        val dark = Plane.darkness(flat, bg)
        bg.release()

        // every row of answer bubbles, and every roll / set-code column, lined up with its printed rings
        val rows = (0 until layout.questions).map { q ->
            Group((0 until layout.options).map { sl.answerBubble(q, it) }, sl.bubbleR, q / sl.perCol, sl.optStep, sl.rowH)
        }
        val idCols = sl.panels.flatMapIndexed { pi, p ->
            (0 until p.cols).map { col -> Group((0..9).map { sl.idBubble(p, col, it) }, sl.idBubbleR, -1 - pi, sl.cell, sl.cell) }
        }
        val groups = rows + idCols
        align(dark, groups)
        if (!registered(groups)) {
            flat.release()
            return Reading.Refused(CREASED, String.format("clear %.2f, median fit %.3f, furthest moved %.1f",
                groups.count { it.fit >= MIN_FIT }.toFloat() / groups.size, median(groups.map { it.fit }), groups.maxOf { hypot(it.dx, it.dy) }))
        }
        // An old full-page sheet carries no code; one printed for a layout with more questions or choices can have
        // rings everywhere this exam expects them. It also has rings where this exam has none.
        extraRings(dark, sl, rows)?.let { flat.release(); return Reading.Refused(OTHER_LAYOUT, it) }

        // How dark each bubble is: its middle against the paper right around it — the gaps to its left, right,
        // above and below, which nobody marks. Taken there, a shadow or a dim corner darkens both alike, and a
        // row with every bubble filled still shows as filled.
        fun darkness(g: Group, p: PointF): Double {
            val gaps = floatArrayOf(
                bright.box(p.x - g.stepX / 2, p.y, 1.5f, 1.5f), bright.box(p.x + g.stepX / 2, p.y, 1.5f, 1.5f),
                bright.box(p.x, p.y - g.stepY / 2, 1.5f, 1.5f), bright.box(p.x, p.y + g.stepY / 2, 1.5f, 1.5f),
            ).sorted()
            val paper = (gaps[1] + gaps[2]) / 2
            return if (paper <= 0.02f) 0.0 else (1.0 - bright.disk(p.x, p.y, g.r * 0.6f) / paper).coerceIn(0.0, 1.0)
        }
        val levels = rows.map { g -> g.at.map { darkness(g, it) }.toDoubleArray() }
        val marks = levels.map { decide(it.toList(), eraseRatio) }

        // a roll or set code: "?" for a digit left blank or with more than one bubble filled, and each column with
        // more than one as "column:digits", comma-separated ("1:25,2:38"), so the teacher is offered what it could be
        fun readDigits(cols: List<Group>): Pair<String, String> {
            val sb = StringBuilder(); val alts = ArrayList<String>()
            cols.forEachIndexed { col, g ->
                val mk = decideDigit(g.at.map { darkness(g, it) }, eraseRatio)
                when {
                    mk.v >= 0 -> sb.append(mk.v)
                    mk.v == Mark.DOUBLE -> { sb.append('?'); alts += "$col:${mk.multi.joinToString("")}" }
                    else -> sb.append('?')
                }
            }
            return sb.toString() to alts.joinToString(",")
        }
        val rollCols = sl.rollPanel?.let { idCols.take(it.cols) } ?: emptyList()
        val setCols = sl.setPanel?.let { idCols.takeLast(it.cols) } ?: emptyList()
        val (roll, rollAlt) = readDigits(rollCols)
        val (set, setAlt) = readDigits(setCols)
        return Reading.Sheet(marks, roll, rollAlt, if (layout.setCode) set else NO_SET, setAlt, design, flat, levels,
            groups.map { it.fit }.toFloatArray(), groups.map { hypot(it.dx, it.dy) }.toFloatArray(),
            idCols.map { g -> g.at.map { darkness(g, it) }.toDoubleArray() })
    }

    /** Straightens the sheet: the four corner squares go where [sl] prints them, 1 pixel per unit. */
    private fun warp(gray: Mat, det: OmrDetector.Detection, sl: SheetLayout): Mat {
        val src = MatOfPoint2f(*det.corners.toTypedArray())
        val dst = MatOfPoint2f(*sl.markerCenters.map { Point(it.x.toDouble(), it.y.toDouble()) }.toTypedArray())
        val m = Imgproc.getPerspectiveTransform(src, dst)
        val flat = Mat()
        Imgproc.warpPerspective(gray, flat, m, Size(SheetLayout.W.toDouble(), ceil(sl.height.toDouble())), Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)
        src.release(); dst.release(); m.release()
        return flat
    }

    // ── the checks ───────────────────────────────────────────

    /**
     * How much darker the box of half-size [h] around ([x], [y]) is than the paper at [paper] (the brightest
     * of those spots, as something may lie on one side): 0 = no darker than paper, 1 = black.
     */
    private fun Plane.ink(x: Float, y: Float, h: Float, vararg paper: PointF): Float {
        val white = paper.maxOf { box(it.x, it.y, 3f, 3f) }
        return if (white <= 0.02f) 0f else (1f - box(x, y, h, h) / white).coerceIn(0f, 1f)
    }

    /** Null if the corner squares and the orientation mark are where and what they should be, else why not. */
    private fun checkFrame(p: Plane, sl: SheetLayout): String? {
        val h = sl.height
        // each corner square is solid: dark all over its middle, against the paper beside it
        val (tl, tr, br, bl) = sl.markerCenters
        val squares = listOf(
            p.ink(tl.x, tl.y, 10f, PointF(tl.x, tl.y + 32f), PointF(tl.x, tl.y - 32f)),
            p.ink(tr.x, tr.y, 10f, PointF(tr.x, tr.y + 32f), PointF(tr.x - 32f, tr.y)),
            p.ink(br.x, br.y, 10f, PointF(br.x, br.y - 32f), PointF(br.x - 32f, br.y)),
            p.ink(bl.x, bl.y, 10f, PointF(bl.x, bl.y - 32f), PointF(bl.x + 32f, bl.y)),
        )
        if (squares.any { it < 0.4f }) return CORNERS
        val black = squares.min()
        // the small square beside the top-left corner, and none beside the others: the sheet is the right way up
        val om = SheetLayout.orientationMark
        val ox = (om.left + om.right) / 2; val oy = (om.top + om.bottom) / 2
        val mark = p.ink(ox, oy, 4f, PointF(ox, oy + 22f), PointF(ox + 26f, oy))
        val others = listOf(
            p.ink(SheetLayout.W - ox, oy, 4f, PointF(SheetLayout.W - ox, oy + 22f), PointF(SheetLayout.W - ox - 26f, oy)),
            p.ink(ox, h - oy, 4f, PointF(ox, h - oy - 22f), PointF(ox + 26f, h - oy)),
            p.ink(SheetLayout.W - ox, h - oy, 4f, PointF(SheetLayout.W - ox, h - oy - 22f), PointF(SheetLayout.W - ox - 26f, h - oy)),
        )
        if (mark < black * 0.5f || others.any { it > black * 0.25f }) return UPSIDE
        return null
    }

    private sealed interface Code {
        data object Blank : Code
        data class Unclear(val detail: String) : Code
        data class Read(val read: SheetCode.Read) : Code
    }

    /**
     * The layout code between the bottom corner squares: there and readable, not there at all (design 1), or
     * unclear. Paper that isn't flat can bow between the squares, so the row of cells is looked for within a
     * few units of the line through them: where every cell is clearly ink or clearly paper.
     */
    private fun readCode(p: Plane, sl: SheetLayout): Code {
        val (_, _, br, bl) = sl.markerCenters
        val black = min(
            p.ink(bl.x, bl.y, 8f, PointF(bl.x, bl.y - 32f), PointF(bl.x + 32f, bl.y)),
            p.ink(br.x, br.y, 8f, PointF(br.x, br.y - 32f), PointF(br.x - 32f, br.y)),
        )
        if (black < 0.4f) return Code.Unclear("bottom squares only ${"%.2f".format(black)} dark")
        // each cell's ink as a share of the squares': about 1 where printed, about 0 where not
        fun cells(dx: Int, dy: Int) = sl.codeCells.map { c ->
            val cx = (c.left + c.right) / 2 + dx; val cy = (c.top + c.bottom) / 2 + dy
            p.ink(cx, cy, 3f, PointF(cx, cy - 17f), PointF(cx, cy + 17f)) / black
        }
        fun clearness(v: List<Float>) = v.sumOf { abs(it - 0.35f).toDouble() }
        var bx = 0; var by = 0; var best = clearness(cells(0, 0))
        for (dy in -8..8 step 2) for (dx in -6..6 step 2) {
            val s = clearness(cells(dx, dy)); if (s > best) { best = s; bx = dx; by = dy }
        }
        val ox = bx; val oy = by
        for (dy in oy - 1..oy + 1) for (dx in ox - 1..ox + 1) {
            val s = clearness(cells(dx, dy)); if (s > best) { best = s; bx = dx; by = dy }
        }
        val cells = cells(bx, by).mapIndexed { i, v ->
            when {
                v > 0.5f -> true
                v < 0.2f -> false
                else -> return Code.Unclear("cell $i at ${"%.2f".format(v)} of the squares")
            }
        }
        if (cells.none { it }) return Code.Blank
        return SheetCode.read(cells.toBooleanArray())?.let { Code.Read(it) } ?: Code.Unclear("code ${cells.joinToString("") { if (it) "1" else "0" }} doesn't check")
    }

    /** Why a sheet whose code says [r] can't be read for an exam laid out as [l]. */
    private fun otherLayout(r: SheetCode.Read, l: Layout): String {
        fun qs(n: Int, o: Int) = "$n questions of $o choices"
        fun roll(d: Int) = if (d == 0) "no roll" else "a $d-digit roll"
        val diff = when {
            r.questions != l.questions || r.options != l.options -> "${qs(r.questions, r.options)}, not ${qs(l.questions, l.options)}"
            r.rollDigits != l.rollDigits -> "${roll(r.rollDigits)}, not ${roll(l.rollDigits)}"
            r.setCode != l.setCode -> if (r.setCode) "a set code, which this exam doesn't have" else "no set code, which this exam needs"
            else -> if (r.nameFields) "name lines, which this exam's sheet doesn't have" else "no name lines, which this exam's sheet has"
        }
        return "Printed for another exam: $diff."
    }

    // ── lining the bubbles up ────────────────────────────────

    /**
     * Bubbles that move together: one row of answers, or one roll / set-code column. [at] starts where the
     * corner squares put them, and [align] moves it onto the printed rings. Rows in the same [block] (column
     * of questions; each ID panel is its own) lie side by side, so they should move alike. [stepX] and
     * [stepY] are the spacing of the bubbles across and down, so halfway is blank paper.
     */
    private class Group(val home: List<PointF>, val r: Float, val block: Int, val stepX: Float, val stepY: Float) {
        var dx = 0f
        var dy = 0f
        /** How clearly the rings showed where they are: high when lined up. */
        var fit = 0f
        val at get() = home.map { PointF(it.x + dx, it.y + dy) }
    }

    /** How ring-like the spot at ([x], [y]) is: the outline at radius [r] darker than the paper just outside it. */
    private fun Plane.ring(x: Float, y: Float, r: Float): Float {
        var on = 0f; var off = 0f
        for (i in 0 until RING_N) {
            val c = RING_COS[i]; val s = RING_SIN[i]
            on += at(x + c * r, y + s * r)
            off += at(x + c * (r + 3f), y + s * (r + 3f))
        }
        return (on - off) / RING_N
    }

    private const val RING_N = 16
    private val RING_COS = FloatArray(RING_N) { cos(2 * PI * it / RING_N).toFloat() }
    private val RING_SIN = FloatArray(RING_N) { sin(2 * PI * it / RING_N).toFloat() }

    private fun Plane.fit(g: Group, dx: Float, dy: Float) = g.home.sumOf { ring(it.x + dx, it.y + dy, g.r).toDouble() }.toFloat() / g.home.size

    /** Where within [reach] units of ([cx], [cy]) the group's rings show best: every other unit, then the units round the best. */
    private fun Plane.bestShift(g: Group, cx: Int, cy: Int, reach: Int): PointF {
        var best = -1f; var bx = cx; var by = cy
        for (dy in cy - reach..cy + reach step 2) for (dx in cx - reach..cx + reach step 2) {
            val f = fit(g, dx.toFloat(), dy.toFloat())
            if (f > best) { best = f; bx = dx; by = dy }
        }
        val ox = bx; val oy = by
        for (dy in oy - 1..oy + 1) for (dx in ox - 1..ox + 1) {
            if (dx == ox && dy == oy) continue
            val f = fit(g, dx.toFloat(), dy.toFloat())
            if (f > best) { best = f; bx = dx; by = dy }
        }
        return PointF(bx.toFloat(), by.toFloat())
    }

    /**
     * Moves each group onto its printed rings. First each on its own, within [REACH] units of where the corner
     * squares put it. Paper that isn't flat bends, curls or twists smoothly, so then one smooth shift over the
     * whole sheet ([Field]) is fitted to those, leaving out the ones it doesn't explain (a group out of reach,
     * a smudged row); it says where each group should be, even one that was out of reach on its own, and each
     * looks again close to that. Last, each row of answers takes the middle of its own and its neighbours'
     * shifts, so one smudged row (only a few rings to go by) can't wander off. A roll or set-code column has
     * ten rings, enough to place itself, and its few neighbours may sit differently where the paper twists, so
     * it keeps its own.
     */
    private fun align(p: Plane, groups: List<Group>) {
        val first = groups.map { p.bestShift(it, 0, 0, REACH) }
        val centres = groups.map { g -> PointF(g.home.map { it.x }.average().toFloat(), g.home.map { it.y }.average().toFloat()) }
        val field = Field.fit(centres, first, groups.indices.map { p.fit(groups[it], first[it].x, first[it].y) })
        val second = groups.indices.map { i ->
            val c = field?.at(centres[i]) ?: first[i]
            p.bestShift(groups[i], c.x.roundToInt().coerceIn(-MAX_SHIFT, MAX_SHIFT), c.y.roundToInt().coerceIn(-MAX_SHIFT, MAX_SHIFT), 4)
        }
        for (idx in groups.indices.groupBy { groups[it].block }.values) idx.forEachIndexed { i, gi ->
            val g = groups[gi]
            val near = if (g.home.size >= 10) listOf(second[gi]) else idx.subList(max(0, i - 2), min(idx.size, i + 3)).map { second[it] }
            g.dx = median(near.map { it.x })
            g.dy = median(near.map { it.y })
            g.fit = p.fit(g, g.dx, g.dy)
        }
    }

    /** The furthest the smooth shift may move a group, in units: well short of the next row or choice over. */
    private const val MAX_SHIFT = 16

    /**
     * A smooth shift over the sheet, for x and for y: a + b·x + c·y + d·x² + e·x·y + f·y² — what paper bending,
     * curling or twisting does to a flat picture of it, near enough. Fewer terms when there are few groups to fit.
     */
    private class Field(private val ax: DoubleArray, private val ay: DoubleArray) {
        fun at(c: PointF): PointF {
            val t = terms(c.x, c.y, ax.size)
            return PointF(t.indices.sumOf { ax[it] * t[it] }.toFloat(), t.indices.sumOf { ay[it] * t[it] }.toFloat())
        }

        companion object {
            private fun terms(x: Float, y: Float, n: Int): DoubleArray {
                val u = x / 1000.0; val v = y / 1000.0
                return doubleArrayOf(1.0, u, v, u * u, u * v, v * v).copyOf(n)
            }

            /**
             * Fitted to [shifts] found at [centres], each counted by how clearly its rings showed ([weights]), then
             * again without the ones more than 3 units off it. Null when there's too little to go by.
             */
            fun fit(centres: List<PointF>, shifts: List<PointF>, weights: List<Float>): Field? {
                val n = when { centres.size >= 12 -> 6; centres.size >= 5 -> 3; else -> return null }
                var w = weights.map { max(0f, it).toDouble() }
                var field: Field? = null
                repeat(3) {
                    val ax = solve(centres, shifts.map { it.x.toDouble() }, w, n) ?: return field
                    val ay = solve(centres, shifts.map { it.y.toDouble() }, w, n) ?: return field
                    val f = Field(ax, ay)
                    field = f
                    w = centres.indices.map { i ->
                        val e = f.at(centres[i])
                        if (abs(e.x - shifts[i].x) > 3 || abs(e.y - shifts[i].y) > 3) 0.0 else max(0f, weights[i]).toDouble()
                    }
                }
                return field
            }

            /** Weighted least squares for [n] terms (normal equations, Gaussian elimination); null if they don't pin it down. */
            private fun solve(c: List<PointF>, b: List<Double>, w: List<Double>, n: Int): DoubleArray? {
                if (w.count { it > 0 } < n * 2) return null
                val a = Array(n) { DoubleArray(n + 1) }
                for (i in c.indices) {
                    if (w[i] <= 0) continue
                    val t = terms(c[i].x, c[i].y, n)
                    for (r in 0 until n) {
                        for (k in 0 until n) a[r][k] += w[i] * t[r] * t[k]
                        a[r][n] += w[i] * t[r] * b[i]
                    }
                }
                for (col in 0 until n) {
                    val piv = (col until n).maxBy { abs(a[it][col]) }
                    if (abs(a[piv][col]) < 1e-12) return null
                    val tmp = a[col]; a[col] = a[piv]; a[piv] = tmp
                    for (r in 0 until n) if (r != col) {
                        val k = a[r][col] / a[col][col]
                        for (j in col..n) a[r][j] -= k * a[col][j]
                    }
                }
                return DoubleArray(n) { a[it][n] / a[it][it] }
            }
        }
    }

    /**
     * Why the sheet seems printed for a layout with other questions or choices than [sl]'s, or null. A layout a
     * question or two longer or shorter can share most of its rings with this one, and then its questions sit
     * a row off. Its grid ends elsewhere, though: rings one row past the last of a column of questions, or one
     * choice past the last in many rows, where this layout prints nothing; or none in the last row of a column,
     * or at the last choice of many rows, where this layout has some.
     */
    private fun extraRings(p: Plane, sl: SheetLayout, rows: List<Group>): String? {
        val typical = median(rows.map { it.fit })
        val clear = max(MIN_FIT, typical * 0.5f)
        val faint = typical * 0.25f
        fun rowFit(g: Group, dy: Float) = g.home.sumOf { p.ring(it.x + g.dx, it.y + dy + g.dy, g.r).toDouble() }.toFloat() / g.home.size
        val pastChoice = rows.count { g -> val last = g.home.last(); p.ring(last.x + sl.optStep + g.dx, last.y + g.dy, g.r) >= clear }
        val noLastChoice = rows.count { g -> val last = g.home.last(); p.ring(last.x + g.dx, last.y + g.dy, g.r) < faint }
        val n = sl.layout.questions
        val lastRows = (0 until (n + sl.perCol - 1) / sl.perCol).map { c -> rows[min(n, (c + 1) * sl.perCol) - 1] }
        val pastRow = lastRows.count { rowFit(it, sl.rowH) >= clear }
        val noLastRow = lastRows.count { rowFit(it, 0f) < faint }
        return when {
            pastChoice >= rows.size * 0.3 -> "rings one choice past the last in $pastChoice of ${rows.size} rows"
            noLastChoice >= rows.size * 0.3 -> "no ring at the last choice in $noLastChoice of ${rows.size} rows"
            pastRow > 0 -> "rings a row past the last in $pastRow of ${lastRows.size} columns"
            noLastRow > 0 -> "no rings in the last row of $noLastRow of ${lastRows.size} columns"
            else -> null
        }
    }

    private const val MIN_FIT = 0.06f

    private fun median(v: List<Float>): Float {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /**
     * Whether the bubbles, lined up, sit on their rings: most rows show their rings clearly. In the simulated
     * photos, sheets lined up right had at least 82% of rows clear; sheets for another exam, at most 67%.
     */
    private fun registered(groups: List<Group>): Boolean {
        val clear = groups.count { it.fit >= MIN_FIT }
        return clear >= groups.size * 0.8 && median(groups.map { it.fit }) >= 0.05f
    }

    // ── deciding ─────────────────────────────────────────────

    /**
     * Darkness is taken relative to the emptiest bubble of the row (which still has a printed outline and label).
     * One clear mark → that option. Two marks → if the lighter is under [eraseRatio] of the darker it was erased,
     * otherwise it is a genuine double fill. A row with every bubble filled is a double of them all.
     */
    fun decide(raw: List<Double>, eraseRatio: Double): Mark {
        val base = raw.minOrNull() ?: 0.0
        if (raw.size > 1 && base >= ALL_FILLED) return Mark(Mark.DOUBLE, multi = raw.indices.toList())
        val d = raw.map { it - base }
        val order = d.indices.sortedByDescending { d[it] }
        val a = order[0]
        if (d[a] < FILLED) return Mark(Mark.BLANK)
        val b = order.getOrNull(1) ?: return Mark(a)
        if (d[b] < PRESENT) return Mark(a)
        return if (d[b] < d[a] * eraseRatio) Mark(a, erased = b) else Mark(Mark.DOUBLE, multi = listOf(min(a, b), max(a, b)))
    }

    /**
     * A roll or set-code column: as [decide], but a second bubble filled as firmly as a mark ([FILLED] over the
     * emptiest) is never taken for a rubbed-out one, however much darker the first is. A roll read wrong puts the
     * marks on another student's name, so a column with more than one bubble filled is left unread for the
     * teacher, with every bubble filled in [Mark.multi]. A mark as faint as an eraser leaves is still ignored.
     */
    fun decideDigit(raw: List<Double>, eraseRatio: Double): Mark {
        val m = decide(raw, eraseRatio)
        if (m.v == Mark.BLANK || m.multi.size == raw.size) return m
        val base = raw.min()
        val filled = (raw.indices.filter { raw[it] - base >= FILLED } + m.multi).distinct().sorted()
        return if (filled.size >= 2) Mark(Mark.DOUBLE, multi = filled) else m
    }
}

/** A grey picture as numbers, for reading many small spots quickly. */
internal class Plane(val w: Int, val h: Int, val v: FloatArray) {
    /** The value at ([x], [y]), between pixels by blending the four around it. */
    fun at(x: Float, y: Float): Float {
        val xf = x.coerceIn(0f, w - 1.001f); val yf = y.coerceIn(0f, h - 1.001f)
        val x0 = xf.toInt(); val y0 = yf.toInt()
        val fx = xf - x0; val fy = yf - y0
        val i = y0 * w + x0
        val a = v[i] + (v[i + 1] - v[i]) * fx
        val b = v[i + w] + (v[i + w + 1] - v[i + w]) * fx
        return a + (b - a) * fy
    }

    /** The mean over the box ([x] ± [hx], [y] ± [hy]), sampled every unit. */
    fun box(x: Float, y: Float, hx: Float, hy: Float): Float {
        var s = 0f; var n = 0
        var yy = -hy
        while (yy <= hy + 1e-3f) {
            var xx = -hx
            while (xx <= hx + 1e-3f) { s += at(x + xx, y + yy); n++; xx += 1f }
            yy += 1f
        }
        return s / n
    }

    /** The mean over the disk of radius [r] around ([x], [y]), sampled every unit. */
    fun disk(x: Float, y: Float, r: Float): Float {
        var s = 0f; var n = 0
        val k = r.toInt()
        for (yy in -k..k) for (xx in -k..k) {
            if (xx * xx + yy * yy > r * r) continue
            s += at(x + xx, y + yy); n++
        }
        return if (n == 0) at(x, y) else s / n
    }

    companion object {
        /** Brightness, 0 (black) to 1 (white), of an 8-bit grey picture. */
        fun of(gray: Mat): Plane {
            val bytes = ByteArray(gray.cols() * gray.rows())
            gray.get(0, 0, bytes)
            return Plane(gray.cols(), gray.rows(), FloatArray(bytes.size) { (bytes[it].toInt() and 0xFF) / 255f })
        }

        /** Darkness, 0 (paper) to 1 (black), of [gray] measured against its paper's brightness [bg] at each spot. */
        fun darkness(gray: Mat, bg: Mat): Plane {
            val n = gray.cols() * gray.rows()
            val g = ByteArray(n); val b = ByteArray(n)
            gray.get(0, 0, g); bg.get(0, 0, b)
            return Plane(gray.cols(), gray.rows(), FloatArray(n) {
                val paper = (b[it].toInt() and 0xFF).coerceAtLeast(1)
                (1f - (g[it].toInt() and 0xFF).toFloat() / paper).coerceIn(0f, 1f)
            })
        }
    }
}
