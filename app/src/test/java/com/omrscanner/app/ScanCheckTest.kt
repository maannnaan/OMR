package com.omrscanner.app

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.IdIssue
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.MarkCodec
import com.omrscanner.app.omr.OmrReader
import com.omrscanner.app.ui.scan.NEITHER
import com.omrscanner.app.ui.scan.ScanPhase
import com.omrscanner.app.ui.scan.ScanSound
import com.omrscanner.app.ui.scan.SheetRead
import com.omrscanner.app.ui.scan.bubbleChoices
import com.omrscanner.app.ui.scan.filledWords
import com.omrscanner.app.ui.scan.heldLookOf
import com.omrscanner.app.ui.scan.heldWay
import com.omrscanner.app.ui.scan.orList
import com.omrscanner.app.ui.scan.rollAndSetRight
import com.omrscanner.app.ui.scan.savesAsRead
import com.omrscanner.app.ui.scan.wavBytes
import com.omrscanner.app.ui.scan.withPicks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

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

    /**
     * The scan sounds: one beep (saved), two beeps (scanned already), a falling tone (to put right). Each starts
     * and ends at silence (no click), all are as loud as each other and never clipped, and they're told apart by
     * how long they last, how many notes they have and their pitch: high, middle, low.
     */
    @Test fun theThreeSoundsAreCleanEquallyLoudAndApart() {
        val rate = 44100
        val pcm = ScanSound.entries.associateWith { it.pcm(rate) }
        assertEquals("110, 230 and 410 ms", listOf(4851, 10143, 18081), ScanSound.entries.map { pcm.getValue(it).size })
        pcm.forEach { (s, p) ->
            assertEquals("$s starts silent", 0, p.first().toInt())
            assertEquals("$s ends silent", 0, p.last().toInt())
            val peak = p.maxOf { abs(it.toInt()) }
            assertTrue("$s as loud as the others, never clipped: $peak", peak in 24000..24576)
        }
        // the pitch heard: the tone crosses silence twice a turn (its overtones add no crossings)
        fun pitch(p: ShortArray, from: Int, to: Int): Double {
            val crossings = (from + 1 until to).count { i -> (p[i - 1] < 0) != (p[i] < 0) }
            return crossings / 2.0 / ((to - from).toDouble() / rate)
        }
        fun near(hz: Double, want: Double) = assertTrue("$hz Hz, not $want", abs(hz - want) / want < 0.03)
        near(pitch(pcm.getValue(ScanSound.SAVED), 0, 4851), 1760.0)
        near(pitch(pcm.getValue(ScanSound.AGAIN), 0, 3528), 1319.0)
        near(pitch(pcm.getValue(ScanSound.FIX), 0, 6174), 880.0)
        near(pitch(pcm.getValue(ScanSound.FIX), 7497, 18081), 587.0)   // falling
        // the two beeps, with silence between
        val again = pcm.getValue(ScanSound.AGAIN)
        assertTrue("silent between the beeps", (3528 until 3528 + 3087).all { again[it].toInt() == 0 })
        assertTrue("the second beep sounds", (6615 until 10143).any { again[it].toInt() != 0 })
    }

    /** The three sounds as WAV files in app/build/scan-sounds, to listen to on the computer before installing. */
    @Test fun theSoundsCanBeHeardOnTheComputer() {
        val dir = File("build/scan-sounds").apply { mkdirs() }
        ScanSound.entries.forEach { s -> File(dir, "${s.name.lowercase()}.wav").writeBytes(wavBytes(s.pcm(44100), 44100)) }
        assertTrue(ScanSound.entries.all { File(dir, "${it.name.lowercase()}.wav").length() == 44L + 2 * it.pcm(44100).size })
    }

    /** A sound goes to Android's sound-effect player as a WAV file: a 44-byte header, then the samples as they are. */
    @Test fun aSoundIsAWavFile() {
        val pcm = ScanSound.SAVED.pcm(44100)
        val wav = wavBytes(pcm, 44100)
        val le = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        assertEquals(44 + pcm.size * 2, wav.size)
        assertEquals(wav.size - 8, le.getInt(4))
        assertEquals("PCM", 1, le.getShort(20).toInt())
        assertEquals("one channel", 1, le.getShort(22).toInt())
        assertEquals(44100, le.getInt(24))
        assertEquals(44100 * 2, le.getInt(28))
        assertEquals("bits", 16, le.getShort(34).toInt())
        assertEquals(pcm.size * 2, le.getInt(40))
        assertEquals(pcm[1000], le.getShort(44 + 2 * 1000))
    }

    /** Questions with two answers filled are held to choose between only on an exam whose teacher chooses on each sheet. */
    @Test fun twoAnswersAreChosenOnlyWhenTheTeacherChoosesOnEachSheet() {
        assertEquals("counted wrong, as in board exams", emptyList<Int>(), b.toChoose(answers))
        assertEquals(listOf(4), b.copy(exam = exam.copy(doubleRule = "review")).toChoose(answers))
    }

    @Test fun theTeachersChoicesGoIn() {
        val chose = withPicks(answers, mapOf(4 to 3))
        assertEquals(Mark(3, fixed = true), chose[4])
        assertEquals(answers.take(4), chose.take(4))
        assertEquals("neither: the two answers stay", answers, withPicks(answers, mapOf(4 to NEITHER)))
    }

    /**
     * A sheet held on the scan screen shows violet when it's the same sheet scanned again (its roll's earlier scan
     * has the same answers, or a few read differently), red when something on it is to be put right: a set to put
     * right is red even on the same sheet scanned again.
     */
    @Test fun aSheetScannedAgainIsVioletAndOneToPutRightIsRed() {
        fun look(roll: String, set: String = "101", marks: List<Mark> = answers) = heldLookOf(b, SheetRead(roll, "", set, "", marks))
        assertEquals(ScanPhase.AGAIN, look("001"))
        assertEquals("one read differently", ScanPhase.AGAIN, look("001", marks = answers.toMutableList().also { it[3] = Mark(3) }))
        assertEquals("a digit not read", ScanPhase.FIX, look("0?1"))
        assertEquals("a set not read", ScanPhase.FIX, look("002", set = "1?1"))
        assertEquals("a set not read, on the same sheet scanned again", ScanPhase.FIX, look("001", set = "1?1"))
        assertEquals("a set the exam doesn't have, on the same sheet", ScanPhase.FIX, look("001", set = "105"))
        val other = listOf(Mark(3), Mark(0), Mark(1), Mark(2), Mark(2))
        assertEquals("every answer differs: another student's, with this roll", ScanPhase.FIX, look("001", marks = other))
    }

    /**
     * A roll or set-code column with a second bubble filled is never read as the darker digit alone, however much
     * lighter the second: the digit is left unread, every filled one offered. A mark as faint as an eraser leaves
     * is still ignored, and an answer keeps the Rubbed-out marks setting.
     */
    @Test fun aSecondBubbleFilledInARollOrSetColumnLeavesTheDigitUnread() {
        fun col(vararg filled: Pair<Int, Double>) = List(10) { d -> filled.firstOrNull { it.first == d }?.second ?: 0.04 }
        val firmAndLighter = col(1 to 0.85, 3 to 0.40)
        assertEquals(Mark(Mark.DOUBLE, listOf(1, 3)), OmrReader.decideDigit(firmAndLighter, 0.55))
        assertEquals("on a question, the lighter is rubbed out", Mark(1, erased = 3), OmrReader.decide(firmAndLighter, 0.55))
        assertEquals("rubbed out", Mark(1, erased = 3), OmrReader.decideDigit(col(1 to 0.85, 3 to 0.20), 0.55))
        assertEquals("three filled", Mark(Mark.DOUBLE, listOf(1, 3, 6)), OmrReader.decideDigit(col(1 to 0.85, 3 to 0.40, 6 to 0.70), 0.55))
        assertEquals("two alike", Mark(Mark.DOUBLE, listOf(2, 5)), OmrReader.decideDigit(col(2 to 0.80, 5 to 0.75), 0.55))
        assertEquals("one", Mark(4), OmrReader.decideDigit(col(4 to 0.70), 0.55))
        assertEquals("none", Mark(Mark.BLANK), OmrReader.decideDigit(col(), 0.55))
        assertEquals("every bubble", Mark(Mark.DOUBLE, (0..9).toList()), OmrReader.decideDigit(List(10) { 0.6 }, 0.55))
    }

    /**
     * Every roll or set filled wrong holds the sheet, red, with the panel open: more than one bubble or none in a
     * column, a set the exam doesn't have, another student's roll. One filled right is saved at once.
     */
    @Test fun everyRollOrSetFilledWrongIsHeld() {
        fun read(roll: String, set: String = "102", rollAlt: String = "", setAlt: String = "", marks: List<Mark> = answers) =
            SheetRead(roll, rollAlt, set, setAlt, marks)
        assertTrue("filled right", savesAsRead(b, read("002")))
        assertTrue("a roll not on the class list, read in full", savesAsRead(b, read("075")))
        mapOf(
            "two bubbles in a roll column" to read("0?2", rollAlt = "1:07"),
            "a roll column left blank" to read("0?2"),
            "two bubbles in a set column" to read("002", set = "1?2", setAlt = "1:03"),
            "a set column left blank" to read("002", set = "1?2"),
            "a set the exam doesn't have" to read("002", set = "105"),
            "another student's roll" to read("001", marks = listOf(Mark(3), Mark(0), Mark(1), Mark(2), Mark(2))),
        ).forEach { (what, r) ->
            assertFalse("$what: held", savesAsRead(b, r))
            assertEquals("$what: red", ScanPhase.FIX, heldLookOf(b, r))
        }
    }

    /**
     * A sheet saved to check with its roll or set still wrong, scanned again, isn't shown as scanned already: it's
     * held, red, to be put right in that copy's place, never saved beside it. Put right, it's scanned already.
     */
    @Test fun aSheetSavedToCheckIsHeldAgainWhenScannedAgain() {
        val toCheck = SheetEntity(id = 9, examId = 1, rollRead = "0?2", roll = "0?2", rollAlt = "1:07", setRead = "102", setCode = "102", marks = MarkCodec.encode(answers))
        val withIt = b.copy(sheets = listOf(first, toCheck))
        val again = SheetRead("0?2", "1:07", "102", "", answers)
        assertEquals(9L, withIt.alreadyScanned(again.roll, again.set, again.marks)?.id)
        assertFalse("its roll is still wrong", rollAndSetRight(withIt, toCheck))
        assertFalse(savesAsRead(withIt, again, earlier = 9))
        assertEquals(ScanPhase.FIX, heldLookOf(withIt, again, except = 9))
        assertTrue("put right", rollAndSetRight(withIt, toCheck.copy(roll = "002")))

        // a set still wrong under a right roll: red, though the copy has that roll
        val setToCheck = first.copy(id = 10, rollRead = "002", roll = "002", setRead = "1?2", setCode = "1?2", setAlt = "1:03")
        val withSet = b.copy(sheets = listOf(first, setToCheck))
        val setAgain = SheetRead("002", "", "1?2", "1:03", answers)
        assertFalse(rollAndSetRight(withSet, setToCheck))
        assertFalse(savesAsRead(withSet, setAgain, earlier = 10))
        assertEquals(ScanPhase.FIX, heldLookOf(withSet, setAgain, except = 10))
        assertNull("its own copy doesn't take the roll", withSet.rollTaken("002", except = 10))
    }

    /**
     * A roll number can be anything, not just the 001, 002… a class list made here counts up to: one read in full
     * is a student's, named from the list when it's on it, else by its number. An exam from a Lecturer.bd paper takes
     * only its own students' rolls, as that website does.
     */
    @Test fun anyRollReadInFullIsAStudents() {
        assertEquals("Rahim Uddin", b.student("001")?.name)
        assertEquals("Roll 075", b.student("075")?.name)
        assertNull("a digit not read", b.student("07?"))
        assertNull("too few digits", b.student("75"))
        val roll075 = first.copy(id = 8, rollRead = "075", roll = "075")
        val with075 = b.copy(sheets = listOf(first, roll075))
        assertNull("nothing to check", with075.idIssue(roll075))
        assertEquals("Roll 075", with075.nameOf(roll075))
        val lecturer = with075.copy(exam = exam.copy(remotePaperId = "paper-1"))
        assertTrue(lecturer.rollOk("001"))
        assertFalse("not on the paper's list", lecturer.rollOk("075"))
        assertEquals(IdIssue.ROLL_MISSING, lecturer.idIssue(roll075))
    }

    @Test fun anAnswerTheTeacherFixedReadsTheSameScannedAgain() {
        assertEquals(0, b.answersDiffer(answers, answers.toMutableList().also { it[4] = Mark(1, fixed = true) }))
        assertEquals(1, b.answersDiffer(answers, answers.toMutableList().also { it[0] = Mark(1) }))
    }

    @Test fun aRollPutRightIsStillTheSameSheet() {
        // read as 0?1, which the teacher made 001: the same sheet reads 0?1 again
        val putRight = first.copy(rollRead = "0?1", rollAlt = "1:05")
        assertEquals(7L, b.copy(sheets = listOf(putRight)).alreadyScanned("0?1", "101", answers)?.id)
    }

    @Test fun rollsAndSets() {
        assertTrue(b.rollOk("002"))
        assertTrue("not on the class list, but read in full", b.rollOk("009"))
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

    /** The codes columns with more than one bubble filled could make: every way of taking one digit in each. */
    @Test fun bubblesFilledInAColumnGiveTheCodesTheyCouldBe() {
        assertEquals(listOf("013", "023"), bubbleChoices("0?3", "1:12"))
        assertEquals("three filled", listOf("023", "053", "083"), bubbleChoices("0?3", "1:258"))
        assertEquals("two columns", listOf("413", "423", "513", "523"), bubbleChoices("??3", "0:45,1:12"))
        assertEquals("another column can't be read either", emptyList<String>(), bubbleChoices("??3", "1:12"))
        assertEquals(emptyList<String>(), bubbleChoices("003", ""))
        assertEquals(emptyList<String>(), bubbleChoices("0?3", "7:12"))
        assertEquals("not where the roll has its ?", emptyList<String>(), bubbleChoices("013", "1:12"))
        val all = "0123456789"
        assertEquals("every bubble in three columns: too many to help", emptyList<String>(), bubbleChoices("???", "0:$all,1:$all,2:$all"))
        assertEquals("Two bubbles are", filledWords("1:12"))
        assertEquals("More than one bubble is", filledWords("1:258"))
        assertEquals("More than one bubble is", filledWords("0:45,1:12"))
        assertEquals("013 or 023", orList(listOf("013", "023")))
        assertEquals("023, 053 or 083", orList(listOf("023", "053", "083")))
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
