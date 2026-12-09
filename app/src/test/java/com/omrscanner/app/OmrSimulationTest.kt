package com.omrscanner.app

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.omrscanner.app.omr.Layout
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.NO_SET
import com.omrscanner.app.omr.OmrDetector
import com.omrscanner.app.omr.OmrReader
import com.omrscanner.app.omr.SheetLayout
import com.omrscanner.app.omr.SheetPdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Prints answer sheets with the app's own drawing, fills them in the way students do, photographs them
 * the way a phone does (tilted, turned, upside down, paper not lying flat, lens, shadows, blur, noise),
 * and reads the photos with the app's own detector and reader.
 *
 * What it holds the reader to: no photo is ever read wrong. Each is read exactly right (every answer,
 * the roll and the set code) or refused, and refused rarely in ordinary conditions. A sheet printed for
 * another exam is always refused.
 *
 * The photos are made on the JVM with desktop OpenCV; Paparazzi is here only for android.graphics, which
 * draws the sheet. OMR_SIM_PHOTOS=n (environment) takes n photos per case instead of a few, and failures
 * are saved to app/build/omr-sim.
 */
class OmrSimulationTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, theme = "android:Theme.Material.Light.NoActionBar")

    private val perCase = System.getenv("OMR_SIM_PHOTOS")?.toIntOrNull() ?: 3
    private val out = File("build/omr-sim").apply { mkdirs() }

    private val only = System.getenv("OMR_SIM_ONLY")
    private val layouts = listOf(
        "30×4" to Layout(30, 4, "ABC", "English", 3, true, true, "Dhaka Ideal School", "Physics · Chapter 3 test"),
        "50×4 bn" to Layout(50, 4, "BANGLA", "Bangla", 2, true, true, "ঢাকা আইডিয়াল স্কুল", "পদার্থবিজ্ঞান · মডেল টেস্ট"),
        "100×4" to Layout(100, 4, "ABC", "English", 3, false, true, "Dhaka Ideal School", "General knowledge"),
        "60×5" to Layout(60, 5, "ABC", "English", 3, true, true, "Dhaka Ideal School", "English · 60 questions"),
        "82×6" to Layout(82, 6, "ABC", "English", 3, true, true, "", "Smallest bubbles"),
        "12×4 bare" to Layout(12, 4, "123", "English", 0, false, false, "", "Quiz"),
    )

    @Test fun shortSheetsReadRightOrNotAtAll() {
        val tally = Tally("short sheet (design 2)")
        layouts.forEachIndexed { li, (name, layout) ->
            if (only != null && name.replace("×", "x") != only) return@forEachIndexed
            repeat(perCase) { i -> tally.add(name, trial(layout, layout, 2, Conditions.normal(Random(1000L * li + i)), Random(7L * li + i), "$name-n$i")) }
            repeat(perCase / 2 + 1) { i -> tally.add("$name hard", trial(layout, layout, 2, Conditions.hard(Random(5000L * li + i)), Random(9L * li + i), "$name-h$i")) }
        }
        tally.report(); levels.report()
        assertEquals("sheets read wrong", 0, tally.wrong)
        assertTrue("too many refused: ${tally.summary()}", tally.readShare("normal") >= 0.9)
    }

    /**
     * However the phone is held over the sheet, it reads the same: every design with the sheet upright, upside
     * down, sideways either way and at angles between, in the picture.
     */
    @Test fun sheetsReadTurnedAnyWay() {
        val tally = Tally("turned in the picture")
        val turns = listOf(0.0, 90.0, 180.0, 270.0, 33.0, 128.0, 211.0, 317.0)
        layouts.forEachIndexed { li, (name, layout) ->
            if (only != null && name.replace("×", "x") != only) return@forEachIndexed
            turns.forEachIndexed { ti, t ->
                val c = Conditions.normal(Random(8000L * li + ti), turned = t)
                tally.add("${t.toInt()}°", trial(layout, layout, 2, c, Random(29L * li + ti), "$name-turn${t.toInt()}"))
            }
        }
        tally.report()
        assertEquals("sheets read wrong", 0, tally.wrong)
        assertTrue("too many refused: ${tally.summary()}", tally.readShare("normal") >= 0.9)
    }

    /**
     * A roll or set-code column with a second bubble filled, about half as dark as its digit (a slip, or a change
     * of mind not rubbed out), never reads as the darker digit alone: a wrong roll would put the marks on another
     * student's name. The digit is left unread ("?") with both digits offered, so the scan screen holds the sheet
     * for the teacher to put right.
     */
    @Test fun aSecondBubbleInARollOrSetColumnIsNeverMissed() {
        val tally = Tally("a second, lighter bubble in a roll and a set-code column")
        layouts.forEachIndexed { li, (name, layout) ->
            if (only != null && name.replace("×", "x") != only) return@forEachIndexed
            if (layout.rollDigits == 0 && !layout.setCode) return@forEachIndexed
            repeat(perCase * 2) { i ->
                tally.add(name, trial(layout, layout, 2, Conditions.normal(Random(9100L * li + i)), Random(37L * li + i), "$name-two$i", second = true))
            }
        }
        tally.report()
        assertEquals("a column with two bubbles read wrong", 0, tally.wrong)
        assertTrue("too many refused: ${tally.summary()}", tally.readShare("normal") >= 0.9)
    }

    @Test fun sheetsPrintedBeforeStillRead() {
        val tally = Tally("full-page sheet (design 1)")
        layouts.take(4).forEachIndexed { li, (name, layout) ->
            repeat(perCase) { i -> tally.add(name, trial(layout, layout, 1, Conditions.normal(Random(2000L * li + i)), Random(11L * li + i), "$name-v1-$i")) }
        }
        tally.report(); levels.report()
        assertEquals("sheets read wrong", 0, tally.wrong)
        assertTrue("too many refused: ${tally.summary()}", tally.readShare("normal") >= 0.9)
    }

    @Test fun aSheetForAnotherExamIsRefused() {
        val tally = Tally("another exam's sheet")
        val pairs = listOf(0 to 1, 1 to 0, 0 to 3, 3 to 0, 2 to 4, 5 to 0, 0 to 5)
        pairs.forEachIndexed { pi, (printed, exam) ->
            val p = layouts[printed].second; val e = layouts[exam].second
            repeat(max(2, perCase / 2)) { i ->
                tally.add("design 2", trial(p, e, 2, Conditions.normal(Random(3000L * pi + i)), Random(13L * pi + i), "other-$pi-$i"))
                tally.add("design 1", trial(p, e, 1, Conditions.normal(Random(4000L * pi + i)), Random(17L * pi + i), "other-v1-$pi-$i"))
            }
        }
        tally.report()
        assertEquals("another exam's sheet was read", 0, tally.wrong + tally.right)
    }

    /**
     * Sheets a question or a choice away from the exam's: most of their rings are where the exam's are, so
     * only the ends of the grid tell them apart. Old full-page sheets carry no code, so that has to do.
     */
    @Test fun aNearlyTheSameSheetIsRefused() {
        val tally = Tally("nearly the same sheet")
        val exam = layouts[0].second
        val near = listOf("31×4" to exam.copy(questions = 31), "29×4" to exam.copy(questions = 29), "30×5" to exam.copy(options = 5), "30×3" to exam.copy(options = 3))
        near.forEachIndexed { ni, (name, printed) ->
            repeat(max(2, perCase / 2)) { i ->
                tally.add("$name design 1", trial(printed, exam, 1, Conditions.normal(Random(6000L * ni + i)), Random(19L * ni + i), "near-v1-$ni-$i"))
                tally.add("$name design 2", trial(printed, exam, 2, Conditions.normal(Random(7000L * ni + i)), Random(23L * ni + i), "near-$ni-$i"))
            }
        }
        tally.report()
        assertEquals("a nearly-the-same sheet was read", 0, tally.wrong + tally.right)
    }

    // ── one photo ────────────────────────────────────────────

    /** TOO_SMALL: not found, and its corner squares were under 20 pixels in the photo, which the app rightly turns down. */
    private enum class Verdict { RIGHT, REFUSED, NOT_FOUND, TOO_SMALL, STEEP, WRONG }

    private class Trial(val verdict: Verdict, val why: String = "", val cornerErr: Double = 0.0)

    /**
     * Prints [printed] in [design], fills it in, photographs it in [c], and reads the photo for an exam laid
     * out as [exam]. Right means every answer, the roll and the set code came out as marked. [second]: a roll
     * and a set-code column each get a second, lighter bubble filled (see [Filled.make]).
     */
    private fun trial(printed: Layout, exam: Layout, design: Int, c: Conditions, rnd: Random, name: String, second: Boolean = false): Trial {
        val tag = name.replace("×", "x").replace(Regex("[^A-Za-z0-9-]"), "_")
        val sheet = Filled.make(printed.copy(version = design), rnd, ::page, second)
        val cam = Camera(c, SheetLayout(printed.copy(version = design)).height.toDouble())
        val frame = cam.photograph(sheet.page, rnd)
        try {
            val det = OmrDetector.detect(frame)
            if (det == null) {
                if (cam.smallestMarker() < 20) return Trial(Verdict.TOO_SMALL, "$c")
                save(tag, frame, null); return Trial(Verdict.NOT_FOUND, "$c")
            }
            val truth = cam.markerCenters()
            val err = det.corners.indices.maxOf { hypot(det.corners[it].x - truth[it].x, det.corners[it].y - truth[it].y) }
            if (det.tilt > 25) { save(tag, frame, det.corners); return Trial(Verdict.STEEP, "tilt read ${det.tilt.toInt()}° ($c)", err) }
            return when (val r = OmrReader.readMarks(frame, det, exam, 0.55)) {
                is OmrReader.Reading.Refused -> Trial(Verdict.REFUSED, r.reason + if (r.detail.isEmpty()) "" else " [${r.detail}]", err)
                is OmrReader.Reading.Sheet -> {
                    if (exam == printed) { levels.add(sheet.marks, r.levels); levels.fit(r.fits, r.shifts) }
                    val wrong = if (exam == printed) sheet.differences(r, exam) else emptyList()
                    if (wrong.isNotEmpty() || exam != printed) {
                        Imgcodecs.imwrite(File(out, "$tag-photo.png").path, frame)
                        Imgcodecs.imwrite(File(out, "$tag-flat.png").path, r.flat)
                    }
                    r.flat.release()
                    when {
                        exam != printed -> Trial(Verdict.WRONG, "read a sheet printed for another exam ($c)", err)
                        wrong.isEmpty() -> Trial(Verdict.RIGHT, cornerErr = err)
                        else -> Trial(Verdict.WRONG, "${wrong.take(4).joinToString("; ")} ($c) [$tag; roll and set columns: ${r.idLevels.joinToString(" | ") { col -> col.joinToString(" ") { "%.2f".format(it) } }}]", err)
                    }
                }
            }
        } finally {
            frame.release(); sheet.page.release()
        }
    }

    /** With OMR_SIM_SAVE set, keeps a photo that wasn't read, the corners found circled (the first one white), for a look. */
    private fun save(tag: String, frame: Mat, corners: List<Point>?) {
        if (System.getenv("OMR_SIM_SAVE") == null) return
        Imgcodecs.imwrite(File(out, "$tag-raw.png").path, frame)
        val m = frame.clone()
        corners?.forEachIndexed { i, p -> Imgproc.circle(m, p, 18, Scalar(if (i == 0) 255.0 else 0.0), 4) }
        Imgcodecs.imwrite(File(out, "$tag-unread.png").path, m)
        m.release()
    }

    private val pages = HashMap<Layout, ByteArray>()

    /** The A4 page with the sheet at its top, as grey bytes at [PX] pixels per unit. */
    private fun page(l: Layout): ByteArray = pages.getOrPut(l) {
        val bmp = SheetPdf.preview(l, (SheetLayout.W * PX).roundToInt())
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val page = ByteArray(PAGE_W * PAGE_H) { 255.toByte() }
        for (y in 0 until min(h, PAGE_H)) for (x in 0 until min(w, PAGE_W)) {
            val p = px[y * w + x]
            val lum = 0.299 * ((p shr 16) and 255) + 0.587 * ((p shr 8) and 255) + 0.114 * (p and 255)
            page[y * PAGE_W + x] = lum.roundToInt().coerceIn(0, 255).toByte()
        }
        page
    }

    // ── keeping count ────────────────────────────────────────

    private val levels = Levels()

    /** How dark the reader measured each answer bubble, by what was really there: what its thresholds must split. */
    private class Levels {
        val empty = ArrayList<Double>(); val firm = ArrayList<Double>(); val erased = ArrayList<Double>()
        /** In rows with a firm mark: the firm mark over the emptiest bubble, and an erased one over it, as share of the firm one. */
        val firmAbove = ArrayList<Double>(); val erasedShare = ArrayList<Double>(); val doubleShare = ArrayList<Double>()
        /** Per sheet read: its least clear row on the rings, its median row, the furthest a row moved. */
        val worstFit = ArrayList<Double>(); val medianFit = ArrayList<Double>(); val clearShare = ArrayList<Double>(); val moved = ArrayList<Double>()

        fun fit(fits: FloatArray, shifts: FloatArray) {
            worstFit += fits.min().toDouble(); medianFit += fits.sorted()[fits.size / 2].toDouble()
            clearShare += fits.count { it >= 0.06f }.toDouble() / fits.size; moved += shifts.max().toDouble()
        }

        fun add(truth: List<Mark>, read: List<DoubleArray>) = truth.forEachIndexed { q, t ->
            val v = read[q]
            val firmOnes = when (t.v) { Mark.BLANK -> emptyList(); Mark.DOUBLE -> t.multi; else -> listOf(t.v) }
            v.indices.forEach { o ->
                when (o) {
                    in firmOnes -> firm += v[o]
                    t.erased -> erased += v[o]
                    else -> empty += v[o]
                }
            }
            val base = v.min()
            if (firmOnes.size == 1) {
                firmAbove += v[firmOnes[0]] - base
                t.erased?.let { e -> erasedShare += (v[e] - base) / (v[firmOnes[0]] - base) }
            }
            if (firmOnes.size == 2) doubleShare += (min(v[firmOnes[0]], v[firmOnes[1]]) - base) / (max(v[firmOnes[0]], v[firmOnes[1]]) - base)
        }

        fun report() {
            fun stats(v: List<Double>): String {
                if (v.isEmpty()) return "none"
                val s = v.sorted()
                fun q(p: Double) = s[((s.size - 1) * p).roundToInt()]
                return String.format("n %d · min %.3f · 1%% %.3f · median %.3f · 99%% %.3f · max %.3f", s.size, s.first(), q(0.01), q(0.5), q(0.99), s.last())
            }
            println("  bubble darkness — empty:  ${stats(empty)}")
            println("                    firm:   ${stats(firm)}")
            println("                    erased: ${stats(erased)}")
            println("  firm over the row's emptiest: ${stats(firmAbove)}")
            println("  erased as share of firm:      ${stats(erasedShare)}")
            println("  lighter of a double as share: ${stats(doubleShare)}")
            println("  per sheet — least clear row on its rings: ${stats(worstFit)}")
            println("              median row:                 ${stats(medianFit)}")
            println("              share of rows clear (≥0.06): ${stats(clearShare)}")
            println("              furthest a row moved:       ${stats(moved)}")
        }
    }

    private class Tally(val title: String) {
        private val rows = LinkedHashMap<String, MutableList<Trial>>()
        fun add(case: String, t: Trial) { rows.getOrPut(case) { ArrayList() } += t }
        private val all get() = rows.values.flatten()
        val wrong get() = all.count { it.verdict == Verdict.WRONG }
        val right get() = all.count { it.verdict == Verdict.RIGHT }
        fun readShare(kind: String): Double {
            val ts = rows.filterKeys { (kind == "normal") == !it.endsWith("hard") }.values.flatten().filter { it.verdict != Verdict.TOO_SMALL }
            return if (ts.isEmpty()) 1.0 else ts.count { it.verdict == Verdict.RIGHT }.toDouble() / ts.size
        }
        fun summary() = Verdict.values().joinToString(" · ") { v -> "${v.name.lowercase()} ${all.count { it.verdict == v }}" }
        fun report() {
            println("\n== $title: ${all.size} photos · ${summary()}")
            rows.forEach { (case, ts) ->
                val errs = ts.filter { it.verdict != Verdict.NOT_FOUND && it.verdict != Verdict.TOO_SMALL }.map { it.cornerErr }
                println(String.format("  %-14s %3d photos · right %3d · refused %2d · not found %2d · too small %2d · steep %2d · WRONG %d · corner error max %.2f px",
                    case, ts.size, ts.count { it.verdict == Verdict.RIGHT }, ts.count { it.verdict == Verdict.REFUSED },
                    ts.count { it.verdict == Verdict.NOT_FOUND }, ts.count { it.verdict == Verdict.TOO_SMALL }, ts.count { it.verdict == Verdict.STEEP },
                    ts.count { it.verdict == Verdict.WRONG }, errs.maxOrNull() ?: 0.0))
                ts.filter { it.verdict == Verdict.REFUSED }.groupingBy { it.why }.eachCount().forEach { (why, n) -> println("      refused ×$n: $why") }
                ts.filter { it.verdict == Verdict.WRONG }.forEach { println("      WRONG: ${it.why}") }
                if (System.getenv("OMR_SIM_SAVE") != null) ts.filter { it.verdict == Verdict.NOT_FOUND || it.verdict == Verdict.STEEP }.forEach { println("      ${it.verdict}: ${it.why}") }
            }
        }
    }

    companion object {
        init { nu.pattern.OpenCV.loadLocally() }

        /** Page pixels per sheet unit: the printed page, a little sharper than any phone sees it. */
        const val PX = 1.6
        val PAGE_W = (SheetLayout.W * PX).roundToInt()
        val PAGE_H = (SheetLayout.H * PX).roundToInt()
        const val FW = 1080
        const val FH = 1920
    }
}

/**
 * A filled-in sheet: the page as grey pixels, and what the student truly marked. [roll] and [set] as they should
 * read: "?" for a column with two bubbles filled, which [rollAlt] and [setAlt] give as the reader should ("1:25").
 */
private class Filled(val page: Mat, val marks: List<Mark>, val roll: String, val set: String, val rollAlt: String = "", val setAlt: String = "") {

    /** What the reader got wrong, if anything. */
    fun differences(r: OmrReader.Reading.Sheet, l: Layout): List<String> {
        val d = ArrayList<String>()
        marks.forEachIndexed { q, t ->
            val m = r.marks[q]
            val same = when (t.v) {
                Mark.DOUBLE -> m.v == Mark.DOUBLE && m.multi.toSet() == t.multi.toSet()
                else -> m.v == t.v
            }
            if (!same) d += "Q${q + 1}: marked ${show(t)}, read ${show(m)}"
        }
        if (r.roll != roll) d += "roll $roll read ${r.roll}"
        if (r.rollAlt != rollAlt) d += "roll's two bubbles $rollAlt read as ${r.rollAlt.ifEmpty { "none" }}"
        val wantSet = if (l.setCode) set else NO_SET
        if (r.set != wantSet) d += "set $wantSet read ${r.set}"
        if (l.setCode && r.setAlt != setAlt) d += "set's two bubbles $setAlt read as ${r.setAlt.ifEmpty { "none" }}"
        return d
    }

    private fun show(m: Mark) = when (m.v) { Mark.BLANK -> "blank"; Mark.DOUBLE -> "double ${m.multi}"; else -> "${m.v}" }

    companion object {
        /**
         * [second]: one roll column and one set-code column also get a second bubble filled, about half as dark
         * as the digit's (a slip, or a change of mind not rubbed out), so each should read "?" with both digits.
         */
        fun make(l: Layout, rnd: Random, page: (Layout) -> ByteArray, second: Boolean = false): Filled {
            val sl = SheetLayout(l)
            val px = page(l).copyOf()
            val pen = Pen(px, rnd)
            val marks = (0 until l.questions).map { q ->
                val b = { o: Int -> sl.answerBubble(q, o) }
                val p = rnd.nextDouble()
                when {
                    p < 0.08 -> Mark(Mark.BLANK)
                    p < 0.82 -> { val o = rnd.nextInt(l.options); pen.fill(b(o), sl.bubbleR); Mark(o) }
                    p < 0.88 -> {
                        val a = rnd.nextInt(l.options); var c = rnd.nextInt(l.options - 1); if (c >= a) c++
                        val dark = pen.firm(); pen.fill(b(a), sl.bubbleR, dark); pen.fill(b(c), sl.bubbleR, (dark + rnd.nextDouble() * 0.16 - 0.08).coerceIn(0.6, 0.95))
                        Mark(Mark.DOUBLE, multi = listOf(min(a, c), max(a, c)))
                    }
                    p < 0.985 -> {
                        val a = rnd.nextInt(l.options); var e = rnd.nextInt(l.options - 1); if (e >= a) e++
                        pen.fill(b(a), sl.bubbleR); pen.erased(b(e), sl.bubbleR)
                        Mark(a, erased = e)
                    }
                    else -> { (0 until l.options).forEach { pen.fill(b(it), sl.bubbleR) }; Mark(Mark.DOUBLE, multi = (0 until l.options).toList()) }
                }
            }
            /** Fills in a code: what it should read as, and its column with two bubbles as the reader gives it ("" if none). */
            fun digits(p: SheetLayout.Panel?, fixed: String? = null): Pair<String, String> {
                if (p == null) return "" to ""
                val s = fixed ?: (1..p.cols).map { rnd.nextInt(10) }.joinToString("")
                val two = if (second) rnd.nextInt(p.cols) else -1
                s.forEachIndexed { col, ch ->
                    // the column with two bubbles: its digit firmly filled, so the second is clearly the lighter
                    if (col == two) pen.fill(sl.idBubble(p, col, ch - '0'), sl.idBubbleR, 0.88 + rnd.nextDouble() * 0.07)
                    else pen.fill(sl.idBubble(p, col, ch - '0'), sl.idBubbleR)
                    pen.writeDigit(sl.writeBox(p, col))
                }
                if (two < 0) return s to ""
                val d = s[two] - '0'
                val other = (d + 1 + rnd.nextInt(9)) % 10
                pen.fill(sl.idBubble(p, two, other), sl.idBubbleR, 0.45 + rnd.nextDouble() * 0.12)
                return s.replaceRange(two, two + 1, "?") to "$two:${min(d, other)}${max(d, other)}"
            }
            val (roll, rollAlt) = digits(sl.rollPanel)
            val (set, setAlt) = digits(sl.setPanel, listOf("101", "102", "103", "104", "001", "002")[rnd.nextInt(6)])
            val mat = Mat(OmrSimulationTest.PAGE_H, OmrSimulationTest.PAGE_W, CvType.CV_8UC1)
            mat.put(0, 0, px)
            if (l.nameFields) {
                pen.scribble(mat, sl.nameTop + 6.0, sl.nameTop + 30.0, 160.0, 160.0 + 250 + rnd.nextInt(400))
                pen.scribble(mat, sl.nameTop + 46.0, sl.nameTop + 70.0, 160.0, 160.0 + 60 + rnd.nextInt(120))
            }
            // the optics soften the print a little before the sensor sees it
            Imgproc.GaussianBlur(mat, mat, Size(0.0, 0.0), 0.8)
            return Filled(mat, marks, roll, if (l.setCode) set else NO_SET, rollAlt, setAlt)
        }
    }
}

/** A ball-point pen on the page: fills are dark, a little ragged, and not quite centred; erasing leaves a grey trace. */
private class Pen(val px: ByteArray, val rnd: Random) {
    private val px1 = OmrSimulationTest.PX
    private val w = OmrSimulationTest.PAGE_W
    private val h = OmrSimulationTest.PAGE_H

    fun firm() = 0.62 + rnd.nextDouble() * 0.33

    fun fill(c: android.graphics.PointF, r: Float, dark: Double = firm()) {
        val reach = r * (0.88 + rnd.nextDouble() * 0.24)
        val cx = c.x + rnd.nextGaussian() * r * 0.06; val cy = c.y + rnd.nextGaussian() * r * 0.06
        // a few overlapping round strokes make the outline ragged
        val blobs = List(4) { Triple(cx + rnd.nextGaussian() * r * 0.07, cy + rnd.nextGaussian() * r * 0.07, reach * (0.9 + rnd.nextDouble() * 0.1)) }
        darken(cx, cy, reach * 1.1, dark) { x, y -> blobs.maxOf { (bx, by, br) -> (br - hypot(x - bx, y - by)) } }
    }

    fun erased(c: android.graphics.PointF, r: Float) {
        val reach = r * (0.8 + rnd.nextDouble() * 0.3)
        darken(c.x.toDouble(), c.y.toDouble(), reach, 0.08 + rnd.nextDouble() * 0.17) { x, y -> reach - hypot(x - c.x, y - c.y) }
    }

    /** Multiplies the paper by (1 − [dark]) where [inside] (units past the edge, in sheet units) is positive, smoothly at the edge. */
    private fun darken(cx: Double, cy: Double, reach: Double, dark: Double, inside: (Double, Double) -> Double) {
        val x0 = ((cx - reach - 2) * px1).toInt().coerceAtLeast(0); val x1 = ((cx + reach + 2) * px1).toInt().coerceAtMost(w - 1)
        val y0 = ((cy - reach - 2) * px1).toInt().coerceAtLeast(0); val y1 = ((cy + reach + 2) * px1).toInt().coerceAtMost(h - 1)
        for (y in y0..y1) for (x in x0..x1) {
            val cover = ((inside((x + 0.5) / px1, (y + 0.5) / px1) * px1) + 0.5).coerceIn(0.0, 1.0)
            if (cover <= 0) continue
            val d = dark * (0.85 + 0.15 * rnd.nextDouble()) * cover
            val i = y * w + x
            px[i] = ((px[i].toInt() and 255) * (1 - d)).roundToInt().toByte()
        }
    }

    /** A handwritten digit in a write-in box: a few pen strokes. */
    fun writeDigit(box: android.graphics.RectF) {
        val pts = List(4) { doubleArrayOf(box.left + 6 + rnd.nextDouble() * (box.width() - 12), box.top + 5 + rnd.nextDouble() * (box.height() - 10)) }
        for (i in 0 until pts.size - 1) line(pts[i], pts[i + 1], 1.4)
    }

    private val strokes = ArrayList<Pair<DoubleArray, DoubleArray>>()

    private fun line(a: DoubleArray, b: DoubleArray, width: Double) {
        val n = (hypot(b[0] - a[0], b[1] - a[1]) * px1 * 2).toInt().coerceAtLeast(1)
        for (k in 0..n) {
            val x = a[0] + (b[0] - a[0]) * k / n; val y = a[1] + (b[1] - a[1]) * k / n
            darken(x, y, width, 0.8) { xx, yy -> width - hypot(xx - x, yy - y) }
        }
    }

    /** Joined-up handwriting across a write-in line, drawn straight onto [m]. */
    fun scribble(m: Mat, top: Double, bottom: Double, from: Double, to: Double) {
        var x = from
        var y = (top + bottom) / 2
        val ink = Scalar(30.0 + rnd.nextInt(40))
        while (x < to) {
            val nx = x + 4 + rnd.nextDouble() * 9
            val ny = (top + 3 + rnd.nextDouble() * (bottom - top - 6))
            Imgproc.line(m, Point(x * px1, y * px1), Point(nx * px1, ny * px1), ink, (1.6 * px1).roundToInt(), Imgproc.LINE_AA)
            x = nx; y = ny
        }
    }
}

/** How one photo is taken. Lengths in sheet units (1 unit = 0.21 mm of A4), angles in degrees. */
private class Conditions(
    val tilt: Double, val tiltDir: Double, val turn: Double, val fill: Double, val shiftX: Double, val shiftY: Double,
    val focal: Double, val lens: Double, val curl: DoubleArray,
    val gain: Double, val gradX: Double, val gradY: Double, val shadow: Double, val shadowDir: Double, val shadowAt: Double, val shadowSoft: Double,
    val blur: Double, val noise: Double, val flare: Double, val desk: Double,
) {
    override fun toString() = String.format(
        "tilt %.0f° turned %.0f° fill %.2f lens %.3f curl %.0f/%.0f/%.0f light %.2f shadow %.2f blur %.1f noise %.1f",
        tilt, turn, fill, lens, curl[0], curl[1], curl[2], gain, shadow, blur, noise,
    )

    companion object {
        private fun Random.between(a: Double, b: Double) = a + nextDouble() * (b - a)

        /** How the sheet lies in the picture: mostly upright, sometimes upside down or sideways, now and then at any angle. */
        private fun Random.turn(any: Double) = nextDouble().let { p ->
            when {
                p < any -> between(0.0, 360.0)
                p < any + (1 - any) * 0.65 -> between(-12.0, 12.0)
                p < any + (1 - any) * 0.85 -> 180 + between(-12.0, 12.0)
                else -> 90.0 + 180 * nextInt(2) + between(-12.0, 12.0)
            }
        }

        /** Lying on a desk, phone held over it by hand; turned [turned] degrees in the picture, when given. */
        fun normal(r: Random, turned: Double? = null) = Conditions(
            tilt = r.between(0.0, 20.0), tiltDir = r.between(0.0, 360.0), turn = r.turn(0.1).let { turned ?: it },
            fill = r.between(0.5, 0.92), shiftX = r.between(-1.0, 1.0), shiftY = r.between(-1.0, 1.0),
            focal = r.between(1300.0, 1700.0), lens = r.between(-0.008, 0.008), curl = DoubleArray(3) { r.between(-9.0, 9.0) },
            gain = r.between(0.6, 0.95), gradX = r.between(-0.25, 0.25), gradY = r.between(-0.25, 0.25),
            shadow = if (r.nextDouble() < 0.25) r.between(0.6, 0.85) else 1.0, shadowDir = r.between(0.0, 360.0), shadowAt = r.between(-300.0, 300.0), shadowSoft = r.between(12.0, 60.0),
            blur = r.between(0.3, 1.0), noise = r.between(1.5, 4.0), flare = r.between(0.03, 0.1), desk = r.between(40.0, 200.0),
        )

        /** Steeper, curled paper (about 4 mm), harder light and a softer picture. */
        fun hard(r: Random) = Conditions(
            tilt = r.between(10.0, 25.0), tiltDir = r.between(0.0, 360.0), turn = r.turn(0.25),
            fill = r.between(0.55, 0.92), shiftX = r.between(-1.0, 1.0), shiftY = r.between(-1.0, 1.0),
            focal = r.between(1200.0, 1800.0), lens = r.between(-0.012, 0.012), curl = DoubleArray(3) { r.between(-18.0, 18.0) },
            gain = r.between(0.45, 0.95), gradX = r.between(-0.4, 0.4), gradY = r.between(-0.4, 0.4),
            shadow = if (r.nextDouble() < 0.5) r.between(0.45, 0.8) else 1.0, shadowDir = r.between(0.0, 360.0), shadowAt = r.between(-300.0, 300.0), shadowSoft = r.between(3.0, 40.0),
            blur = r.between(0.5, 1.6), noise = r.between(2.0, 6.0), flare = r.between(0.03, 0.12), desk = r.between(40.0, 220.0),
        )
    }
}

private data class V(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: V) = V(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V) = V(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = V(x * s, y * s, z * s)
    infix fun dot(o: V) = x * o.x + y * o.y + z * o.z
}

/** [v] turned by [deg] degrees about the unit axis [u]. */
private fun rotate(v: V, u: V, deg: Double): V {
    val a = deg * PI / 180; val c = cos(a); val s = sin(a)
    val cross = V(u.y * v.z - u.z * v.y, u.z * v.x - u.x * v.z, u.x * v.y - u.y * v.x)
    return v * c + cross * s + u * ((u dot v) * (1 - c))
}

/**
 * A phone camera over the page: a pinhole at the origin looking along +z, a lens that bends straight lines
 * a little, and the page tilted, turned and not quite flat. Page points are in units from the page's centre.
 */
private class Camera(val c: Conditions, val sheetH: Double) {
    private val fw = OmrSimulationTest.FW; private val fh = OmrSimulationTest.FH
    private val cx = fw / 2.0; private val cy = fh / 2.0
    private val f = c.focal
    private val e1: V; private val e2: V; private val n: V
    private var o = V(0.0, 0.0, 1500.0)

    init {
        val axis = V(cos(c.tiltDir * PI / 180), sin(c.tiltDir * PI / 180), 0.0)
        fun r(v: V) = rotate(rotate(v, V(0.0, 0.0, 1.0), c.turn), axis, c.tilt)
        e1 = r(V(1.0, 0.0, 0.0)); e2 = r(V(0.0, 1.0, 0.0)); n = r(V(0.0, 0.0, 1.0))
        // the corner squares' frame fills [fill] of the picture, then moves off-centre within what's left
        val mid = sheetH / 2 - SheetLayout.H / 2
        fun place(d: Double, sx: Double, sy: Double) { o = V(sx * d / f, sy * d / f, d) - e2 * mid }
        var d = 1500.0
        repeat(5) {
            place(d, 0.0, 0.0)
            val b = bounds()
            d *= max((b[2] - b[0]) / fw, (b[3] - b[1]) / fh) / c.fill
        }
        place(d, 0.0, 0.0)
        val b = bounds()
        place(d, c.shiftX * min(b[0], fw - b[2]) * 0.8, c.shiftY * min(b[1], fh - b[3]) * 0.8)
    }

    /** Height of the paper above its plane at page point ([x], [y]): bends along and across, and a twist. */
    private fun z(x: Double, y: Double): Double {
        val a = 2 * x / SheetLayout.W; val b = 2 * y / SheetLayout.H
        return c.curl[0] * a * a + c.curl[1] * b * b + c.curl[2] * a * b
    }

    fun project(x: Double, y: Double): Point {
        val p = o + e1 * x + e2 * y - n * z(x, y)
        val xu = p.x / p.z; val yu = p.y / p.z
        var xd = xu; var yd = yu
        repeat(8) { val s = 1 + c.lens * (xd * xd + yd * yd); xd = xu / s; yd = yu / s }
        return Point(f * xd + cx, f * yd + cy)
    }

    /** The shortest side, in pixels, of any of the four corner squares in the photo. */
    fun smallestMarker(): Double = listOf(50.0 to 50.0, 950.0 to 50.0, 950.0 to sheetH - 50, 50.0 to sheetH - 50).minOf { (x, y) ->
        val c = listOf(-20.0 to -20.0, 20.0 to -20.0, 20.0 to 20.0, -20.0 to 20.0).map { (dx, dy) -> project(x + dx - SheetLayout.W / 2, y + dy - SheetLayout.H / 2) }
        (0 until 4).minOf { hypot(c[it].x - c[(it + 1) % 4].x, c[it].y - c[(it + 1) % 4].y) }
    }

    /** Where the corner squares' centres are in the photo: TL, TR, BR, BL of the sheet. */
    fun markerCenters(): List<Point> = listOf(50.0 to 50.0, 950.0 to 50.0, 950.0 to sheetH - 50, 50.0 to sheetH - 50)
        .map { (x, y) -> project(x - SheetLayout.W / 2, y - SheetLayout.H / 2) }

    /** The box round the corner squares and the white around them, in the photo: left, top, right, bottom. */
    private fun bounds(): DoubleArray {
        val pts = listOf(10.0 to 10.0, 990.0 to 10.0, 990.0 to sheetH - 10, 10.0 to sheetH - 10)
            .map { (x, y) -> project(x - SheetLayout.W / 2, y - SheetLayout.H / 2) }
        return doubleArrayOf(pts.minOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.x }, pts.maxOf { it.y })
    }

    fun photograph(page: Mat, rnd: Random): Mat {
        val mx = FloatArray(fw * fh); val my = FloatArray(fw * fh)
        val on = o dot n
        for (v in 0 until fh) for (u in 0 until fw) {
            val xd = (u - cx) / f; val yd = (v - cy) / f
            val s = 1 + c.lens * (xd * xd + yd * yd)
            val dx = xd * s; val dy = yd * s
            val dn = dx * n.x + dy * n.y + n.z
            var h = 0.0; var x = 0.0; var y = 0.0
            repeat(3) {
                val t = (on - h) / dn
                val rx = t * dx - o.x; val ry = t * dy - o.y; val rz = t - o.z
                x = rx * e1.x + ry * e1.y + rz * e1.z
                y = rx * e2.x + ry * e2.y + rz * e2.z
                h = z(x, y)
            }
            mx[v * fw + u] = ((x + SheetLayout.W / 2) * OmrSimulationTest.PX).toFloat()
            my[v * fw + u] = ((y + SheetLayout.H / 2) * OmrSimulationTest.PX).toFloat()
        }
        val mapX = Mat(fh, fw, CvType.CV_32FC1).apply { put(0, 0, mx) }
        val mapY = Mat(fh, fw, CvType.CV_32FC1).apply { put(0, 0, my) }
        val seen = Mat()
        Imgproc.remap(page, seen, mapX, mapY, Imgproc.INTER_LINEAR, org.opencv.core.Core.BORDER_CONSTANT, Scalar(c.desk))
        mapX.release(); mapY.release()

        // light: overall level, a slope across the picture, maybe the edge of a shadow; black ink never quite black
        val px = ByteArray(fw * fh)
        seen.get(0, 0, px)
        val sd = c.shadowDir * PI / 180
        for (v in 0 until fh) for (u in 0 until fw) {
            var light = c.gain * (1 + c.gradX * (u - cx) / fw + c.gradY * (v - cy) / fh)
            if (c.shadow < 1) {
                val d = (u - cx) * cos(sd) + (v - cy) * sin(sd) - c.shadowAt
                light *= 1 - (1 - c.shadow) / (1 + exp(-d / c.shadowSoft))
            }
            val p = (px[v * fw + u].toInt() and 255) / 255.0
            px[v * fw + u] = (255 * (c.flare + (1 - c.flare) * p * light)).roundToInt().coerceIn(0, 255).toByte()
        }
        seen.put(0, 0, px)
        Imgproc.GaussianBlur(seen, seen, Size(0.0, 0.0), c.blur)
        seen.get(0, 0, px)
        for (i in px.indices) px[i] = ((px[i].toInt() and 255) + rnd.nextGaussian() * c.noise).roundToInt().coerceIn(0, 255).toByte()
        seen.put(0, 0, px)
        return seen
    }
}

