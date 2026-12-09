package com.omrscanner.app

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.ResultLine
import com.omrscanner.app.data.ResultSheet
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.data.fmtAverage
import com.omrscanner.app.data.ordinal
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.MarkCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The result sheet's lines: who's on it, their counts and marks, their positions, and the order and pages. */
class ResultSheetTest {
    private val exam = ExamEntity(
        id = 1, title = "  Physics weekly test ", className = "Class 10", date = "", questions = 4, options = 4,
        rollDigits = 3, setCode = true, pyServer = "https://pythagoras.bd", pyExamCode = "PHY-W12", marksRight = 1.0, marksWrong = 0.25,
    )
    private val students = listOf("001" to "Rahim Uddin", "002" to "  Fatema Akter ", "003" to "Tanvir Hasan", "010" to "Nusrat Jahan")
        .mapIndexed { i, (roll, name) -> StudentEntity(i + 1L, 1, roll, name) }

    /** Set 101's answers are A B C D; set 102's aren't in yet. */
    private val keys = listOf(AnswerKeyEntity(1, "101", KeyCodec.encode(intArrayOf(0, 1, 2, 3))), AnswerKeyEntity(1, "102", KeyCodec.encode(KeyCodec.blank(4))))

    /** A sheet marked [answers]: a letter for a bubble, "-" for none, "*" for two in one question. */
    private fun sheet(id: Long, roll: String, answers: String, set: String = "101") = SheetEntity(
        id = id, examId = 1, rollRead = roll, roll = roll, setRead = set, setCode = set, scannedAt = id,
        marks = MarkCodec.encode(answers.map { c ->
            when (c) {
                '-' -> Mark(Mark.BLANK)
                '*' -> Mark(Mark.DOUBLE, listOf(0, 1))
                else -> Mark(c - 'A')
            }
        }),
    )

    private val sheets = listOf(
        sheet(1, "010", "ABCD"), // 4
        sheet(2, "002", "ABC-"), // 3
        sheet(3, "001", "ABCA"), // 3 less 0.25 for the wrong one
        sheet(4, "003", "AB*-"), // 2 less 0.25: two answers count as wrong
        sheet(5, "02?", "ABC-"), // 3: the roll wasn't read in full, but the marks are there
        sheet(6, "004", "ABCD", set = "102"), // waiting for set 102's answers
    )
    private val b = ExamBundle(exam, students, keys, sheets)

    private fun ResultSheet.rolls() = lines.map { it.roll }

    @Test fun everyMarkedSheetHasItsCountsMarksAndName() {
        val s = ResultSheet.of(b, byPosition = false, heading = "পিথাগোরাস", date = "8 Dec 2026")
        assertEquals(
            listOf(
                ResultLine("001", "Rahim Uddin", 3, 1, 0, 0, 2.75, 4),
                ResultLine("002", "Fatema Akter", 3, 0, 1, 0, 3.0, 2),
                ResultLine("003", "Tanvir Hasan", 2, 0, 1, 1, 1.75, 5),
                ResultLine("010", "Nusrat Jahan", 4, 0, 0, 0, 4.0, 1),
                ResultLine("02?", "", 3, 0, 1, 0, 3.0, 2),
            ),
            s.lines,
        )
        assertEquals("পিথাগোরাস", s.heading)
        assertEquals("Physics weekly test", s.title)
        assertEquals("Class 10 · 4 questions · Exam ID PHY-W12 · 0.25 off for a wrong answer · 8 Dec 2026", s.details)
        assertEquals(4.0, s.fullMarks, 0.0)
        assertEquals(4.0, s.highest!!, 0.0)
        assertEquals(2.9, s.average!!, 1e-9)
        assertTrue(s.names)
    }

    /** Equal marks share a position and the next is skipped (1, 2, 2, 4), as in a board's merit list. */
    @Test fun equalMarksShareAPosition() {
        val s = ResultSheet.of(b, byPosition = true, heading = "", date = "")
        assertEquals(listOf(1, 2, 2, 4, 5), s.lines.map { it.position })
        assertEquals(listOf("010", "002", "02?", "001", "003"), s.rolls())
    }

    /** The exam's results list shows the same places as the result sheet; a sheet waiting for its key has none. */
    @Test fun everyMarkedSheetHasItsPlace() {
        assertEquals(mapOf(1L to 1, 2L to 2, 5L to 2, 3L to 4, 4L to 5), b.positions)
        assertTrue(b.copy(keyRows = emptyList()).positions.isEmpty())
    }

    @Test fun byRollIsInNumberOrderWithUnreadRollsLast() {
        val more = b.copy(sheets = sheets + sheet(7, "9", "ABCD") + sheet(8, "100", "----"))
        assertEquals(listOf("001", "002", "003", "9", "010", "100", "02?"), ResultSheet.of(more, false, "", "").rolls())
    }

    @Test fun sheetsWaitingForTheirKeyAreLeftOff() {
        assertFalse("004" in ResultSheet.of(b, false, "", "").rolls())
        val none = ResultSheet.of(b.copy(keyRows = emptyList()), false, "", "")
        assertTrue(none.lines.isEmpty())
        assertNull(none.highest)
        assertNull(none.average)
        assertEquals(listOf(emptyList<ResultLine>()), none.pages) // one page, saying no sheet is marked yet
    }

    @Test fun anEmptyHeadingIsPythagoras() {
        assertEquals(ResultSheet.HEADING, ResultSheet.of(b, false, "  ", "").heading)
        assertEquals("Dhaka Ideal School", ResultSheet.of(b, false, " Dhaka Ideal School ", "").heading)
    }

    /** An exam with no class list has no names, so the sheet leaves the column out; an exam marked 1 off 0 says nothing of deductions. */
    @Test fun noClassListMeansNoNames() {
        val open = b.copy(students = emptyList(), exam = exam.copy(className = " ", marksWrong = null, pyServer = null, pyExamCode = null))
        val s = ResultSheet.of(open, false, "", "")
        assertFalse(s.names)
        assertEquals("4 questions", s.details)
    }

    @Test fun twentyEightLinesOnTheFirstPageThenThirtyFour() {
        fun pages(n: Int) = ResultSheet("", "", "", 30.0, List(n) { ResultLine("$it", "", 0, 0, 0, 0, 0.0, 1) }).pages.map { it.size }
        assertEquals(listOf(1), pages(1))
        assertEquals(listOf(28), pages(28))
        assertEquals(listOf(28, 1), pages(29))
        assertEquals(listOf(28, 34), pages(62))
        assertEquals(listOf(28, 34, 1), pages(63))
        assertEquals(listOf(28, 34, 34, 4), pages(100))
    }

    @Test fun positionsReadAsPlaces() {
        assertEquals(
            listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "23rd", "101st", "111th", "112th"),
            listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 23, 101, 111, 112).map(::ordinal),
        )
    }

    @Test fun averagesToOnePlace() {
        assertEquals(listOf("2.9", "21", "3", "2.9", "0", "-0.3"), listOf(2.9, 21.0, 2.95, 2.94, 0.0, -0.25).map(::fmtAverage))
    }
}
