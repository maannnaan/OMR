package com.omrscanner.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.ResultSheet
import com.omrscanner.app.data.ResultSheetPdf
import com.omrscanner.app.omr.Layout
import com.omrscanner.app.omr.SheetCode
import com.omrscanner.app.omr.SheetLayout
import com.omrscanner.app.omr.SheetPdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The OMR sheet exactly as it prints (SheetPdf draws the PDF pages and this picture alike), on a page
 * of A4 at 150 dpi. The pictures land beside the screens' in app/src/test/snapshots/images.
 */
class SheetsTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenWidth = 1240, screenHeight = 1754, xdpi = 160, ydpi = 160, density = Density.MEDIUM, softButtons = false),
        theme = "android:Theme.Material.Light.NoActionBar",
        maxPercentDifference = 0.5,
    )

    /** The page as it prints: the sheet at the top of the A4 page, as tall as its questions need. */
    private fun sheet(name: String, layout: Layout) = paparazzi.snapshot(name) {
        val bmp = SheetPdf.preview(layout, 1240)
        Box(Modifier.fillMaxSize().background(Color.White)) {
            Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height))
        }
    }

    @Test fun english() = sheet("sheet-english-30", Layout(30, 4, "ABC", "English", 3, true, true, "Dhaka Ideal School", "Physics · Chapter 3 test"))

    @Test fun bangla() = sheet("sheet-bangla-50", Layout(50, 4, "BANGLA", "Bangla", 2, true, true, "ঢাকা আইডিয়াল স্কুল", "পদার্থবিজ্ঞান · মডেল টেস্ট"))

    @Test fun hundred() = sheet("sheet-english-100", Layout(100, 4, "ABC", "English", 3, false, true, "Dhaka Ideal School", "General knowledge · 100 questions"))

    @Test fun fiveChoices() = sheet("sheet-english-60x5", Layout(60, 5, "ABC", "English", 3, true, true, "Dhaka Ideal School", "English · 60 questions, 5 choices"))

    @Test fun shortQuiz() = sheet("sheet-quiz-12", Layout(12, 4, "123", "English", 0, false, false, "Dhaka Ideal School", "Class test"))

    // ── the result sheet, as it prints ─────────────────────────

    private fun results(name: String, sheet: ResultSheet, page: Int = 0) = paparazzi.snapshot(name) {
        val bmp = ResultSheetPdf.preview(sheet, 1240, page)
        Box(Modifier.fillMaxSize().background(Color.White)) {
            Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height))
        }
    }

    private fun of(b: ExamBundle, byPosition: Boolean = false) = ResultSheet.of(b, byPosition, ResultSheet.HEADING, "8 Dec 2026")

    /** 66 of a class of 70, highest marks first: three pages. */
    private val bigClass by lazy {
        of(Samples.bundle(11, "Physics weekly test", 70, listOf("001", "002", "003"), keyed = true, scanned = 66, pythagoras = "PHY-W12", marksWrong = 0.25, doubles = true), byPosition = true)
    }

    @Test fun resultSheet() = results(
        "results-26",
        of(Samples.bundle(10, "Physics weekly test", 26, listOf("001", "002", "003"), keyed = true, scanned = 26, pythagoras = "PHY-W12", marksWrong = 0.25, doubles = true)),
    )

    @Test fun resultSheetFirstPage() = results("results-66-page-1", bigClass, 0)

    @Test fun resultSheetNextPage() = results("results-66-page-2", bigClass, 1)

    @Test fun resultSheetLastPage() = results("results-66-page-3", bigClass, 2)

    /** No class list: no names, so the other columns share the width. */
    @Test fun resultSheetWithoutNames() = results("results-no-class-list", of(Samples.bundle(6, "Model test · Chemistry", 0, listOf("001", "002"), keyed = true, scanned = 8, pythagoras = "CHEM-M3")))

    /** Names and the exam's name in Bangla. */
    @Test fun resultSheetInBangla() {
        val names = listOf("রহিম উদ্দিন", "ফাতেমা আক্তার", "তানভীর হাসান", "নুসরাত জাহান", "সাকিব হোসেন", "মালিহা রহমান", "আরিফ চৌধুরী", "সুমাইয়া ইসলাম")
        val b = Samples.bundle(12, "পদার্থবিজ্ঞান · সাপ্তাহিক পরীক্ষা", 8, listOf("101"), keyed = true, scanned = 8, bangla = true)
        results("results-bangla", of(b.copy(students = b.students.mapIndexed { i, s -> s.copy(name = names[i]) }), byPosition = true))
    }

    /**
     * A short exam's sheet ends right below its last row: the box, the warning line, then the bottom corner
     * squares. The rest of the A4 page is outside the squares. A long exam still fills the page, and the old
     * full-page design (read, no longer printed) is A4-tall whatever its questions.
     */
    @Test fun aShortSheetEndsBelowItsLastRow() {
        val l = Layout(30, 4, "ABC", "English", 3, true, true, "", "")
        val sl = SheetLayout(l)
        assertEquals(848f, sl.height, 0.01f)
        val lastRowBottom = sl.answerBubble(9, 0).y + sl.bubbleR
        assertTrue("the box closes right below the last row", sl.contentBottom - lastRowBottom in 8f..30f)
        assertEquals(sl.contentBottom, sl.answersRect.bottom, 0f)
        assertEquals(listOf(50f to 50f, 950f to 50f, 950f to 798f, 50f to 798f), sl.markerCenters.map { it.x to it.y })
        assertEquals(SheetLayout.H, SheetLayout(l.copy(questions = 100)).height, 0.5f)
        assertEquals(SheetLayout.H, SheetLayout(l.copy(version = 1)).height, 0f)
        assertEquals(1364f, SheetLayout(l.copy(version = 1)).markerCenters[2].y, 0f)
    }

    /**
     * On every sheet that can be printed, everything the reader samples lies well inside the four corner
     * squares, and the white around each square (20 units) and between the code's squares stays clear.
     */
    @Test fun everySheetKeepsItsBubblesInsideItsCornerSquares() {
        var sheets = 0
        for (q in 1..100) for (o in 2..6) for (roll in 0..8) for (set in listOf(false, true)) for (names in listOf(false, true)) {
            val l = Layout(q, o, "ABC", "English", roll, set, names, "", "")
            if (!SheetLayout.fits(l)) continue
            val sl = SheetLayout(l); sheets++
            val m = sl.markerCenters
            // inside the frame of the squares' centres, and clear of each square and the 20 units of white round it
            fun clear(x: Float, y: Float, r: Float) = x - r >= m[0].x && x + r <= m[1].x && y - r >= m[0].y && y + r <= m[2].y &&
                m.none { c -> x + r > c.x - 40f && x - r < c.x + 40f && y + r > c.y - 40f && y - r < c.y + 40f }
            for (qq in 0 until q) for (oo in 0 until o) { val b = sl.answerBubble(qq, oo); assertTrue("$l Q${qq + 1}", clear(b.x, b.y, sl.bubbleR)) }
            for (p in sl.panels) for (c in 0 until p.cols) for (d in 0..9) { val b = sl.idBubble(p, c, d); assertTrue("$l ${p.title}", clear(b.x, b.y, sl.idBubbleR)) }
            val code = sl.codeCells
            assertTrue("$l code clear of the squares", code.first().left >= m[3].x + 40f && code.last().right <= m[2].x - 40f)
            assertTrue("$l code clear of the warning line", code.first().top >= sl.warnBaseline + 20f)
            assertTrue("$l the sheet fits on A4", sl.height <= SheetLayout.H)
        }
        assertTrue(sheets > 4000)
    }

    /** The layout code reads back as exactly the layout it was printed for, and one wrong square never passes for another layout. */
    @Test fun theLayoutCodeReadsBackAndCatchesAMisreadSquare() {
        val seen = HashMap<String, Layout>()
        for (q in 1..100) for (o in 2..6) for (roll in 0..8) for (set in listOf(false, true)) for (names in listOf(false, true)) {
            val l = Layout(q, o, "ABC", "English", roll, set, names, "", "")
            val cells = SheetCode.cells(l)
            assertEquals(SheetCode.CELLS, cells.size)
            val read = SheetCode.read(cells)
            assertTrue("$l", read != null && SheetCode.matches(read, l))
            assertEquals("two layouts share a code", null, seen.put(cells.joinToString("") { if (it) "1" else "0" }, l))
            for (i in cells.indices) {
                val one = cells.copyOf().also { it[i] = !it[i] }
                assertEquals("$l with square $i misread", null, SheetCode.read(one))
            }
        }
    }

    /** More questions, choices or roll digits shrink the bubbles; a sheet is refused only below a size that still scans well. */
    @Test fun sheetsKeepTheirBubblesBigEnough() {
        val full = Layout(100, 4, "ABC", "English", 3, true, true, "", "")
        assertTrue("100 questions of 4 choices, with a set code", SheetLayout.fits(full))
        assertTrue("…of 5 choices", SheetLayout.fits(full.copy(options = 5)))
        assertTrue("…of 6 choices, without a set code", SheetLayout.fits(full.copy(options = 6, setCode = false)))
        assertFalse("…of 6 choices, with a set code", SheetLayout.fits(full.copy(options = 6)))
        assertEquals(82, SheetLayout.maxQuestions(full.copy(options = 6)))
        assertFalse("an 8-digit roll leaves too little room for 100", SheetLayout.fits(full.copy(rollDigits = 8)))
        assertTrue("…but 60 fit", SheetLayout.fits(full.copy(rollDigits = 8, questions = 60)))
        (2..6).forEach { n -> assertTrue("30 questions of $n choices", SheetLayout.fits(full.copy(questions = 30, options = n))) }
    }
}
