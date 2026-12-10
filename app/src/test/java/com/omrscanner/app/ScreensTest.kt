package com.omrscanner.app

import android.util.Size
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.resources.Density
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.ResultSheet
import com.omrscanner.app.data.ResultSheetPdf
import com.omrscanner.app.data.StudentLines
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.MarkCodec
import com.omrscanner.app.omr.NO_SET
import com.omrscanner.app.omr.SheetPdf
import com.omrscanner.app.omr.layout
import com.omrscanner.app.data.pythagoras.ResultSync
import com.omrscanner.app.ui.exams.AnalysisContent
import com.omrscanner.app.ui.exams.AnswerKeyContent
import com.omrscanner.app.ui.exams.ExamContent
import com.omrscanner.app.ui.exams.ExamSettingsContent
import com.omrscanner.app.ui.exams.ExamsContent
import com.omrscanner.app.ui.exams.MakeExamContent
import com.omrscanner.app.ui.exams.NewExamContent
import com.omrscanner.app.ui.exams.PrintContent
import com.omrscanner.app.ui.exams.PythagorasContent
import com.omrscanner.app.ui.exams.ResultSheetContent
import com.omrscanner.app.ui.exams.ReviewContent
import com.omrscanner.app.ui.exams.StudentsContent
import com.omrscanner.app.ui.scan.Badge
import com.omrscanner.app.ui.scan.FrameLook
import com.omrscanner.app.ui.scan.KEY_SCANNED
import com.omrscanner.app.ui.scan.KeyCard
import com.omrscanner.app.ui.scan.keyCount
import com.omrscanner.app.ui.scan.keyFromRead
import com.omrscanner.app.ui.scan.Rescan
import com.omrscanner.app.ui.scan.ScanOverlay
import com.omrscanner.app.ui.scan.ScanPhase
import com.omrscanner.app.ui.scan.ScanPulse
import com.omrscanner.app.ui.scan.ScanResultUi
import com.omrscanner.app.ui.scan.SheetCheckPanel
import com.omrscanner.app.ui.scan.SheetRead
import com.omrscanner.app.ui.scan.bracketsOnSheet
import com.omrscanner.app.ui.scan.drawScanFrame
import com.omrscanner.app.ui.scan.frameToScreen
import com.omrscanner.app.ui.scan.guideOnScreen
import com.omrscanner.app.ui.scan.squareSide
import com.omrscanner.app.ui.scan.unitsAt
import com.omrscanner.app.ui.settings.SettingsContent
import com.omrscanner.app.ui.settings.SettingsState
import com.omrscanner.app.ui.theme.OmrTheme
import org.junit.Rule
import org.junit.Test

/**
 * Every screen drawn with sample exams on a small phone (360 × 800 dp), so the design can be looked at
 * without one, and so a screen that can't be drawn fails here. `gradlew recordPaparazziDebug` writes the
 * pictures to app/src/test/snapshots/images; a plain test run puts them under app/build/reports/paparazzi.
 */
class ScreensTest {
    private val phone = DeviceConfig.PIXEL_5.copy(screenWidth = 1080, screenHeight = 2400, xdpi = 480, ydpi = 480, density = Density.XXHIGH, softButtons = false)

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = phone,
        theme = "android:Theme.Material.Light.NoActionBar",
        maxPercentDifference = 0.5,
    )

    private fun shot(name: String, content: @Composable () -> Unit) = paparazzi.snapshot(name) { OmrTheme { content() } }

    private val physics = Samples.bundle(1, "Physics · Chapter 3 test", 28, listOf("101", "102", "103", "104"), keyed = true, scanned = 18, remote = "p1", problems = true, uploaded = 10)
    private val chemistry = Samples.bundle(2, "Chemistry weekly MCQ", 28, listOf("101"), keyed = false, scanned = 0)
    private val biology = Samples.bundle(3, "Biology model test", 24, listOf("101", "102"), keyed = true, scanned = 0, bangla = true)
    private val math = Samples.bundle(4, "Higher Math quiz", 20, listOf("101"), keyed = true, scanned = 20)
    private val weekly = Samples.bundle(5, "Physics weekly test", 26, listOf("001", "002", "003"), keyed = true, scanned = 20, pythagoras = "PHY-W12", uploaded = 12, marksWrong = 0.25)
    private val openClass = Samples.bundle(6, "Model test · Chemistry", 0, listOf("001", "002"), keyed = true, scanned = 8, pythagoras = "CHEM-M3")
    private val weeklyAllSent = Samples.bundle(9, "Physics weekly test", 26, listOf("001", "002", "003"), keyed = true, scanned = 20, pythagoras = "PHY-W12", uploaded = 20, marksWrong = 0.25)
    private val none: () -> Unit = {}

    @Test fun home() = shot("1-home") { ExamsContent(listOf(weekly, physics, chemistry, biology, math), {}, none, none) }

    @Test fun homeEmpty() = shot("1-home-empty") { ExamsContent(emptyList(), {}, none, none) }

    @Composable
    private fun MakeExam(classes: List<StudentLines.ClassList> = emptyList()) = MakeExamContent(
        school = "Dhaka Ideal School", onBack = none, onCreate = { _, _, _, _, _, _, _ -> },
        preview = { SheetPdf.preview(it, 500).asImageBitmap() }, classes = classes,
    )

    /** The class lists of exams made before, newest first, as a new exam offers them. */
    private val classes = StudentLines.classLists(
        listOf(
            physics.copy(exam = physics.exam.copy(className = "Class 10", createdAt = 3)),
            biology.copy(exam = biology.exam.copy(className = "Class 9", createdAt = 2)),
            math.copy(exam = math.exam.copy(className = "Class 8", createdAt = 1)),
        ),
    )

    /** First, where the exam comes from. */
    @Test fun newExam() = shot("2-new-exam") { NewExamContent(signedIn = true, onBack = none, onPythagoras = none, onHere = none, onLecturer = none) }

    @Test fun makeExam() = shot("2-make-exam") { MakeExam() }

    /** The whole form on one tall picture, down to the sheet it makes. */
    @Test fun makeExamWhole() {
        paparazzi.unsafeUpdateConfig(deviceConfig = phone.copy(screenHeight = 4800))
        shot("2-make-exam-whole") { MakeExam() }
    }

    /** With exams made before: their classes are offered, so one can take this exam too, rolls, names and all. */
    @Test fun makeExamForAClass() {
        paparazzi.unsafeUpdateConfig(deviceConfig = phone.copy(screenHeight = 4800))
        shot("2-make-exam-classes") { MakeExam(classes) }
    }

    @Test fun fromPythagoras() = shot("2-from-pythagoras") {
        PythagorasContent("pythagoras.bd", "", "", false, null, {}, {}, {}, none, none, none)
    }

    @Test fun fromPythagorasRefused() = shot("2-from-pythagoras-refused") {
        PythagorasContent("pythagoras.bd", "PHY-W12", "9f3a71c2b8e4", false, "Wrong token for exam PHY-W12. Copy it again from the Sync QR card.", {}, {}, {}, none, none, none)
    }

    @Test fun examFromPythagoras() = shot("3-exam-pythagoras") { ExamContent(weekly, false, false, none, none, none, none, none, {}, none, none, none, none) }

    /** Results go to the website by themselves; without internet they wait, and say so. */
    @Test fun examFromPythagorasOffline() = shot("3-exam-pythagoras-offline") {
        ExamContent(
            weekly, false, false, none, none, none, none, none, {}, none, none, none, none,
            sending = ResultSync.State.Waiting(8, "Can't reach pythagoras.bd. Check the internet connection and the website address."),
        )
    }

    @Test fun examFromPythagorasAllSent() = shot("3-exam-pythagoras-sent") {
        ExamContent(weeklyAllSent, false, false, none, none, none, none, none, {}, none, none, none, none)
    }

    /** All on the website, but students can't see them yet: step 5 offers to publish. */
    @Test fun examFromPythagorasNotPublished() = shot("3-exam-pythagoras-not-published") {
        ExamContent(weeklyAllSent.copy(exam = weeklyAllSent.exam.copy(pyPublishAt = 0L)), false, false, none, none, none, none, none, {}, none, none, none, none)
    }

    @Test fun examFromPythagorasPublished() = shot("3-exam-pythagoras-published") {
        ExamContent(weeklyAllSent.copy(exam = weeklyAllSent.exam.copy(pyPublishAt = 1_000L)), false, false, none, none, none, none, none, {}, none, none, none, none)
    }

    @Test fun examWithoutClassList() = shot("3-exam-no-class-list") { ExamContent(openClass, false, false, none, none, none, none, none, {}, none, none, none, none) }

    @Test fun examWithResults() = shot("3-exam") { ExamContent(physics, true, false, none, none, none, none, none, {}, none, none, none, none) }

    /** The results by position, down to the last sheet: the two to check first, then the highest marks, each with its place and a bar. */
    @Test fun examResultsByPosition() {
        paparazzi.unsafeUpdateConfig(deviceConfig = phone.copy(screenHeight = 5600))
        shot("3-exam-by-position") { ExamContent(physics, true, false, none, none, none, none, none, {}, none, none, none, none, byPosition = true) }
    }

    @Test fun examWithoutKey() = shot("3-exam-no-key") { ExamContent(chemistry, false, false, none, none, none, none, none, {}, none, none, none, none) }

    @Test fun examReady() = shot("3-exam-ready") { ExamContent(biology, false, false, none, none, none, none, none, {}, none, none, none, none) }

    @Test fun answerKey() = shot("4-answer-key") {
        val key = IntArray(30) { if (it < 12) (it * 7 + 3) % 4 else -1 }
        AnswerKeyContent(physics, "102", key, isDone = { it == "101" }, bankAvailable = false, doneLabel = "Done", onBack = none, onSelect = {}, onAnswer = { _, _ -> }, onAddSet = none, onBank = none, onDone = none)
    }

    @Test fun omrSheets() = shot("5-omr-sheets") {
        PrintContent(biology, SheetPdf.preview(biology.exam.layout(), 700).asImageBitmap(), none, {}, none, none)
    }

    @Test fun scanLooking() = shot("6-scan-looking") {
        ScanOverlay("Physics · Chapter 3 test", "18 of 28 scanned", "Fit the whole sheet in the frame", ScanPhase.LOOKING, null, Size(1080, 1920), null, false, none, none) { Camera() }
    }

    /** All four corner squares found: the corners on them, the outline half traced as the sheet is held still. */
    @Test fun scanFound() = shot("6-scan-found") {
        ScanOverlay(
            "Physics · Chapter 3 test", "18 of 28 scanned", "Hold still…", ScanPhase.FOUND, found, Size(1080, 1920),
            null, true, none, none, guide = foundAspect, progress = 0.5f,
        ) { Camera(found) }
    }

    @Test fun scanTooSteep() = shot("6-scan-problem") {
        ScanOverlay(
            "Physics · Chapter 3 test", "18 of 28 scanned", "Hold the phone flatter", ScanPhase.PROBLEM, found, Size(1080, 1920),
            null, true, none, none, guide = foundAspect,
        ) { Camera(found) }
    }

    /** Read and saved: the check on the sheet, the card below. */
    @Test fun scanRead() = shot("6-scan-read") {
        ScanOverlay(
            "Physics · Chapter 3 test", "19 of 28 scanned", "Done! Put the next sheet", ScanPhase.READ, found, Size(1080, 1920),
            ScanResultUi("Nusrat Jahan", "Roll 004 · Set 104", "26/30", null), true, none, none,
            guide = foundAspect, pulse = ScanPulse(1, ScanPulse.Kind.SAVED),
        ) { Camera(found) }
    }

    @Test fun sheetToCheck() = shot("7-sheet-check") {
        val s = physics.sheets[3]
        ReviewContent(physics, s, physics.marks(s), "Sheet 18 of 18", none, none, none, none, none, none, { _, _ -> }, none, none, none)
    }

    @Test fun sheetFine() = shot("7-sheet") {
        val s = physics.sheets[0]
        ReviewContent(physics, s, physics.marks(s), "Sheet 1 of 18", none, none, none, none, none, none, { _, _ -> }, none, none, none)
    }

    /** A sheet whose roll was another student's (they took it on the scanner): listed to check, to be given its own by the name written on it. */
    @Test fun sheetGaveUpItsRoll() = shot("7-sheet-roll-given-up") {
        val s = physics.sheets[3].copy(id = 950, rollRead = physics.sheets[0].roll, roll = "???", rollAlt = "")
        val b = physics.copy(sheets = physics.sheets + s)
        ReviewContent(b, s, b.marks(s), "Sheet 19 of 19", none, none, none, none, none, none, { _, _ -> }, none, none, none)
    }

    @Test fun sheetWithDeductions() = shot("7-sheet-pythagoras") {
        val s = weekly.sheets[2]
        ReviewContent(weekly, s, weekly.marks(s), "Sheet 3 of 20", none, none, none, none, none, none, { _, _ -> }, none, none, none)
    }

    // ── scanning before the answer key is in ────────────────

    private val waiting = Samples.bundle(7, "Chemistry class test", 28, listOf("101", "102"), keyed = false, scanned = 9)
    private val pyWaiting = Samples.bundle(8, "Exam PHY-W13", 0, listOf("001", "002"), keyed = false, scanned = 6, pythagoras = "PHY-W13")

    /** Sheets scanned first: kept, each saying it waits for the key; the key step and a banner say what marks them. */
    @Test fun examWaitingForTheKey() = shot("3-exam-waiting-for-key") { ExamContent(waiting, false, false, none, none, none, none, none, {}, none, none, none, none) }

    /** A Pythagoras exam started without its answers (no internet): it gets them from the website later. */
    @Test fun pythagorasExamWaitingForItsAnswers() = shot("3-exam-pythagoras-waiting") {
        ExamContent(pyWaiting, false, false, none, none, none, none, none, {}, none, none, none, none)
    }

    @Test fun answerKeyWithSheetsWaiting() = shot("4-answer-key-waiting") {
        AnswerKeyContent(
            waiting, "101", KeyCodec.blank(30), isDone = { false }, bankAvailable = false, doneLabel = "Done", onBack = none, onSelect = {},
            onAnswer = { _, _ -> }, onAddSet = none, onBank = none, onDone = none, pythagoras = "Get the answers from Pythagoras",
        )
    }

    /** All of it: on an exam made on the phone, getting the answers from elsewhere comes after the questions. */
    @Test fun answerKeyWhole() {
        paparazzi.unsafeUpdateConfig(deviceConfig = phone.copy(screenHeight = 8400))
        shot("4-answer-key-whole") {
            AnswerKeyContent(
                waiting, "101", KeyCodec.blank(30), isDone = { false }, bankAvailable = true, doneLabel = "Done", onBack = none, onSelect = {},
                onAnswer = { _, _ -> }, onAddSet = none, onBank = none, onDone = none, pythagoras = "Get the answers from Pythagoras", onScanKey = none,
            )
        }
    }

    /** An exam made here, its four sets without answers yet. */
    private val unkeyed = Samples.bundle(7, "Physics · Chapter 4 test", 28, listOf("101", "102", "103", "104"), keyed = false, scanned = 0)

    /** The right answers, as a key sheet has them filled in. */
    private val rightAnswers = List(30) { q -> Mark((q * 7 + 3) % 4) }

    /** A key sheet with question 7 left empty and 12 filled twice. */
    private val keySheet = rightAnswers.mapIndexed { q, m -> when (q) { 6 -> Mark(Mark.BLANK); 11 -> Mark(Mark.DOUBLE, listOf(1, 2)); else -> m } }

    /** Set 102's key read from a sheet: the two questions it couldn't read are marked, to tap in. */
    @Test fun answerKeyScanned() = shot("4-answer-key-scanned") {
        val key = keyFromRead(unkeyed, SheetRead("???", "", "102", "", keySheet)).answers
        val b = unkeyed.copy(keyRows = unkeyed.keyRows.map { if (it.setCode == "102") it.copy(answers = KeyCodec.encode(key), source = KEY_SCANNED) else it })
        AnswerKeyContent(
            b, "102", key, isDone = { false }, bankAvailable = false, doneLabel = "Done", onBack = none, onSelect = {},
            onAnswer = { _, _ -> }, onAddSet = none, onBank = none, onDone = none, onScanKey = none,
        )
    }

    /** A sheet filled in with the right answers, read as [exam]'s key with the set code [set] as read. */
    @Composable
    private fun KeyHeld(exam: ExamBundle, set: String, marks: List<Mark> = keySheet) {
        val read = keyFromRead(exam, SheetRead("???", "", set, "", marks))
        ScanOverlay(
            "Scan the answer key", keyCount(exam), "Check the key below", ScanPhase.FOUND, found, Size(1080, 1920), null, true, none, none,
            guide = foundAspect, check = { KeyCard(exam, read, read.set, {}, none, none) },
        ) { Camera(found) }
    }

    /** Set 102's key sheet read: two questions to tap in after. */
    @Test fun scanKey() = shot("6-scan-key") { KeyHeld(unkeyed, "102") }

    /** A key sheet whose set code wasn't read in full: which set is it? */
    @Test fun scanKeyWhichSet() = shot("6-scan-key-which-set") { KeyHeld(unkeyed, "1?2") }

    /** A set the exam doesn't have yet: it's added with these answers. */
    @Test fun scanKeyNewSet() = shot("6-scan-key-new-set") { KeyHeld(unkeyed, "105", rightAnswers) }

    /** A set with answers already: these take their place. */
    @Test fun scanKeyReplace() = shot("6-scan-key-replace") { KeyHeld(physics, "103", physics.key("103")!!.map { Mark(it) }) }

    @Test fun fromPythagorasOffline() = shot("2-from-pythagoras-offline") {
        PythagorasContent(
            "pythagoras.bd", "PHY-W13", "9f3a71c2b8e4", false, "Can't reach pythagoras.bd. Check the internet connection and the website address.",
            {}, {}, {}, none, none, none,
            later = com.omrscanner.app.ui.exams.LaterForm("30", "4", false, null, {}, {}, {}, none),
        )
    }

    @Test fun answersFromPythagorasIntoAnExam() = shot("2-answers-from-pythagoras") {
        PythagorasContent("pythagoras.bd", "", "", false, null, {}, {}, {}, none, none, none, into = "Chemistry class test")
    }

    @Test fun scanSavedBeforeTheKey() = shot("6-scan-saved") {
        ScanOverlay(
            "Chemistry class test", "10 of 28 scanned · no answer key yet", "Done! Put the next sheet", ScanPhase.READ, found, Size(1080, 1920),
            ScanResultUi("Nusrat Jahan", "Roll 004 · Set 102", "Saved", null, waiting = true), true, none, none, guide = foundAspect,
        ) { Camera(found) }
    }

    @Test fun analysis() = shot("8-analysis") { AnalysisContent(math, none) }

    private val results = Samples.bundle(10, "Physics weekly test", 26, listOf("001", "002", "003"), keyed = true, scanned = 26, pythagoras = "PHY-W12", marksWrong = 0.25, doubles = true)
    private val bigClass = Samples.bundle(11, "Physics weekly test", 70, listOf("001", "002", "003"), keyed = true, scanned = 66, pythagoras = "PHY-W12", marksWrong = 0.25, doubles = true).let { b ->
        // a roll read only in part (still on the sheet, last by roll), and a set code not read (off it until checked)
        b.copy(sheets = b.sheets.mapIndexed { i, s -> when (i) { 3 -> s.copy(rollRead = "0?4", roll = "0?4"); 7 -> s.copy(setRead = "1?3", setCode = "1?3"); else -> s } })
    }

    @Composable
    private fun Results(b: ExamBundle, byPosition: Boolean) {
        val sheet = ResultSheet.of(b, byPosition, ResultSheet.HEADING, "8 Dec 2026")
        ResultSheetContent(b, sheet, byPosition, { remember(it) { ResultSheetPdf.preview(sheet, 1000, it).asImageBitmap() } }, none, {}, {}, none, none, none, none)
    }

    /** The result sheet of a class that fits one page, by roll. */
    @Test fun resultSheet() = shot("8-result-sheet") { Results(results, byPosition = false) }

    /** A big class over three pages, by position: two sheets need a look, and one's set code matches no key. */
    @Test fun resultSheetLong() = shot("8-result-sheet-long") { Results(bigClass, byPosition = true) }

    @Test fun examSettings() = shot("9-exam-settings") { ExamSettingsContent(physics, none, {}, none, none) }

    /** A class typed with the school's own rolls. */
    private val schoolRolls = listOf(
        "Rahim Uddin", "Fatema Akter", "Tanvir Hasan", "Nusrat Jahan", "Sakib Hossain", "Maliha Rahman", "Arif Chowdhury", "Sumaiya Islam", "Imran Kabir",
    ).withIndex().joinToString("\n") { (i, name) -> "${101 + i} $name" }

    /** The class list, with the school's own rolls: the line under it says what it read. */
    @Test fun students() = shot("9-students") { StudentsContent(chemistry, classes, none, {}, {}, {}, start = schoolRolls) }

    /** A roll longer than the sheet's: it says so, and offers the sheet a longer roll while nothing is scanned. */
    @Test fun studentsRollTooLong() = shot("9-students-roll-too-long") {
        StudentsContent(chemistry, classes, none, {}, {}, {}, start = schoolRolls.replace("108 ", "1008 "))
    }

    @Test fun settingsSignedOut() = shot("9-settings") {
        SettingsContent(
            SettingsState(false, "", "https://lecturer-nine.vercel.app", "https://pythagoras.bd", "Dhaka Ideal School", true, 25, 55, "", "1.8.0"), false,
            none, { _, _, _ -> }, none, {}, {}, {}, {}, {}, {}, {},
        )
    }

    @Test fun settingsSignedIn() = shot("9-settings-signed-in") {
        SettingsContent(
            SettingsState(true, "Tanvir Ahmed", "https://lecturer-nine.vercel.app", "https://pythagoras.bd", "Dhaka Ideal School", true, 25, 55, "", "1.8.0"), false,
            none, { _, _, _ -> }, none, {}, {}, {}, {}, {}, {}, {},
        )
    }

    // ── a sheet checked before it's saved ───────────────────

    /** Set 103's answers with questions 3 and 8 wrong and 12 left blank. */
    private val read103 = physics.key("103")!!.mapIndexed { q, k -> when (q) { 2, 7 -> Mark((k + 1) % 4); 11 -> Mark(Mark.BLANK); else -> Mark(k) } }

    /** A sheet held for the teacher: red ([ScanPhase.FIX]), something on it to put right; violet ([ScanPhase.AGAIN]), scanned already. */
    @Composable
    private fun Held(
        read: SheetRead, roll: String, set: String, turn: Int = 0, look: ScanPhase = ScanPhase.FIX, exam: ExamBundle = physics,
        picks: Map<Int, Int> = emptyMap(), earlier: SheetEntity? = null, pulse: ScanPulse? = null, twin: SheetEntity? = null,
    ) = (if (turn == 0) found else foundSideways).let { squares ->
        ScanOverlay(
            "Physics · Chapter 3 test", "18 of 28 scanned", if (look == ScanPhase.AGAIN) "Scanned already · choose below" else "Fix this sheet below",
            look, squares, Size(1080, 1920), null, true, none, none, guide = foundAspect, turn = turn, pulse = pulse,
            check = { SheetCheckPanel(exam, read, roll, set, {}, {}, none, {}, none, none, look = look, picks = picks, earlier = earlier, twin = twin) },
        ) { Camera(squares) }
    }

    /** Two bubbles filled in the roll: the two rolls they make are offered first, then the students not scanned yet. */
    @Test fun scanCheckRoll() = shot("6-scan-check-roll") { Held(SheetRead("02?", "2:13", "103", "", read103), "", "103") }

    /** The moment that sheet is read: the screen goes red and a cross is drawn on the sheet, over the panel too, then fades. */
    @Test fun scanCheckCross() = shot("6-scan-check-cross") {
        Held(SheetRead("02?", "2:13", "103", "", read103), "", "103", pulse = ScanPulse(1, ScanPulse.Kind.FIX))
    }

    /**
     * The same sheet, saved earlier to check with its roll still wrong, scanned again: red, the panel open to put it
     * right in that copy's place.
     */
    @Test fun scanCheckSavedBefore() = shot("6-scan-check-saved-before") {
        val copy = physics.sheets[2].copy(id = 900, rollRead = "02?", roll = "02?", rollAlt = "2:13", setRead = "103", setCode = "103", marks = MarkCodec.encode(read103))
        Held(SheetRead("02?", "2:13", "103", "", read103), "", "103", exam = physics.copy(sheets = physics.sheets + copy), earlier = copy)
    }

    /** As the roll is typed: whose it is. */
    @Test fun scanCheckRollTyped() = shot("6-scan-check-roll-typed") { Held(SheetRead("02?", "2:13", "103", "", read103), "023", "103") }

    /**
     * Another sheet has this roll, and two light marks read differently (one missed this time, one of two filled
     * read as one): the same paper, violet, so replacing that scan comes first.
     */
    @Test fun scanCheckSameRoll() = shot("6-scan-check-same-roll") {
        val earlier = physics.sheets[4]
        val again = physics.marks(earlier).toMutableList().also { it[5] = Mark(Mark.BLANK); it[9] = Mark(Mark.DOUBLE, listOf(it[9].v, (it[9].v + 1).mod(4)).sorted()) }
        Held(SheetRead(earlier.roll, "", earlier.setCode, "", again), earlier.roll, earlier.setCode, look = ScanPhase.AGAIN)
    }

    /**
     * The same roll, but answers changed letter for letter: two papers. Changing this one's roll comes first, then
     * giving it the roll (the other sheet goes to check), and replacing that scan is the smallest choice. Never "check later".
     */
    @Test fun scanCheckSameRollOtherStudent() = shot("6-scan-check-same-roll-other") {
        val earlier = physics.sheets[4]
        val other = physics.marks(earlier).mapIndexed { i, m -> if (i % 3 == 0 && m.v >= 0) Mark((m.v + 1) % 4) else m }
        Held(SheetRead(earlier.roll, "", earlier.setCode, "", other), earlier.roll, earlier.setCode)
    }

    /**
     * On an exam without a roll, a sheet with nearly the answers of one saved before (Q12 read this time): violet,
     * asked about rather than saved twice.
     */
    @Test fun scanCheckLikeASheet() = shot("6-scan-check-like-a-sheet") {
        val twin = physics.sheets[4].copy(id = 901, rollRead = "", roll = "", setRead = "103", setCode = "103", marks = MarkCodec.encode(read103))
        val noRoll = physics.copy(exam = physics.exam.copy(rollDigits = 0), sheets = physics.sheets + twin)
        val again = read103.toMutableList().also { it[11] = Mark(physics.key("103")!![11]) }
        Held(SheetRead("", "", "103", "", again), "", "103", look = ScanPhase.AGAIN, exam = noRoll, twin = twin)
    }

    /** The same student's sheet scanned again, a light mark read this time that the first scan missed: it took that scan's place by itself. */
    @Test fun scanAgainReadMore() = shot("6-scan-again-read-more") {
        ScanOverlay(
            "Physics · Chapter 3 test", "19 of 28 scanned", "Done! Put the next sheet", ScanPhase.READ, found, Size(1080, 1920),
            ScanResultUi("Nusrat Jahan", "Roll 004 · Set 104", "27/30", null, note = Rescan.Replace(physics.sheets[0], listOf(11)).note()), true, none, none,
            guide = foundAspect, pulse = ScanPulse(1, ScanPulse.Kind.SAVED),
        ) { Camera(found) }
    }

    /** Scanned again, with a mark the first scan read missed this time: the earlier scan stays, not saved again. */
    @Test fun scanAgainReadLess() = shot("6-scan-again-read-less") {
        ScanOverlay(
            "Physics · Chapter 3 test", "18 of 28 scanned", "Scanned already · put the next sheet", ScanPhase.AGAIN, found, Size(1080, 1920),
            ScanResultUi(
                "Nusrat Jahan", "Roll 004 · Set 104", "26/30", "Scanned already · not saved again",
                note = Rescan.Keep(physics.sheets[0], listOf(11)).note(), action = "It's another student's",
            ),
            true, none, none, guide = foundAspect, pulse = ScanPulse(1, ScanPulse.Kind.AGAIN),
        ) { Camera(found) }
    }

    /** The set code couldn't be read: the sets it could be, with the marks each would give. */
    @Test fun scanCheckSet() = shot("6-scan-check-set") { Held(SheetRead("021", "", "1?3", "", read103), "021", "") }

    /** On an exam whose teacher chooses on each sheet, two questions with two answers filled: which counts, one chosen so far. */
    @Test fun scanCheckTwoAnswers() = shot("6-scan-check-two-answers") {
        val choosing = physics.copy(exam = physics.exam.copy(doubleRule = "review"))
        val two = read103.toMutableList().also { it[4] = Mark(Mark.DOUBLE, listOf(0, 2)); it[16] = Mark(Mark.DOUBLE, listOf(1, 3)) }
        Held(SheetRead("021", "", "103", "", two), "021", "103", exam = choosing, picks = mapOf(4 to 2))
    }

    /** The same sheet shown again: violet, not saved again. */
    @Test fun scanAlreadyScanned() = shot("6-scan-already") {
        ScanOverlay(
            "Physics · Chapter 3 test", "18 of 28 scanned", "Scanned already · put the next sheet", ScanPhase.AGAIN, found, Size(1080, 1920),
            ScanResultUi("Nusrat Jahan", "Roll 004 · Set 104", "26/30", "Scanned already · not saved again", action = "It's another student's"), true, none, none,
            guide = foundAspect, pulse = ScanPulse(1, ScanPulse.Kind.AGAIN),
        ) { Camera(found) }
    }

    /** The phone held sideways: the words and buttons turn to read upright, the shutter down the side. */
    @Test fun scanSideways() = shot("6-scan-sideways") {
        ScanOverlay(
            "Physics · Chapter 3 test", "19 of 28 scanned", "Done! Put the next sheet", ScanPhase.READ, foundSideways, Size(1080, 1920),
            ScanResultUi("Nusrat Jahan", "Roll 004 · Set 104", "26/30", null), true, none, none, guide = foundAspect, turn = 270,
            pulse = ScanPulse(1, ScanPulse.Kind.SAVED),
        ) { Camera(foundSideways) }
    }

    @Test fun scanSidewaysLooking() = shot("6-scan-sideways-looking") {
        ScanOverlay("Physics · Chapter 3 test", "18 of 28 scanned", "Fit the whole sheet in the frame", ScanPhase.LOOKING, null, Size(1080, 1920), null, false, none, none, turn = 90) { Camera() }
    }

    @Test fun scanSidewaysCheck() = shot("6-scan-sideways-check") { Held(SheetRead("021", "", "1?3", "", read103), "021", "", turn = 270) }

    // ── the frame over the camera ───────────────────────────

    /**
     * The frame at six moments, as the scan screen draws them: looking, landing on a sheet's corner squares, held
     * still (the outline tracing itself), read and saved (the tick drawing itself), too steep (mid-shake), and held
     * with something to put right (the cross).
     * A screen test shows only a first frame; these are the moments in between.
     */
    @Test fun scanFrameMoments() = shot("6-scan-frame-moments") {
        Column(Modifier.fillMaxSize().background(Color(0xFF1B1B19))) {
            for (row in 0 until 3) Row(Modifier.weight(1f).fillMaxWidth()) {
                for (col in 0 until 2) Moment(row * 2 + col, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }

    private val moments = listOf("Looking", "Found: corners lock on", "Hold still: 60%", "Read: saved", "Too steep: a shake", "To put right: red")

    /** Moment [n] of [scanFrameMoments], drawn for a screen twice the panel's size and shrunk to fit. */
    @Composable
    private fun Moment(n: Int, modifier: Modifier) = Box(modifier.padding(3.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFF34332F))
            scale(0.5f, Offset.Zero) {
                val w = size.width * 2; val h = size.height * 2; val d = density
                val squares = frameToScreen(found, 1080, 1920, w, h)
                val on = bracketsOnSheet(squares, foundAspect, 18 * d, 56 * d)
                if (n > 0) paper(squares, foundAspect)
                val sheet = FrameLook(on.map { it.at }, on.map { it.arm }, ScanPhase.FOUND.from, ScanPhase.FOUND.to, outline = 1f, fill = 0.10f)
                drawScanFrame(
                    when (n) {
                        0 -> FrameLook(guideOnScreen(Rect(0f, 0f, w, h), 0, foundAspect, d), List(4) { 36 * d }, ScanPhase.LOOKING.from, ScanPhase.LOOKING.to, sweep = 0.35f)
                        1 -> sheet.copy(rings = 0.4f, squares = squares, square = squareSide(squares, foundAspect))
                        2 -> sheet.copy(trace = 0.6f)
                        3 -> sheet.copy(from = ScanPhase.READ.from, to = ScanPhase.READ.to, trace = 1f, fill = 0.22f, stroke = 6.5f, badge = Badge(ScanPulse.Kind.SAVED, 1.07f, 0.8f, 1f))
                        4 -> sheet.copy(from = ScanPhase.PROBLEM.from, to = ScanPhase.PROBLEM.to, shift = Offset(5 * d, 0f))
                        else -> sheet.copy(from = ScanPhase.FIX.from, to = ScanPhase.FIX.to, trace = 1f, badge = Badge(ScanPulse.Kind.FIX, 1f, 1f, 1f))
                    },
                )
            }
        }
        Text(
            moments[n], color = Color.White, fontSize = 13.sp,
            modifier = Modifier.padding(8.dp).clip(RoundedCornerShape(999.dp)).background(Color(0xB3000000)).padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }

    /** A sheet's corner squares as the camera finds them in a 1080 × 1920 frame: a little nearer at the bottom. */
    private val found = listOf(Offset(215f, 430f), Offset(880f, 410f), Offset(905f, 1370f), Offset(190f, 1395f))

    /** The same sheet with the phone held sideways, its top to the teacher's right: turned a quarter in the frame. */
    private val foundSideways = listOf(Offset(170f, 1235f), Offset(160f, 690f), Offset(920f, 700f), Offset(910f, 1225f))

    /** The height over width of the frame its corner squares make. */
    private val foundAspect = ((found[3] - found[0]).getDistance() + (found[2] - found[1]).getDistance()) /
        ((found[1] - found[0]).getDistance() + (found[2] - found[3]).getDistance())

    /** A stand-in for the camera picture: a dark desk, with a sheet on it whose corner squares are [squares] (in a 1080 × 1920 frame). */
    @Composable
    private fun Camera(squares: List<Offset>? = null) = Canvas(Modifier.fillMaxSize()) {
        drawRect(Color(0xFF34332F))
        if (squares != null) paper(frameToScreen(squares, 1080, 1920, size.width, size.height), foundAspect)
    }

    /** A sheet on the desk, its corner squares' centres at [squares] (TL, TR, BR, BL on the screen): its grids, and answers marked. */
    private fun DrawScope.paper(squares: List<Offset>, aspect: Float) {
        val h = 900 * aspect + 100
        // the paper's corners: 50 units out from the corner squares' centres
        val p = squares.indices.map { i -> unitsAt(squares, aspect, i).let { (a, b) -> squares[i] - a * 50f - b * 50f } }
        fun at(x: Float, y: Float): Offset {
            val top = p[0] + (p[1] - p[0]) * (x / 1000); val bottom = p[3] + (p[2] - p[3]) * (x / 1000)
            return top + (bottom - top) * (y / h)
        }
        fun box(l: Float, t: Float, r: Float, b: Float) = Path().apply {
            listOf(at(l, t), at(r, t), at(r, b), at(l, b)).forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }
            close()
        }
        val unit = (p[1] - p[0]).getDistance() / 1000
        val ink = Color(0xFF151515); val grey = Color(0xFF8A8A86)
        val ring = Stroke(1.4f * unit + 0.6f)
        drawPath(box(-8f, -4f, 1008f, h + 12f), Color.Black, alpha = 0.35f)
        drawPath(box(0f, 0f, 1000f, h), Color(0xFFF4F2EC))
        listOf(50f to 50f, 950f to 50f, 950f to h - 50f, 50f to h - 50f).forEach { (x, y) -> drawPath(box(x - 20, y - 20, x + 20, y + 20), ink) }
        drawPath(box(86f, 30f, 102f, 46f), ink)
        drawPath(box(150f, 196f, 850f, 198f), grey)
        // the roll and set-code grids
        for (col in 0 until 6) for (digit in 0 until 10) {
            val c = at(87f + col * 34f + if (col >= 3) 26f else 0f, 380f + digit * 34f)
            if (digit == (col * 7 + 2) % 10) drawCircle(ink, 11 * unit, c) else drawCircle(grey, 11 * unit, c, style = ring)
        }
        // three columns of answers, one bubble filled in each row
        val step = minOf(40f, (h - 480f) / 10)
        for (col in 0 until 3) for (row in 0 until 10) for (opt in 0 until 4) {
            val c = at(400f + col * 190f + opt * 34f, 346f + row * step)
            if (opt == (row * 3 + col) % 4) drawCircle(ink, 11 * unit, c) else drawCircle(grey, 11 * unit, c, style = ring)
        }
    }
}

/** Sample exams, with marks made up the same way every run. */
internal object Samples {
    private val names = listOf(
        "Rahim Uddin", "Fatema Akter", "Tanvir Hasan", "Nusrat Jahan", "Sakib Hossain", "Maliha Rahman", "Arif Chowdhury",
        "Sumaiya Islam", "Imran Kabir", "Tasnim Ahmed", "Rafiq Mia", "Jannatul Ferdous", "Mahmud Hasan", "Sadia Afrin", "Nayeem Khan",
        "Farhana Yasmin", "Shakil Ahmed", "Mithila Das", "Rakib Hasan", "Sharmin Sultana", "Ashik Rahman", "Lamia Haque", "Tahsin Alam",
        "Rubaiya Karim", "Fahim Shahriar", "Anika Tabassum", "Zubair Hossain", "Puja Saha",
    )

    /** The [i]th student's name: the list above, then its first names and surnames mixed, for a big class. */
    private fun name(i: Int) = names.getOrNull(i) ?: (names[i % names.size].substringBefore(' ') + " " + names[(i * 5 + i / names.size) % names.size].substringAfter(' '))

    private var seed = 11L
    private fun rnd(n: Int): Int { seed = (seed * 1103515245 + 12345) and 0x7fffffff; return (seed % n).toInt() }

    fun bundle(
        id: Long, title: String, students: Int, sets: List<String>, keyed: Boolean, scanned: Int,
        remote: String? = null, problems: Boolean = false, uploaded: Int = 0, bangla: Boolean = false,
        pythagoras: String? = null, marksWrong: Double? = null, doubles: Boolean = false,
    ): ExamBundle {
        seed = 11L + id * 7919 // each exam's marks come out the same whichever test runs first
        val setCode = sets.size > 1
        val exam = ExamEntity(
            id = id, title = title, className = "Class 10", date = "", questions = 30, options = 4,
            labels = if (bangla) "BANGLA" else "ABC", language = if (bangla) "Bangla" else "English",
            rollDigits = 3, setCode = setCode, institution = "Dhaka Ideal School", remotePaperId = remote,
            pyServer = pythagoras?.let { "https://pythagoras.bd" }, pyExamCode = pythagoras, pyToken = pythagoras?.let { "9f3a71c2b8e4" },
            marksRight = pythagoras?.let { 1.0 }, marksWrong = marksWrong,
        )
        val roster = List(students) { i -> StudentEntity(id = id * 1000 + i, examId = id, roll = (i + 1).toString().padStart(3, '0'), name = name(i)) }
        val keys = sets.associateWith { if (keyed) IntArray(30) { rnd(4) } else KeyCodec.blank(30) }
        val keyRows = keys.map { (set, k) -> AnswerKeyEntity(id, if (setCode) set else NO_SET, KeyCodec.encode(k)) }
        val sheets = (0 until scanned).map { i ->
            val set = sets[i % sets.size]
            val roll = roster.getOrNull(i)?.roll ?: (i * 7 + 3).toString().padStart(3, '0')
            val marks = keys.getValue(set).map { a ->
                when (rnd(12)) {
                    0 -> Mark(Mark.BLANK)
                    1, 2 -> Mark((a + 1 + rnd(3)) % 4)
                    // two answers now and then, decided from the same draw so the other samples' marks stay as they were
                    else -> if (doubles && (seed ushr 20) % 14 == 0L) Mark(Mark.DOUBLE, listOf(a, (a + 1) % 4)) else Mark(a)
                }
            }
            SheetEntity(
                id = id * 1000 + i, examId = id, rollRead = roll, roll = roll, setRead = set, setCode = if (setCode) set else NO_SET,
                marks = MarkCodec.encode(marks), scannedAt = 1_000_000L + i, uploadedAt = if (i < uploaded) 2_000_000L else null,
            )
        }.toMutableList()
        if (problems) {
            // one sheet's roll isn't on the list, and another's set code couldn't be read
            sheets[3] = sheets[3].copy(rollRead = "031", roll = "031")
            sheets[7] = sheets[7].copy(setRead = "1?3", setCode = "1?3")
        }
        return ExamBundle(exam, roster, keyRows, sheets)
    }
}
