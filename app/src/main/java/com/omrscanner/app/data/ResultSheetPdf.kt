package com.omrscanner.app.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import android.text.TextUtils
import java.io.File
import kotlin.math.roundToInt

/**
 * Draws the result sheet: an A4 page (595 × 842 points) for each of [ResultSheet.pages], to a PDF to share or
 * print, or one page as a picture for the screen. The first page has the heading, the exam, and four figures
 * (examinees, full marks, highest, average); every page has the table's heading row, so each page reads alone.
 */
object ResultSheetPdf {
    const val W = 595f
    const val H = 842f
    private const val SIDE = 36f
    private const val HEAD = 24f
    private const val ROW = 20f
    private const val PAD = 9f
    /** Where the table starts: under the heading and the figures on the first page, under a running head after it. */
    private const val TOP_FIRST = 200f
    private const val TOP_NEXT = 66f
    /** The page's foot: a line, the exam and the page number, when there's more than one page. */
    private const val FOOT = 806f

    fun write(sheet: ResultSheet, file: File) {
        val doc = PdfDocument()
        try {
            sheet.pages.indices.forEach { i ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(W.toInt(), H.toInt(), i + 1).create())
                draw(page.canvas, sheet, i)
                doc.finishPage(page)
            }
            file.parentFile?.mkdirs()
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    /** Page [page] as a picture [widthPx] wide. */
    fun preview(sheet: ResultSheet, widthPx: Int, page: Int = 0): Bitmap {
        val s = widthPx / W
        val bmp = Bitmap.createBitmap(widthPx, (H * s).roundToInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        c.scale(s, s)
        draw(c, sheet, page)
        return bmp
    }

    fun draw(c: Canvas, sheet: ResultSheet, page: Int) {
        val pages = sheet.pages
        val top = if (page == 0) head(c, sheet) else runningHead(c, sheet)
        val end = table(c, columns(sheet), pages.getOrElse(page) { emptyList() }, top)
        if (page == pages.lastIndex && sheet.lines.isNotEmpty()) c.drawText("Equal marks share a position.", SIDE + 2f, end + 14f, noteText)
        if (pages.size > 1) foot(c, sheet, page, pages.size)
    }

    // ── colours and type ────────────────────────────────────
    private val BRAND = 0xFF0B6B4F.toInt()
    private val INK = 0xFF17191C.toInt()
    private val MUTED = 0xFF5B6068.toInt()
    private val LINE = 0xFFE1DED6.toInt()
    private val ZEBRA = 0xFFF7F6F2.toInt()
    private val TRACK = 0xFFE6E4DD.toInt()
    private val WRONG = 0xFFB4361F.toInt()
    private val MULTI = 0xFF8A5300.toInt()
    private val ZERO = 0xFFBDC1C6.toInt()

    /** Gold, silver and bronze for the first three places: a soft fill, its edge, and the text on it. */
    private val MEDALS = listOf(
        Triple(0xFFFBF0CF.toInt(), 0xFFE2C266.toInt(), 0xFF7A5300.toInt()),
        Triple(0xFFEEF0F3.toInt(), 0xFFC3C8D0.toInt(), 0xFF46505C.toInt()),
        Triple(0xFFF8E7D9.toInt(), 0xFFDDAE87.toInt(), 0xFF86461A.toInt()),
    )

    private val REGULAR: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val BOLD: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    private fun text(size: Float, color: Int, face: Typeface = REGULAR, align: Paint.Align = Paint.Align.CENTER, spacing: Float = 0f) =
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = size; this.color = color; typeface = face; textAlign = align; letterSpacing = spacing
        }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
    private fun stroke(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = width }

    private val headingText = text(26f, BRAND, BOLD)
    private val kickerText = text(7.5f, BRAND, MEDIUM, spacing = 0.32f)
    private val titleText = text(16f, INK, MEDIUM)
    private val detailsText = text(9.5f, MUTED)
    private val figureText = text(15f, INK, BOLD)
    private val figureNameText = text(6.6f, 0xFF4D6B5D.toInt(), MEDIUM, spacing = 0.16f)
    private val headCell = text(8.6f, Color.WHITE, MEDIUM, spacing = 0.03f)
    private val headName = text(8.6f, Color.WHITE, MEDIUM, Paint.Align.LEFT, 0.03f)
    private val rollText = text(9.5f, INK, MEDIUM)
    private val nameText = text(9.5f, INK, align = Paint.Align.LEFT)
    private val noNameText = text(9.5f, ZERO, align = Paint.Align.LEFT)
    private val marksText = text(10f, INK, BOLD)
    private val placeText = text(9.5f, INK, MEDIUM)
    private val noteText = text(7.5f, MUTED, align = Paint.Align.LEFT)
    private val runHeading = text(12f, BRAND, BOLD, Paint.Align.LEFT)
    private val runTitle = text(10f, INK, MEDIUM, Paint.Align.LEFT)
    private val runKicker = text(7f, BRAND, MEDIUM, Paint.Align.RIGHT, 0.28f)
    private val footLeft = text(7.5f, MUTED, align = Paint.Align.LEFT)
    private val footRight = text(7.5f, MUTED, align = Paint.Align.RIGHT)
    private val counts = mapOf(BRAND to text(9.5f, BRAND, MEDIUM), WRONG to text(9.5f, WRONG, MEDIUM), MUTED to text(9.5f, MUTED, MEDIUM), MULTI to text(9.5f, MULTI, MEDIUM))
    private val zeroText = text(9.5f, ZERO)
    private val medalText = MEDALS.map { (_, _, ink) -> text(8.4f, ink, BOLD) }
    private val rule = stroke(0xFFCFE0D7.toInt(), 0.6f)
    private val footRule = stroke(LINE, 0.6f)

    /** [s] cut short with "…" to fit [width]. */
    private fun fit(s: String, p: TextPaint, width: Float) = TextUtils.ellipsize(s, p, width, TextUtils.TruncateAt.END).toString()

    /** [s] with its middle at height [y]. */
    private fun Canvas.mid(s: String, x: Float, y: Float, p: Paint) {
        val fm = p.fontMetrics
        drawText(s, x, y - (fm.ascent + fm.descent) / 2, p)
    }

    // ── the page's parts ────────────────────────────────────

    /** The first page's top: the heading, "Result sheet", the exam and its details, and four figures. Returns where the table starts. */
    private fun head(c: Canvas, s: ResultSheet): Float {
        val cx = W / 2
        val room = W - 2 * SIDE
        c.drawText(fit(s.heading, headingText, room), cx, 62f, headingText)

        // ──•  RESULT SHEET  •──
        val label = "RESULT SHEET"
        val half = kickerText.measureText(label) / 2
        val y = 81.5f
        c.drawText(label, cx, 84f, kickerText)
        for (side in listOf(-1f, 1f)) {
            val near = cx + side * (half + 12f)
            c.drawLine(near, y, near + side * 56f, y, rule)
            c.drawCircle(near, y, 1.4f, fill(BRAND))
        }

        c.drawText(fit(s.title, titleText, room), cx, 110f, titleText)
        if (s.details.isNotEmpty()) c.drawText(fit(s.details, detailsText, room), cx, 127f, detailsText)

        val figures = listOf(
            "${s.lines.size}" to "EXAMINEES",
            fmtMarks(s.fullMarks) to "FULL MARKS",
            (s.highest?.let { fmtMarks(it) } ?: "—") to "HIGHEST",
            (s.average?.let { fmtAverage(it) } ?: "—") to "AVERAGE",
        )
        val gap = 10f
        val w = (room - gap * (figures.size - 1)) / figures.size
        val top = 142f
        figures.forEachIndexed { i, (value, what) ->
            val r = RectF(SIDE + i * (w + gap), top, SIDE + i * (w + gap) + w, top + 44f)
            c.drawRoundRect(r, 8f, 8f, fill(0xFFF3F7F5.toInt()))
            c.drawRoundRect(r, 8f, 8f, stroke(0xFFD8E6DE.toInt(), 0.7f))
            c.drawText(value, r.centerX(), top + 22f, figureText)
            c.drawText(what, r.centerX(), top + 35.5f, figureNameText)
        }
        return TOP_FIRST
    }

    /** The top of the pages after the first: the heading and the exam, so a page on its own says what it is. */
    private fun runningHead(c: Canvas, s: ResultSheet): Float {
        val y = 46f
        val headingWidth = runHeading.measureText(s.heading)
        c.drawText(s.heading, SIDE, y, runHeading)
        c.drawText(fit("·  ${s.title}", runTitle, W - 2 * SIDE - headingWidth - 100f), SIDE + headingWidth + 8f, y, runTitle)
        c.drawText("RESULT SHEET", W - SIDE, y, runKicker)
        c.drawLine(SIDE, 55f, W - SIDE, 55f, footRule)
        return TOP_NEXT
    }

    private fun foot(c: Canvas, s: ResultSheet, page: Int, of: Int) {
        c.drawLine(SIDE, FOOT, W - SIDE, FOOT, footRule)
        c.drawText(fit("${s.heading} · ${s.title}", footLeft, (W - 2 * SIDE) * 0.7f), SIDE, FOOT + 13f, footLeft)
        c.drawText("Page ${page + 1} of $of", W - SIDE, FOOT + 13f, footRight)
    }

    // ── the table ───────────────────────────────────────────

    /** A column: its heading, its width, and how it draws a line's cell (in [RectF]). */
    private data class Column(val title: String, val width: Float, val start: Boolean = false, val cell: Canvas.(ResultLine, RectF) -> Unit)

    private fun columns(s: ResultSheet): List<Column> {
        val cols = buildList {
            add(Column("Roll", 50f) { l, r -> mid(l.roll.ifEmpty { "—" }, r.centerX(), r.centerY(), rollText) })
            if (s.names) add(Column("Name", 0f, start = true) { l, r ->
                if (l.name.isEmpty()) mid("—", r.left + PAD, r.centerY(), noNameText)
                else mid(fit(l.name, nameText, r.width() - 2 * PAD), r.left + PAD, r.centerY(), nameText)
            })
            add(Column("Right", 46f) { l, r -> count(l.right, BRAND, r) })
            add(Column("Wrong", 46f) { l, r -> count(l.wrong, WRONG, r) })
            add(Column("Blank", 46f) { l, r -> count(l.blank, MUTED, r) })
            add(Column("Multiple", 54f) { l, r -> count(l.multi, MULTI, r) })
            add(Column("Score", 66f) { l, r -> score(l.score, s.fullMarks, r) })
            add(Column("Position", 62f) { l, r -> position(l.position, r) })
        }
        // the name takes the room the rest leave; with no names, the rest share it
        val room = W - 2 * SIDE
        val fixed = cols.sumOf { it.width.toDouble() }.toFloat()
        return if (s.names) cols.map { if (it.width == 0f) it.copy(width = room - fixed) else it }
        else cols.map { it.copy(width = it.width * room / fixed) }
    }

    /** The table at [top]: its heading row, then [lines], light and white in turn. Returns where it ends. */
    private fun table(c: Canvas, cols: List<Column>, lines: List<ResultLine>, top: Float): Float {
        val left = SIDE; val right = W - SIDE
        val end = top + HEAD + lines.size.coerceAtLeast(1) * ROW
        val box = RectF(left, top, right, end)
        c.save()
        c.clipPath(Path().apply { addRoundRect(box, 7f, 7f, Path.Direction.CW) })
        c.drawRect(left, top, right, top + HEAD, fill(BRAND))
        var x = left
        cols.forEach { col ->
            if (col.start) c.mid(col.title, x + PAD, top + HEAD / 2, headName) else c.mid(col.title, x + col.width / 2, top + HEAD / 2, headCell)
            x += col.width
        }
        val zebra = fill(ZEBRA)
        lines.forEachIndexed { i, l ->
            val y = top + HEAD + i * ROW
            if (i % 2 == 1) c.drawRect(left, y, right, y + ROW, zebra)
            var cx = left
            cols.forEach { col -> col.cell(c, l, RectF(cx, y, cx + col.width, y + ROW)); cx += col.width }
        }
        if (lines.isEmpty()) c.mid("No marked sheets yet", (left + right) / 2, top + HEAD + ROW / 2, detailsText)
        c.restore()
        c.drawRoundRect(box, 7f, 7f, stroke(LINE, 0.8f))
        return end
    }

    /** A count in its colour; a nought in light grey, so the counts that matter stand out. */
    private fun Canvas.count(n: Int, color: Int, r: RectF) = mid("$n", r.centerX(), r.centerY(), if (n == 0) zeroText else counts.getValue(color))

    /** The marks, and under them a slim bar of how much of the full marks they are. */
    private fun Canvas.score(v: Double, full: Double, r: RectF) {
        drawText(fmtMarks(v), r.centerX(), r.top + 12.4f, marksText)
        val w = 30f; val h = 2.2f
        val bar = RectF(r.centerX() - w / 2, r.top + 15.2f, r.centerX() + w / 2, r.top + 15.2f + h)
        drawRoundRect(bar, h / 2, h / 2, fill(TRACK))
        val share = if (full > 0) (v / full).coerceIn(0.0, 1.0).toFloat() else 0f
        if (share > 0f) drawRoundRect(RectF(bar.left, bar.top, bar.left + w * share, bar.bottom), h / 2, h / 2, fill(BRAND))
    }

    /** "1st" on gold, "2nd" on silver, "3rd" on bronze; the rest plain. */
    private fun Canvas.position(n: Int, r: RectF) {
        val medal = MEDALS.getOrNull(n - 1)
        if (medal == null) { mid(ordinal(n), r.centerX(), r.centerY(), placeText); return }
        val (bg, edge, _) = medal
        val pill = RectF(r.centerX() - 18f, r.centerY() - 7f, r.centerX() + 18f, r.centerY() + 7f)
        drawRoundRect(pill, 7f, 7f, fill(bg))
        drawRoundRect(pill, 7f, 7f, stroke(edge, 0.7f))
        mid(ordinal(n), r.centerX(), r.centerY(), medalText[n - 1])
    }
}
