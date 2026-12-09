package com.omrscanner.app

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.MarkCodec
import com.omrscanner.app.ui.scan.beepPcm
import com.omrscanner.app.ui.scan.heldWay
import com.omrscanner.app.ui.scan.twoBubbleChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the scan screen checks before it saves a sheet: one scanned already, its roll and set, and which way the phone is held. */
class ScanCheckTest {
    private val exam = ExamEntity(id = 1, title = "Physics", className = "Class 10", date = "", questions = 5, options = 4, rollDigits = 3, setCode = true)
    private val students = listOf("001" to "Rahim Uddin", "002" to "Fatema Akter", "003" to "Tanvir Hasan").map { (r, n) -> StudentEntity(examId = 1, roll = r, name = n) }
    private val keys = listOf("101", "102").map { AnswerKeyEntity(1, it, KeyCodec.encode(intArrayOf(0, 1, 2, 3, 0))) }
    private val answers = listOf(Mark(0), Mark(1), Mark(2), Mark(Mark.BLANK), Mark(Mark.DOUBLE, listOf(1, 3)))
    private val first = SheetEntity(id = 7, examId = 1, rollRead = "001", roll = "001", setRead = "101", setCode = "101", marks = MarkCodec.encode(answers))
    private val b = ExamBundle(exam, students, keys, listOf(first))

    @Test fun theSameSheetShownAgainIsKnown() {
        assertEquals(7L, b.alreadyScanned("001", "101", answers)?.id)
    }

    @Test fun anotherReadingIsANewSheet() {
        assertNull("another answer", b.alreadyScanned("001", "101", answers.toMutableList().also { it[3] = Mark(2) }))
        assertNull("the other of two answers", b.alreadyScanned("001", "101", answers.toMutableList().also { it[4] = Mark(Mark.DOUBLE, listOf(0, 3)) }))
        assertNull("another roll", b.alreadyScanned("002", "101", answers))
        assertNull("another set", b.alreadyScanned("001", "102", answers))
    }

    @Test fun anAnswerTheTeacherFixedDoesntMakeItNew() {
        // the teacher said question 5's two answers were meant as B; the sheet shown again still reads two
        val fixed = first.copy(marks = MarkCodec.encode(answers.toMutableList().also { it[4] = Mark(1, fixed = true) }))
        assertEquals(7L, b.copy(sheets = listOf(fixed)).alreadyScanned("001", "101", answers)?.id)
    }

    /** No two sheets share a roll: one read in full that another sheet has is taken; one with a digit not read never is. */
    @Test fun aRollAnotherSheetHasIsTaken() {
        assertEquals(7L, b.rollTaken("001")?.id)
        assertNull("the sheet itself", b.rollTaken("001", except = 7))
        assertNull("nobody's yet", b.rollTaken("002"))
        assertNull("a digit not read", b.copy(sheets = listOf(first.copy(roll = "0?1"))).rollTaken("0?1"))
        assertNull("no roll on the sheet", b.copy(exam = exam.copy(rollDigits = 0)).rollTaken("001"))
    }

    /**
     * A sheet held on the scan screen is kept to check later under the roll typed if it's a student's, else the
     * one read, and only if no other sheet has it: going back with roll 001 held doesn't save a second 001.
     */
    @Test fun aSheetKeptToCheckLaterNeverTakesARollThatsTaken() {
        assertEquals("002", b.rollToKeep("002", "001"))
        assertEquals("001", b.rollToKeep("00", "001"))
        assertEquals("0?2", b.rollToKeep("", "0?2"))
        assertEquals(7L, b.rollTaken(b.rollToKeep("", "001"))?.id)     // read as 001, which is taken: not kept
        assertNull(b.rollTaken(b.rollToKeep("003", "001")))             // put right to 003: kept
    }

    /** The beep: 110 ms, starting and ending at silence (no click), and never as loud as clipping. */
    @Test fun theBeepIsShortAndClean() {
        val pcm = beepPcm(44100)
        assertEquals(4851, pcm.size)
        assertEquals(0, pcm.first().toInt())
        assertEquals(0, pcm.last().toInt())
        val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("loud enough: $peak", peak > 12000)
        assertTrue("well short of clipping: $peak", peak < 20000)
    }

    @Test fun aRollPutRightIsStillTheSameSheet() {
        // read as 0?1, which the teacher made 001: the same sheet reads 0?1 again
        val putRight = first.copy(rollRead = "0?1", rollAlt = "1:05")
        assertEquals(7L, b.copy(sheets = listOf(putRight)).alreadyScanned("0?1", "101", answers)?.id)
    }

    @Test fun rollsAndSets() {
        assertTrue(b.rollOk("002"))
        assertFalse("not on the list", b.rollOk("009"))
        assertFalse("not read in full", b.rollOk("0?2"))
        assertEquals(7L, b.sheetWithRoll("001")?.id)
        assertNull("its own roll", b.sheetWithRoll("001", except = 7))
        assertNull(b.sheetWithRoll("002"))
        assertTrue(b.setOk("102"))
        assertFalse("no such set", b.setOk("105"))
        assertFalse("not read in full", b.setOk("1?2"))
    }

    @Test fun beforeAnyAnswersAnySetReadInFullWill() {
        val noKey = b.copy(keyRows = listOf(AnswerKeyEntity(1, "101", KeyCodec.encode(KeyCodec.blank(5)))))
        assertTrue(noKey.setOk("105"))
        assertFalse(noKey.setOk("1?5"))
    }

    @Test fun anExamWithoutRollOrSetTakesAnything() {
        val bare = b.copy(exam = exam.copy(rollDigits = 0, setCode = false))
        assertTrue(bare.rollOk(""))
        assertTrue(bare.setOk("?"))
        assertNull("no roll to share", bare.sheetWithRoll(""))
    }

    @Test fun twoBubblesInAColumnGiveTwoCodes() {
        assertEquals(listOf("013", "023"), twoBubbleChoices("0?3", "1:12"))
        assertEquals("another column can't be read either", emptyList<String>(), twoBubbleChoices("??3", "1:12"))
        assertEquals(emptyList<String>(), twoBubbleChoices("003", ""))
        assertEquals(emptyList<String>(), twoBubbleChoices("0?3", "7:12"))
    }

    @Test fun theWayThePhoneIsHeldChangesOnlyPastHalfway() {
        assertEquals(0, heldWay(30, 0))
        assertEquals("just past 45°: not yet", 0, heldWay(55, 0))
        assertEquals(90, heldWay(70, 0))
        assertEquals(90, heldWay(110, 90))
        assertEquals("left side up, then upright again", 0, heldWay(10, 90))
        assertEquals(270, heldWay(280, 0))
        assertEquals(0, heldWay(330, 0))
        assertEquals("upside down", 180, heldWay(175, 90))
        assertEquals(0, heldWay(355, 270))
    }
}
