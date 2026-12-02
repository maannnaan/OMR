package com.omrscanner.app

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.omr.Grading
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.MarkCodec
import com.omrscanner.app.omr.NO_SET
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GradingTest {
    @Test fun marksRoundTrip() {
        val marks = listOf(Mark(2), Mark(Mark.BLANK), Mark(Mark.DOUBLE, listOf(1, 3)), Mark(0, erased = 2), Mark(3, fixed = true))
        assertEquals(marks, MarkCodec.decode(MarkCodec.encode(marks)))
    }

    @Test fun keyResizeKeepsAnswersAndClearsNewQuestions() {
        assertArrayEquals(intArrayOf(0, 1, -1), KeyCodec.fit(intArrayOf(4, 1), 3, 4))
    }

    @Test fun scoreSkipsUnsetKeyAndDoubles() {
        val marks = listOf(Mark(1), Mark(2), Mark(Mark.DOUBLE, listOf(0, 1)), Mark(3))
        assertEquals(1, Grading.score(marks, intArrayOf(1, 0, 0, -1)))
    }

    @Test fun doublesNeedReviewOnlyUnderReviewRule() {
        val marks = listOf(Mark(Mark.DOUBLE, listOf(0, 1)), Mark(Mark.BLANK))
        assertEquals(1, Grading.issues(marks, "review"))
        assertEquals(0, Grading.issues(marks, "wrong"))
    }

    private val students = listOf("007", "008", "009").mapIndexed { i, r -> StudentEntity(i + 1L, 1, r, "Student $r") }
    private fun sheet(id: Long, roll: String, set: String) = SheetEntity(
        id = id, examId = 1, rollRead = roll, roll = roll, setRead = set, setCode = set,
        marks = MarkCodec.encode(listOf(Mark(0), Mark(1), Mark(2), Mark(3), Mark(0))), scannedAt = id,
    )
    private fun key(set: String, vararg answers: Int) = AnswerKeyEntity(1, set, KeyCodec.encode(if (answers.isEmpty()) KeyCodec.blank(5) else answers))

    /**
     * Sheets can be scanned before the answer key is in. Until it comes they're kept as read, but not marked:
     * no 0 out of 5, nothing sent to the website, nobody asked to check a set the exam doesn't know yet. The
     * moment a set's answers come, its sheets are marked.
     */
    @Test fun sheetsScannedBeforeTheKeyWaitAndAreMarkedWhenItComes() {
        val s1 = sheet(1, "007", "001"); val s2 = sheet(2, "008", "002")
        val exam = ExamEntity(id = 1, title = "Quiz", className = "", date = "", questions = 5, options = 4, rollDigits = 3, setCode = true)

        // no key at all yet (an exam started before its answers came), or only empty ones (made here, not typed yet)
        for (keys in listOf(emptyList(), listOf(key("001"), key("002")))) {
            val b = ExamBundle(exam, students, keys, listOf(s1, s2))
            assertTrue(b.noKey)
            assertEquals(2, b.waitingCount)
            assertNull(b.points(s1)); assertNull(b.score(s1))
            assertEquals("—", b.scoreText(s1))
            assertNull(b.resultRow(s1))
            assertFalse("a set isn't wrong before the exam's sets are known", b.needsCheck(s1))
            assertTrue(b.toUpload.isEmpty())
            assertTrue(b.pointsList.isEmpty())
            assertEquals("—", b.average)
        }

        // set 001's answers come: its sheet is marked at once; set 002's still waits, and isn't sent
        val b = ExamBundle(exam, students, listOf(key("001", 0, 1, 2, 3, 1), key("002")), listOf(s1, s2))
        assertFalse(b.noKey)
        assertFalse(b.waiting(s1)); assertEquals(4.0, b.points(s1)!!, 1e-9); assertEquals("4/5", b.scoreText(s1))
        assertTrue(b.waiting(s2)); assertNull(b.points(s2))
        assertEquals(1, b.waitingCount)
        assertEquals(listOf(1L), b.toUpload.map { it.id })

        // once the exam has answers, a sheet whose set code isn't one of its sets needs a look
        val s3 = sheet(3, "009", "005")
        assertTrue(b.copy(sheets = listOf(s1, s2, s3)).needsCheck(s3))

        // without set codes, the one key decides
        val one = exam.copy(setCode = false)
        val s = s1.copy(setCode = NO_SET)
        assertTrue(ExamBundle(one, students, listOf(key(NO_SET)), listOf(s)).waiting(s))
        assertFalse(ExamBundle(one, students, listOf(key(NO_SET, 0, 0, 0, 0, 0)), listOf(s)).waiting(s))
    }
}
