package com.omrscanner.app

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.Gone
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
import com.omrscanner.app.ui.scan.Rescan
import com.omrscanner.app.ui.scan.ScanPhase
import com.omrscanner.app.ui.scan.ScanSound
import com.omrscanner.app.ui.scan.SheetRead
import com.omrscanner.app.ui.scan.bubbleChoices
import com.omrscanner.app.ui.scan.filledWords
import com.omrscanner.app.ui.scan.heldLookOf
import com.omrscanner.app.ui.scan.heldWay
import com.omrscanner.app.ui.scan.keepFixed
import com.omrscanner.app.ui.scan.orList
import com.omrscanner.app.ui.scan.rescanOf
import com.omrscanner.app.ui.scan.rollAndSetRight
import com.omrscanner.app.ui.scan.sameSheetText
import com.omrscanner.app.ui.scan.savesAsRead
import com.omrscanner.app.ui.scan.twinOf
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
        assertEquals(0, b.diff(answers, answers.toMutableList().also { it[4] = Mark(1, fixed = true) }).count)
        assertEquals(1, b.diff(answers, answers.toMutableList().also { it[0] = Mark(1) }).count)
    }

    private fun with(q: Int, m: Mark, marks: List<Mark> = answers) = marks.toMutableList().also { it[q] = m }

    /**
     * How a sheet reads against an earlier scan: a light mark seen on one scan only (blank on the other, or one of
     * two filled, or a rubbed-out mark taken the other way round) can be one paper read twice; one answer changed
     * into another can't. The earlier scan's answers: A, B, C, blank, B and D.
     */
    @Test fun aLightMarkReadOnceIsTheSamePaperAndAChangedAnswerIsAnother() {
        val more = b.diff(with(3, Mark(2)), answers)
        assertEquals(listOf(3), more.gained)
        assertTrue(more.samePaper)
        assertEquals(listOf(0), b.diff(with(0, Mark(Mark.BLANK)), answers).lost)
        assertEquals("the lighter of two taken as rubbed out", listOf(4), b.diff(with(4, Mark(1, erased = 3)), answers).faint)
        assertEquals("blank, then two filled", listOf(3), b.diff(with(3, Mark(Mark.DOUBLE, listOf(0, 2))), answers).faint)
        assertEquals("a rubbed-out mark and the answer, the other way round", listOf(0), b.diff(listOf(Mark(2, erased = 0)), listOf(Mark(0, erased = 2))).faint)
        val changed = b.diff(with(0, Mark(3)), answers)
        assertEquals(listOf(0), changed.changed)
        assertFalse("A then D: another paper", changed.samePaper)
        assertEquals("an answer that's neither of the two filled", listOf(4), b.diff(with(4, Mark(0)), answers).changed)
        assertEquals("rubbed out the same way, or not at all: the same", 0, b.diff(with(0, Mark(0, erased = 2)), answers).count)
        val many = b.diff(listOf(Mark(Mark.BLANK), Mark(Mark.BLANK), Mark(Mark.BLANK), Mark(3), Mark(Mark.DOUBLE, listOf(1, 3))), answers)
        assertEquals(listOf(0, 1, 2, 3), many.all)
        assertFalse("more than three, though none changed", many.samePaper)
    }

    /**
     * The same student's sheet scanned again with a light mark read on one scan only: the fuller reading wins,
     * without asking. Read now and missed before: it takes the earlier scan's place. Read before and missed now:
     * the earlier scan stays.
     */
    @Test fun theFullerReadingWinsWithoutAsking() {
        fun rescan(marks: List<Mark>, roll: String = "001", set: String = "101", bundle: ExamBundle = b) = rescanOf(bundle, SheetRead(roll, "", set, "", marks))
        assertEquals(Rescan.Replace(first, listOf(3)), rescan(with(3, Mark(2))))
        assertEquals(Rescan.Keep(first, listOf(0)), rescan(with(0, Mark(Mark.BLANK))))
        assertEquals("the same answers", Rescan.Keep(first, emptyList()), rescan(answers))
        assertNull("an answer changed", rescan(with(0, Mark(3))))
        assertNull("one read now, another missed", rescan(with(0, Mark(Mark.BLANK), with(3, Mark(2)))))
        assertNull("two filled read as one", rescan(with(4, Mark(1, erased = 3))))
        assertNull("another set", rescan(with(3, Mark(2)), set = "102"))
        assertNull("nobody's roll yet: a new sheet", rescan(with(3, Mark(2)), roll = "002"))
        assertNull("a digit not read", rescan(with(3, Mark(2)), roll = "0?1"))
        assertNull("its set still to put right", rescan(with(3, Mark(2)), bundle = b.copy(sheets = listOf(first.copy(setCode = "1?1")))))
        assertNull("without a roll: two good students' sheets can look like this", rescan(with(3, Mark(2)), roll = "", bundle = b.copy(exam = exam.copy(rollDigits = 0))))
        val blankFirst = first.copy(marks = MarkCodec.encode(listOf(Mark(Mark.BLANK), Mark(Mark.BLANK), Mark(Mark.BLANK), Mark(Mark.BLANK), Mark(Mark.DOUBLE, listOf(1, 3)))))
        assertNull("more than three read now", rescan(listOf(Mark(0), Mark(1), Mark(2), Mark(3), Mark(Mark.DOUBLE, listOf(1, 3))), bundle = b.copy(sheets = listOf(blankFirst))))

        // on an exam whose teacher chooses between two answers, one still to choose holds the sheet; one chosen stays as chosen
        val choosing = b.copy(exam = exam.copy(doubleRule = "review"))
        assertNull(rescan(with(3, Mark(2)), bundle = choosing))
        val chose = first.copy(marks = MarkCodec.encode(with(4, Mark(1, fixed = true))))
        val chosen = choosing.copy(sheets = listOf(chose))
        assertEquals(Rescan.Replace(chose, listOf(3)), rescan(with(3, Mark(2)), bundle = chosen))
        assertEquals("the teacher's answer stays", Mark(1, fixed = true), keepFixed(with(3, Mark(2)), chosen.marks(chose))[4])
        assertEquals(Mark(2), keepFixed(with(3, Mark(2)), chosen.marks(chose))[3])
    }

    @Test fun theCardSaysWhichQuestionsReadDifferently() {
        assertEquals("Scanned again: Q4 read this time", Rescan.Replace(first, listOf(3)).note())
        assertEquals("Scanned again: Q1, Q4 and Q5 read this time", Rescan.Replace(first, listOf(0, 3, 4)).note())
        assertEquals("Q1 wasn't seen this time; the earlier scan has it", Rescan.Keep(first, listOf(0)).note())
        assertEquals("Q1 and Q3 weren't seen this time; the earlier scan has them", Rescan.Keep(first, listOf(0, 2)).note())
        assertNull(Rescan.Keep(first, emptyList()).note())
    }

    /**
     * Two good students with one roll differ in only a couple of answers, but letter for letter: two papers, red,
     * whose is which by the name written on them. A light mark read on one scan only is the same paper, violet.
     */
    @Test fun twoGoodStudentsWithOneRollAreTwoPapers() {
        val labels = listOf("A", "B", "C", "D")
        val other = with(1, Mark(0), with(0, Mark(3)))
        assertEquals(ScanPhase.FIX, heldLookOf(b, SheetRead("001", "", "101", "", other)))
        assertEquals(
            "Q1 is D here and A on that scan, and one more answer differs: two students have this roll filled in. Check the name written on this one.",
            sameSheetText(b.diff(other, answers), other, answers, labels, roll = true),
        )
        val light = with(4, Mark(1, erased = 3), with(3, Mark(2)))
        assertEquals(ScanPhase.AGAIN, heldLookOf(b, SheetRead("001", "", "101", "", light)))
        assertEquals("Q4 and Q5 read differently: most likely the same sheet.", sameSheetText(b.diff(light, answers), light, answers, labels, roll = true))
        assertEquals("The same answers: it's the same sheet, scanned again.", sameSheetText(b.diff(answers, answers), answers, answers, labels, roll = true))
        val twoFilled = with(4, Mark(0))
        assertEquals("Q5 is A here and both B and D on that scan: another student's sheet.", sameSheetText(b.diff(twoFilled, answers), twoFilled, answers, labels, roll = false))
    }

    /**
     * Two papers with one roll, and the one in hand is that student's: it takes the roll, and the sheet saved before
     * gives it up (ExamRepository.takeRoll), its roll unread. That sheet is listed to check, isn't sent, and its
     * result under the roll comes off the website; the roll is the new sheet's alone.
     */
    @Test fun aSheetThatGaveUpItsRollIsListedToCheck() {
        val gaveUp = first.copy(roll = "???", sentRoll = "001", sentSet = "101", sentScannedAt = 5L)
        val theirs = first.copy(id = 8)
        val py = b.copy(exam = exam.copy(pyExamCode = "PHY-1"), sheets = listOf(gaveUp, theirs))
        assertEquals(IdIssue.ROLL_MISSING, py.idIssue(gaveUp))
        assertTrue(py.needsCheck(gaveUp))
        assertNull("not sent until it has its own roll", py.resultRow(gaveUp))
        assertEquals(listOf(Gone("101", "001", 5L, sheetId = 7)), py.gone)
        assertNull("the roll is the new sheet's alone", py.idIssue(theirs))
        assertEquals(8L, py.rollTaken("001")?.id)
        assertNull("an unread roll is no other sheet's", py.rollTaken("???"))
    }

    /** On an exam without a roll, a sheet with nearly the answers of one saved before is asked about, not saved twice. */
    @Test fun aNearMatchWithoutARollIsAskedAbout() {
        val noRoll = b.copy(exam = exam.copy(rollDigits = 0), sheets = listOf(first.copy(rollRead = "", roll = "")))
        fun twin(marks: List<Mark>, set: String = "101") = twinOf(noRoll, SheetRead("", "", set, "", marks))
        assertEquals("a light mark read this time", 7L, twin(with(3, Mark(2)))?.id)
        assertEquals("one missed this time", 7L, twin(with(0, Mark(Mark.BLANK)))?.id)
        assertNull("an answer changed: another student's", twin(with(0, Mark(3))))
        assertNull("exactly the same: known before this", twin(answers))
        assertNull("another set", twin(with(3, Mark(2)), set = "102"))
        assertNull("with a roll, it's asked by the roll", twinOf(b, SheetRead("001", "", "101", "", with(3, Mark(2)))))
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
