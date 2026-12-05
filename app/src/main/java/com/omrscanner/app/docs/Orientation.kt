package com.omrscanner.app.docs

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Which way a page reads: [turn] is the clockwise turn (0, 90, 180 or 270) that makes its text upright, and
 * [sure] says whether there was enough clear text to act on. A form, a photograph or a nearly blank page
 * comes back not sure, and is left the way it was scanned.
 */
data class PageOrientation(val turn: Int, val sure: Boolean, val lines: Int = 0, val agreement: Double = 0.0)

/**
 * Finds which way up a scanned page is, from the shape of its lines of text — no text recognition, so it
 * works the same for Bangla and English, and on the phone with nothing to download.
 *
 * Sideways or not: lines of text are bands of ink with clear gaps between them. Summed along the rows, an
 * upright page's ink comes and goes line by line, with empty rows between; summed along the columns it
 * hardly ever drops to nothing. A sideways page is the other way round.
 *
 * Upright or upside down, line by line, from where the ink sits inside the line, by script:
 * - Bangla letters hang from one continuous top stroke, the মাত্রা: the line's densest row is nearly solid
 *   across each word, and on an upright page it is at the top of the line, the letters below it.
 * - English has no such stroke (its densest rows are far from solid), but more of its letters rise above
 *   the middle of the line (b d f h k l t, every capital, the dots of i and j) than drop below it (g j p q y):
 *   on an upright page there is more ink above the line's main body than below it.
 * Each line votes, weighted by how much ink it holds, and the page is only turned when the lines agree.
 */
object Orientation {

    private const val WORK = 1400.0

    /** Agreement the votes need, and lines they need, for the answer to be acted on. */
    private const val AGREE = 0.72
    private const val MIN_LINES = 4

    /** A page needs at least this many separate marks (letters, words) to be taken for text at all. */
    private const val MIN_MARKS = 60

    /**
     * Telling the scripts apart, by a page's typical line. English sits on two edges inked alike — the tops of
     * its small letters and its baseline — so its [balance] is near 1, and its densest row breaks at every
     * letter, so its [runLength] is well under the line's height. Bangla's মাত্রা is far denser than the bottoms
     * of the letters hanging from it (balance 0.5–0.7) and runs unbroken across each word (twice the line's
     * height and more). Between the two lies a margin where a page counts as neither; see [upOrDown].
     */
    private const val MATRA_BALANCE = 0.78
    private const val LATIN_BALANCE = 0.88
    private const val MATRA_RUN = 1.3

    fun detect(rgbOrGray: Mat): PageOrientation {
        val gray = Mat()
        if (rgbOrGray.channels() == 1) rgbOrGray.copyTo(gray) else Imgproc.cvtColor(rgbOrGray, gray, Imgproc.COLOR_RGB2GRAY)
        val scale = min(1.0, WORK / max(gray.cols(), gray.rows()))
        if (scale < 1.0) Imgproc.resize(gray, gray, Size(), scale, scale, Imgproc.INTER_AREA)
        val marks = IntArray(1)
        val ink = inkOf(gray, marks)
        gray.release()
        if (marks[0] < MIN_MARKS) { ink.release(); return PageOrientation(0, sure = false) }

        // Levelled first: on a page only a degree or two crooked, each line drifts across more rows than it is
        // tall, and row by row the lines smear into one another. Whether the lines run across or down the page
        // is told the same way: they band far more sharply along the one than the other.
        val across = levelAngle(ink, rows = true)
        val down = levelAngle(ink, rows = false)
        val upright: Boolean = when {
            across.score > down.score * 1.12 -> true
            down.score > across.score * 1.12 -> false
            else -> { ink.release(); return PageOrientation(0, sure = false) }
        }
        val angle = if (upright) across.angle else down.angle
        var lined = if (abs(angle) >= 0.15) turnBy(ink, angle).also { ink.release() } else ink
        if (!upright) lined = Mat().also { Core.rotate(lined, it, Core.ROTATE_90_CLOCKWISE); lined.release() }
        // A second opinion: levelled lines of text leave empty rows between them, and hardly an empty column.
        if (gapShare(profile(lined, horizontal = true)) < gapShare(profile(lined, horizontal = false)) + 0.08) {
            lined.release()
            return PageOrientation(0, sure = false)
        }
        val vote = upOrDown(lined)
        lined.release()

        val base = if (upright) 0 else 90
        val sure = vote.lines >= MIN_LINES && vote.agreement >= AGREE
        val turn = (base + if (vote.up) 0 else 180) % 360
        return PageOrientation(if (sure) turn else 0, sure, vote.lines, vote.agreement)
    }

    /**
     * The page's ink as 255 on 0, with what is not text taken out: ruled lines, boxes and pictures (anything
     * long or large), and specks. [marks], if given, gets the number of marks kept.
     */
    internal fun inkOf(gray: Mat, marks: IntArray? = null): Mat {
        val flat = Clean.flatten(gray)
        val ink = Mat()
        Imgproc.threshold(flat, ink, 0.0, 255.0, Imgproc.THRESH_BINARY_INV or Imgproc.THRESH_OTSU)
        flat.release()
        val labels = Mat(); val stats = Mat(); val centroids = Mat()
        val n = Imgproc.connectedComponentsWithStats(ink, labels, stats, centroids, 8, CvType.CV_32S)
        centroids.release()
        val st = IntArray(n * stats.cols())
        stats.get(0, 0, st)
        val cols = stats.cols()
        stats.release()
        val w = ink.cols(); val h = ink.rows()
        val drop = BooleanArray(n)
        var kept = 0
        for (i in 1 until n) {
            val cw = st[i * cols + Imgproc.CC_STAT_WIDTH]
            val ch = st[i * cols + Imgproc.CC_STAT_HEIGHT]
            val area = st[i * cols + Imgproc.CC_STAT_AREA]
            // Too long or tall for a word, too small for a mark, or a solid patch: not text.
            if (cw > w * 0.25 || ch > h * 0.06 || area < 6 || area > cw * ch * 0.85 && area > 400) drop[i] = true else kept++
        }
        marks?.set(0, kept)
        if (kept < n - 1) {
            val row = IntArray(w); val px = ByteArray(w)
            for (y in 0 until h) {
                labels.get(y, 0, row)
                var touched = false
                for (x in 0 until w) if (drop[row[x]]) { if (!touched) { ink.get(y, 0, px); touched = true }; px[x] = 0 }
                if (touched) ink.put(y, 0, px)
            }
        }
        labels.release()
        return ink
    }

    /**
     * [angle]: degrees clockwise that lay a page's lines level; [score]: how sharply its ink then bands — the sum
     * of squares of the ink per row over what it would be spread evenly: 1 for no banding at all, 2 or more for
     * lines of text.
     */
    internal class Level(val angle: Double, val score: Double)

    /**
     * The angle (within ±[range] degrees) that lays the lines of text in [ink] (255 on 0) level, running across
     * if [rows], else running down the page. Tried on a sample of the ink's own points, which is quick, rather
     * than by turning the picture for every angle.
     */
    internal fun levelAngle(ink: Mat, rows: Boolean, range: Double = 8.0): Level {
        val pts = Mat()
        Core.findNonZero(ink, pts)
        val n = pts.rows()
        if (n < 200) { pts.release(); return Level(0.0, 1.0) }
        val all = IntArray(n * 2)
        pts.get(0, 0, all)
        pts.release()
        val w = ink.cols(); val h = ink.rows()
        val step = max(1, n / 60000)
        val m = (n + step - 1) / step
        val xs = DoubleArray(m) { all[it * step * 2] - w / 2.0 }
        val ys = DoubleArray(m) { all[it * step * 2 + 1] - h / 2.0 }
        val bins = kotlin.math.hypot(w.toDouble(), h.toDouble()).toInt() + 2
        val hist = IntArray(bins)
        fun score(deg: Double): Double {
            val r = Math.toRadians(deg)
            val c = kotlin.math.cos(r); val s = kotlin.math.sin(r)
            hist.fill(0)
            // Where each point lands once the page is turned deg clockwise: its row, or its column.
            for (j in 0 until m) {
                val v = if (rows) xs[j] * s + ys[j] * c else xs[j] * c - ys[j] * s
                hist[(v + bins / 2.0).toInt().coerceIn(0, bins - 1)]++
            }
            var sum = 0.0; var first = -1; var last = 0
            for (i in 0 until bins) if (hist[i] > 0) { sum += hist[i].toDouble() * hist[i]; if (first < 0) first = i; last = i }
            return sum * (last - first + 1) / (m.toDouble() * m)
        }
        var best = 0.0
        var bestScore = score(0.0)
        var a = -range
        while (a <= range + 1e-9) { val sc = score(a); if (sc > bestScore) { bestScore = sc; best = a }; a += 0.5 }
        val coarse = best
        a = coarse - 0.4
        while (a <= coarse + 0.4 + 1e-9) { val sc = score(a); if (sc > bestScore) { bestScore = sc; best = a }; a += 0.1 }
        return Level(best, bestScore)
    }

    /** [ink] (255 on 0) turned [deg] clockwise about its middle, on a canvas grown to keep all of it. */
    private fun turnBy(ink: Mat, deg: Double): Mat {
        val w = ink.cols().toDouble(); val h = ink.rows().toDouble()
        val r = Math.toRadians(deg)
        val c = abs(kotlin.math.cos(r)); val s = abs(kotlin.math.sin(r))
        val nw = (w * c + h * s).toInt() + 1; val nh = (w * s + h * c).toInt() + 1
        val rot = Imgproc.getRotationMatrix2D(org.opencv.core.Point(w / 2, h / 2), -deg, 1.0)
        rot.put(0, 2, rot.get(0, 2)[0] + (nw - w) / 2)
        rot.put(1, 2, rot.get(1, 2)[0] + (nh - h) / 2)
        val out = Mat()
        Imgproc.warpAffine(ink, out, rot, Size(nw.toDouble(), nh.toDouble()), Imgproc.INTER_NEAREST, Core.BORDER_CONSTANT, org.opencv.core.Scalar(0.0))
        rot.release()
        return out
    }

    /** The ink summed along each row (or each column). */
    private fun profile(ink: Mat, horizontal: Boolean): DoubleArray {
        val sums = Mat()
        Core.reduce(ink, sums, if (horizontal) 1 else 0, Core.REDUCE_SUM, CvType.CV_32S)
        val n = if (horizontal) ink.rows() else ink.cols()
        val raw = IntArray(n)
        sums.get(0, 0, raw)
        sums.release()
        return DoubleArray(n) { i -> raw[i] / 255.0 }
    }

    /**
     * The share of the stretch between the first and last inked row (column) that is empty, or nearly: high
     * for the direction lines of text run across.
     */
    private fun gapShare(p: DoubleArray): Double {
        val first = p.indexOfFirst { it > 0.0 }
        val last = p.indexOfLast { it > 0.0 }
        if (first < 0 || last - first < 20) return 0.0
        val inked = p.slice(first..last)
        val typical = inked.filter { it > 0.0 }.sorted().let { it[it.size / 2] }
        val empty = inked.count { it < typical * 0.06 }
        return empty.toDouble() / inked.size
    }

    private data class Vote(val up: Boolean, val lines: Int, val agreement: Double)

    /**
     * One line of text: its ink row by row, how much it holds, how evenly its main body is inked at its top and
     * bottom edges ([balance]), and how long the stretches of ink along its densest row are, over its height
     * ([runLength]).
     */
    private class Line(val rows: DoubleArray, val weight: Double, val balance: Double, val run: Double)

    /**
     * How long the stretches of ink along [row] of [ink] (between columns [from] and [to]) are, as the stretch an
     * inked pixel is in, on average: a মাত্রা runs unbroken across a whole word, the top of English letters
     * breaks at every letter.
     */
    private fun runLength(ink: Mat, row: Int, from: Int, to: Int): Double {
        val px = ByteArray(to - from + 1)
        ink.get(row, from, px)
        var sumSq = 0.0; var sum = 0.0; var run = 0
        for (b in px) {
            if (b.toInt() != 0) run++ else if (run > 0) { sumSq += run.toDouble() * run; sum += run; run = 0 }
        }
        if (run > 0) { sumSq += run.toDouble() * run; sum += run }
        return if (sum > 0) sumSq / sum else 0.0
    }

    /** The lines of a page whose text runs across, and how they vote. */
    private fun upOrDown(ink: Mat): Vote {
        val p = profile(ink, horizontal = true)
        val peak = p.maxOrNull() ?: return Vote(true, 0, 0.0)
        if (peak <= 0.0) return Vote(true, 0, 0.0)
        val lines = ArrayList<Line>()
        val colSums = Mat()
        var y = 0
        while (y < p.size) {
            if (p[y] <= peak * 0.04) { y++; continue }
            val top = y
            while (y < p.size && p[y] > peak * 0.04) y++
            val bottom = y - 1
            val h = bottom - top + 1
            if (h < 5 || h > p.size * 0.15) continue
            // How long the line is: from its first inked column to its last.
            Core.reduce(ink.submat(top, bottom + 1, 0, ink.cols()), colSums, 0, Core.REDUCE_MAX, -1)
            val c = ByteArray(ink.cols())
            colSums.get(0, 0, c)
            val first = c.indexOfFirst { it.toInt() != 0 }
            val last = c.indexOfLast { it.toInt() != 0 }
            if (first < 0 || last - first < h * 3) continue
            val rows = p.copyOfRange(top, bottom + 1)
            lines += Line(rows, rows.sum(), balance(rows), runLength(ink, top + rows.indices.maxBy { rows[it] }, first, last) / h)
        }
        colSums.release()
        if (lines.isEmpty()) return Vote(true, 0, 0.0)
        // One script for the page, by its typical line: a page of Bangla may hold English words, and the other way.
        val balance = lines.map { it.balance }.sorted()[lines.size / 2]
        val run = lines.map { it.run }.sorted()[lines.size / 2]
        val byMatra = tally(lines) { matraVote(it.rows) }
        val byRise = tally(lines) { riseVote(it.rows) }
        return when {
            balance < MATRA_BALANCE && run >= MATRA_RUN -> byMatra
            balance >= LATIN_BALANCE && run < MATRA_RUN -> byRise
            // Neither clearly (tiny, blurred print): each script's cue reads the other script wrongly, so the
            // page is only turned if both cues, each sure, say the same.
            byMatra.up == byRise.up -> Vote(byMatra.up, min(byMatra.lines, byRise.lines), min(byMatra.agreement, byRise.agreement))
            else -> Vote(true, 0, 0.0)
        }
    }

    private fun tally(lines: List<Line>, vote: (Line) -> Int): Vote {
        var upW = 0.0; var downW = 0.0; var voted = 0
        for (line in lines) {
            when (vote(line)) {
                1 -> { upW += line.weight; voted++ }
                -1 -> { downW += line.weight; voted++ }
            }
        }
        val total = upW + downW
        if (total <= 0.0) return Vote(true, voted, 0.0)
        return Vote(upW >= downW, voted, max(upW, downW) / total)
    }

    /**
     * How alike the densest rows at the top and at the bottom of a line's main body (the rows inked at least
     * 40% as much as its densest) are: the lesser over the greater.
     */
    private fun balance(band: DoubleArray): Double {
        val max = band.max()
        val core = band.indices.filter { band[it] >= max * 0.4 }
        if (core.size < 3) return 1.0
        val third = maxOf(1, (core.last() - core.first() + 1) / 3)
        val top = (core.first() until core.first() + third).maxOf { band[it] }
        val bottom = (core.last() - third + 1..core.last()).maxOf { band[it] }
        return minOf(top, bottom) / maxOf(top, bottom)
    }

    /**
     * A line hanging from a মাত্রা: +1 if its densest row is in its top part, with the bulk of the letters
     * below it (upright); −1 the other way round; 0 if neither.
     */
    private fun matraVote(band: DoubleArray): Int {
        val h = band.size
        val at = band.indices.maxBy { band[it] }
        val above = band.copyOfRange(0, at).sum()
        val below = band.copyOfRange(at + 1, h).sum()
        val rel = at / (h - 1).toDouble()
        return when {
            rel < 0.45 && below > above * 1.5 -> 1
            rel > 0.55 && above > below * 1.5 -> -1
            else -> 0
        }
    }

    /**
     * A line of letters on a baseline: +1 if more ink rises above its main body than drops below it (upright),
     * −1 the other way round, 0 if it cannot say.
     */
    private fun riseVote(band: DoubleArray): Int {
        val h = band.size
        val max = band.max()
        val core = band.indices.filter { band[it] >= max * 0.4 }
        if (core.isEmpty()) return 0
        val above = band.copyOfRange(0, core.first()).sum()
        val below = band.copyOfRange(core.last() + 1, h).sum()
        return when {
            above > below * 1.25 && above > 0.0 -> 1
            below > above * 1.25 && below > 0.0 -> -1
            else -> 0
        }
    }
}
