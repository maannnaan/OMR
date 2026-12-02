package com.omrscanner.app.omr

import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Geometry of the printed answer sheet, in units: the sheet is 1000 wide, and as tall as its content
 * needs, at most 1414 (A4's shape).
 *
 * The SAME object is used to print the sheet (SheetPdf) and to read it (OmrReader), so every bubble
 * the reader samples is exactly where the printer put it.
 *
 * Two designs ([Layout.version]):
 * - 1, the full-page sheet of app 1.2 and before: the box and the bottom corner squares always sit at
 *   the foot of the A4 page. Kept so sheets already printed for an exam still read.
 * - 2, the short sheet: the box ends right below the last row of answers (or of the roll and set-code
 *   grids, if those reach lower), and the bottom corner squares right below it, so a short exam's blank
 *   paper is outside the four squares, not inside what the camera reads. A long exam still fills the page.
 *   It also prints a [SheetCode] between the bottom squares, so the reader can tell the sheet's layout.
 *
 * Everything the reader relies on is at a fixed place relative to the four corner squares: the bubbles
 * all lie inside them, the small orientation square sits beside the top-left one, and each square has
 * at least 20 units of white around it.
 */
class SheetLayout(val layout: Layout) {
    companion object {
        const val W = 1000f
        /** The tallest sheet: A4's shape. Every version-1 sheet is this tall. */
        const val H = 1414f
        const val MARKER = 40f
        const val CURRENT_VERSION = 2
        /** Small square beside the top-left marker — tells the reader which way is up. */
        val orientationMark = RectF(86f, 30f, 102f, 46f)
        /** The lowest the answers may reach, on the tallest sheet. */
        const val CONTENT_BOTTOM = 1300f
        /** From the bottom of the content to the bottom of the sheet: the warning line, the bottom markers and the white below them. */
        const val FOOT = H - CONTENT_BOTTOM

        /**
         * The smallest bubble radius a sheet may have: 8 units, about 3.4 mm across on A4. More questions,
         * more choices or a longer roll squeeze the bubbles; below this they're hard to fill and to read.
         */
        const val MIN_BUBBLE = 8f

        /** Whether this sheet's bubbles come out big enough to fill and scan. */
        fun fits(layout: Layout) = SheetLayout(layout).bubbleR >= MIN_BUBBLE

        /** The most questions, up to [Layout.questions], that fit on the sheet with its other settings. */
        fun maxQuestions(layout: Layout) = (layout.questions downTo 1).firstOrNull { fits(layout.copy(questions = it)) } ?: 0
    }

    data class Panel(val title: String, val x: Float, val cols: Int)

    /** The short design (version 2 or later): see the class comment. */
    val compact get() = layout.version >= 2

    val nameTop = 196f
    val contentTop = if (layout.nameFields) 286f else 214f

    // ── roll and set-code grids ─────────────────────────────
    val cell = 34f
    val idBubbleR = 12f
    val panelTitleH = 30f
    val writeRowH = 34f
    val gridTop get() = contentTop + panelTitleH + writeRowH + 10f

    val panels: List<Panel> = buildList {
        var x = 70f
        if (layout.rollDigits > 0) {
            add(Panel(if (layout.bangla) "রোল" else "Roll no.", x, layout.rollDigits))
            x += layout.rollDigits * cell + 26f
        }
        if (layout.setCode) add(Panel(if (layout.bangla) "সেট কোড" else "Set code", x, 3))
    }
    val rollPanel get() = panels.firstOrNull { layout.rollDigits > 0 }
    val setPanel get() = if (layout.setCode) panels.last() else null

    fun panelRect(p: Panel) = RectF(p.x - 8f, contentTop, p.x + p.cols * cell + 8f, gridTop + 10 * cell + 8f)
    fun idBubble(p: Panel, col: Int, digit: Int) = PointF(p.x + col * cell + cell / 2, gridTop + digit * cell + cell / 2)
    fun writeBox(p: Panel, col: Int) = RectF(p.x + col * cell, contentTop + panelTitleH, p.x + (col + 1) * cell, contentTop + panelTitleH + writeRowH)

    // ── answers ─────────────────────────────────────────────
    val ansLeft = (panels.lastOrNull()?.let { it.x + it.cols * cell + 8f } ?: 40f) + 26f
    val ansRight = 950f
    val ansTop = contentTop + 40f
    val numW = 46f
    val colGap = 18f
    val cols: Int
    val perCol: Int
    val rowH: Float
    val optStep: Float
    val bubbleR: Float

    init {
        val n = layout.questions
        val areaW = ansRight - ansLeft
        val avail = CONTENT_BOTTOM - ansTop - 8f
        // comfortable: 34-unit option spacing, about 10 rows per column
        val comfortCols = max(1, floor(areaW / (numW + layout.options * 34f + colGap)).toInt())
        // tight: narrower option spacing, used only when rows would otherwise get too short to read
        val tightCols = max(1, floor(areaW / (numW + layout.options * 24f + colGap)).toInt())
        val rowsThatFit = max(1, floor(avail / 24f).toInt())
        val needed = ceil(n / rowsThatFit.toDouble()).toInt()
        cols = max(1, max(min(comfortCols, ceil(n / 10.0).toInt()), min(needed, tightCols)))
        perCol = ceil(n / cols.toDouble()).toInt()
        rowH = min(40f, (CONTENT_BOTTOM - ansTop - 8f) / perCol)
        optStep = min(34f, (areaW / cols - numW - colGap) / layout.options)
        bubbleR = min(12f, min(rowH * 0.34f, optStep * 0.38f))
    }

    private val colWidth get() = (ansRight - ansLeft) / cols

    fun answerBubble(q: Int, opt: Int): PointF {
        val c = q / perCol
        val r = q % perCol
        val x = ansLeft + c * colWidth + numW + opt * optStep + optStep / 2
        val y = ansTop + r * rowH + rowH / 2
        return PointF(x, y)
    }

    fun numberPos(q: Int): PointF {
        val c = q / perCol
        val r = q % perCol
        return PointF(ansLeft + c * colWidth + numW - 10f, ansTop + r * rowH + rowH / 2)
    }

    // ── the foot: where the content ends, and the bottom markers ──
    /** The bottom of the roll and set-code panels (the top of the content when there are none). */
    val panelsBottom: Float = if (panels.isEmpty()) contentTop else gridTop + 10 * cell + 8f

    /** Where the content ends: version 1 always at the foot of the page; version 2 right below the last row. */
    val contentBottom: Float = if (!compact) CONTENT_BOTTOM else max(ansTop + perCol * rowH + 8f, panelsBottom)

    /** The sheet's height: the content, then the warning line and the bottom markers. */
    val height: Float = contentBottom + FOOT

    /** Centres of the four solid corner squares: TL, TR, BR, BL. The reader maps these to the photo's corners. */
    val markerCenters: List<PointF> = listOf(PointF(50f, 50f), PointF(950f, 50f), PointF(950f, height - 50f), PointF(50f, height - 50f))

    /** Height over width of the frame the four corner squares make: the shape the camera looks for. */
    val frameAspect: Float get() = (markerCenters[3].y - markerCenters[0].y) / (markerCenters[1].x - markerCenters[0].x)

    /** Baseline of the "don't mark near the corner squares" line. */
    val warnBaseline get() = contentBottom + 30f

    val answersRect get() = RectF(ansLeft - 8f, contentTop, ansRight, contentBottom)

    /** Where the layout code's squares go (version 2): one row between the bottom markers, on their centre line. */
    val codeCells: List<RectF> = if (!compact) emptyList() else {
        val y = height - 50f
        val first = W / 2 - (SheetCode.CELLS - 1) / 2f * SheetCode.PITCH
        List(SheetCode.CELLS) { i ->
            val x = first + i * SheetCode.PITCH
            RectF(x - SheetCode.SIZE / 2, y - SheetCode.SIZE / 2, x + SheetCode.SIZE / 2, y + SheetCode.SIZE / 2)
        }
    }
}

/**
 * The layout code printed on a version-2 sheet: which layout it was printed for (questions, choices,
 * roll digits, set code, name lines). The reader compares it with the exam's own, so a sheet printed for
 * another exam is refused instead of being read at bubble positions that aren't there.
 *
 * [CELLS] squares in a row: a filled guard at each end, 16 data bits and an even-parity bit between.
 */
object SheetCode {
    const val CELLS = 19
    const val SIZE = 14f
    const val PITCH = 22f

    /** What each square shows, left to right: filled = true. */
    fun cells(l: Layout): BooleanArray {
        val data = BooleanArray(16)
        fun put(from: Int, bits: Int, v: Int) { for (i in 0 until bits) data[from + i] = (v shr (bits - 1 - i)) and 1 == 1 }
        put(0, 7, (l.questions - 1).coerceIn(0, 127))
        put(7, 3, (l.options - 2).coerceIn(0, 7))
        put(10, 4, l.rollDigits.coerceIn(0, 15))
        data[14] = l.setCode
        data[15] = l.nameFields
        val parity = data.count { it } % 2 == 1
        return booleanArrayOf(true) + data + booleanArrayOf(parity, true)
    }

    /** What a sheet's code says, or null when it can't be read (a guard missing or the parity wrong). */
    data class Read(val questions: Int, val options: Int, val rollDigits: Int, val setCode: Boolean, val nameFields: Boolean)

    fun read(cells: BooleanArray): Read? {
        if (cells.size != CELLS || !cells.first() || !cells.last()) return null
        val data = cells.copyOfRange(1, 17)
        if ((data.count { it } % 2 == 1) != cells[17]) return null
        fun get(from: Int, bits: Int) = (0 until bits).fold(0) { v, i -> (v shl 1) or (if (data[from + i]) 1 else 0) }
        return Read(get(0, 7) + 1, get(7, 3) + 2, get(10, 4), data[14], data[15])
    }

    /** Whether a sheet read as [r] was printed for [l]: everything that places a bubble is the same. */
    fun matches(r: Read, l: Layout) = r.questions == l.questions && r.options == l.options && r.rollDigits == l.rollDigits &&
        r.setCode == l.setCode && r.nameFields == l.nameFields
}
