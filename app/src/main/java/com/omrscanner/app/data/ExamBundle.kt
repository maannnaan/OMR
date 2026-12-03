package com.omrscanner.app.data

import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.data.pythagoras.ResultRow
import com.omrscanner.app.omr.Grading
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.MarkCodec
import com.omrscanner.app.omr.NO_SET
import com.omrscanner.app.omr.layout
import java.math.BigDecimal
import java.math.RoundingMode

enum class IdIssue { ROLL_MISSING, ROLL_DUP, SET }

/** How a sheet went: right, wrong, blank and two-answer questions. They don't overlap. */
data class Tally(val right: Int, val wrong: Int, val blank: Int, val multi: Int)

/** An exam with its roster, answer keys and scanned sheets, plus the grading questions the screens ask. */
data class ExamBundle(
    val exam: ExamEntity,
    val students: List<StudentEntity>,
    val keyRows: List<AnswerKeyEntity>,
    val sheets: List<SheetEntity>,
) {
    val layout get() = exam.layout()
    val n get() = exam.questions
    val keys: Map<String, IntArray> = keyRows.associate { it.setCode to KeyCodec.fit(KeyCodec.decode(it.answers), exam.questions, exam.options) }
    val sets: List<String> get() = if (exam.setCode) keys.keys.sortedWith(compareBy({ it.length }, { it })) else listOf(NO_SET)

    /** Whether this exam came from a Pythagoras exam: its keys came from that website, and its results go back there. */
    val fromPythagoras: Boolean get() = exam.pyExamCode != null
    /** A Pythagoras exam without a class list: any roll read in full is taken, and the student is named by it. */
    val openRoll: Boolean get() = fromPythagoras && students.isEmpty() && exam.rollDigits > 0

    /** The students: the class list, or for an [openRoll] exam everyone scanned so far. */
    val total get() = if (openRoll) sheets.size else students.size

    private val marksCache = HashMap<Long, List<Mark>>()
    fun marks(s: SheetEntity): List<Mark> = marksCache.getOrPut(s.id) { MarkCodec.decode(s.marks) }

    fun key(set: String): IntArray? = keys[if (exam.setCode) set else NO_SET]
    fun keyDone(set: String) = key(set)?.count { it >= 0 } ?: 0
    val keyGaps: List<String> get() = sets.filter { (key(it)?.any { k -> k < 0 }) ?: true }
    /** No answers at all yet: sheets can be scanned, and are marked once the key is in. */
    val noKey: Boolean get() = sets.none { keyDone(it) > 0 }

    /**
     * A sheet scanned before its answers are in: the exam has no key yet, or none for the sheet's set. What it
     * was marked is kept, and it's marked as soon as the key comes (typed, or from Pythagoras or the bank).
     */
    fun waiting(s: SheetEntity): Boolean = noKey || (key(s.setCode)?.none { it >= 0 } ?: false)
    val waitingCount: Int get() = sheets.count { waiting(it) }

    /** How many questions the sheet got right (see [points] for its marks); null until its key is in. */
    fun score(s: SheetEntity): Int? = if (waiting(s)) null else Grading.score(marks(s), key(s.setCode))
    fun student(roll: String): StudentEntity? = students.firstOrNull { it.roll == roll }
        ?: if (openRoll && roll.length == exam.rollDigits && roll.all(Char::isDigit)) StudentEntity(examId = exam.id, roll = roll, name = "Roll $roll") else null
    fun nameOf(s: SheetEntity) = student(s.roll)?.let { it.name.ifBlank { "Roll ${it.roll}" } } ?: "Unknown student"

    fun idIssue(s: SheetEntity): IdIssue? {
        if (exam.rollDigits > 0) {
            if (student(s.roll) == null) return IdIssue.ROLL_MISSING
            if (sheets.any { it.id != s.id && it.roll == s.roll }) return IdIssue.ROLL_DUP
        }
        // before any key is in, the exam's sets aren't known: the sheet waits, it isn't wrong
        if (exam.setCode && !noKey && key(s.setCode) == null) return IdIssue.SET
        return null
    }

    fun needsCheck(s: SheetEntity) = !s.approved && (Grading.issues(marks(s), exam.doubleRule) > 0 || idIssue(s) != null)
    val reviewCount get() = sheets.count { needsCheck(it) }
    val unmatched get() = students.filter { st -> sheets.none { it.roll == st.roll } }
    val left get() = (total - sheets.size).coerceAtLeast(0)

    /** What to look at on a sheet that needs the teacher, in a word or two. */
    fun flagText(s: SheetEntity): String = when (idIssue(s)) {
        IdIssue.SET -> "Check set"
        IdIssue.ROLL_MISSING -> "Check roll"
        IdIssue.ROLL_DUP -> "Same roll"
        null -> "Check answers"
    }

    // ── marks ───────────────────────────────────────────────
    /** Marks for a right answer and taken off for a wrong one: 1 and 0 unless the exam came with its own. */
    val marksRight: Double get() = exam.marksRight ?: 1.0
    val marksWrong: Double get() = exam.marksWrong ?: 0.0
    val maxPoints: Double get() = round2(n * marksRight)

    /** Null when there's nothing to mark against: no key for the set, or one without a single answer yet. */
    fun tally(marks: List<Mark>, key: IntArray?): Tally? {
        if (key == null || key.none { it >= 0 }) return null
        var right = 0; var wrong = 0; var blank = 0; var multi = 0
        marks.forEachIndexed { i, m ->
            val k = key.getOrElse(i) { -1 }
            when {
                m.v == Mark.DOUBLE -> multi++
                m.v == Mark.BLANK -> blank++
                k < 0 -> {}
                m.v == k -> right++
                else -> wrong++
            }
        }
        return Tally(right, wrong, blank, multi)
    }

    /** A sheet's marks: right answers less the deduction for wrong ones (two answers count wrong under the board rule). */
    fun points(marks: List<Mark>, key: IntArray?): Double? = tally(marks, key)?.let { t ->
        round2(t.right * marksRight - (t.wrong + if (exam.doubleRule == "wrong") t.multi else 0) * marksWrong)
    }
    fun points(s: SheetEntity): Double? = points(marks(s), key(s.setCode))

    /** "26/30", "23.75/30", or "—" for a sheet that can't be marked yet. */
    fun scoreText(points: Double?): String = points?.let { "${fmtMarks(it)}/${fmtMarks(maxPoints)}" } ?: "—"
    fun scoreText(s: SheetEntity): String = scoreText(points(s))
    fun percentOf(points: Double): Double = if (maxPoints > 0) points * 100 / maxPoints else 0.0

    /** The marks of the scanned sheets that could be marked. */
    val pointsList: List<Double> get() = sheets.mapNotNull { points(it) }

    /** Whether this exam came from a Lecturer.bd paper, so its results can go back there. */
    val fromLecturer: Boolean get() = exam.remotePaperId != null
    /** Sheets ready to send: marked, checked (or needing no check), and not sent since they last changed. */
    val toUpload: List<SheetEntity> get() = sheets.filter { it.uploadedAt == null && !needsCheck(it) && !waiting(it) }
    val uploadedCount: Int get() = sheets.count { it.uploadedAt != null }

    /**
     * Whether a sheet's answer key is settled, so the marks made with it are final: every answer is filled in,
     * or the key came from the Pythagoras website as it is. One still being typed in isn't, so marks made
     * with half a key don't go out to the students.
     */
    fun keySettled(s: SheetEntity): Boolean {
        val k = key(s.setCode) ?: return false
        if (k.none { it < 0 }) return true
        val row = keyRows.firstOrNull { it.setCode == (if (exam.setCode) s.setCode else NO_SET) } ?: return false
        return !row.edited && row.source != null && row.source == exam.pyExamCode
    }

    /**
     * What goes to the Pythagoras website by itself now: the sheets ready to send whose answer key is settled
     * and whose roll is read in full. The rest of [toUpload] goes when the teacher sends it.
     */
    val toSendNow: List<SheetEntity> get() = if (!fromPythagoras) emptyList() else toUpload.filter { keySettled(it) && resultRow(it) != null }

    /**
     * Of the sheets whose results were sent ([sent]: a sheet → the result that went), the ones still as they
     * were: a sheet changed on the way (a bubble fixed, its roll or set, its set's answer key) has to go again.
     */
    fun unchangedSince(sent: Map<Long, ResultRow>): List<Long> = sheets.filter { s -> sent[s.id]?.let { it == resultRow(s) } == true }.map { it.id }

    val percents: List<Double> get() = pointsList.map { percentOf(it) }
    val average: String get() = percents.takeIf { it.isNotEmpty() }?.let { "${it.average().toInt()}%" } ?: "—"

    /**
     * A sheet as the Pythagoras results feed takes it, or null when it can't be marked (no key for its
     * set) or its roll isn't fully read.
     */
    fun resultRow(s: SheetEntity): ResultRow? {
        val key = key(s.setCode) ?: return null
        if (s.roll.isEmpty() || !s.roll.all(Char::isDigit)) return null
        val marks = marks(s)
        val t = tally(marks, key) ?: return null
        return ResultRow(
            setCode = s.setCode, rollNumber = s.roll,
            answers = marks.map { if (it.v >= 0) it.v else -1 },
            multiMarked = marks.map { it.v == Mark.DOUBLE },
            correctCount = t.right, wrongCount = t.wrong, blankCount = t.blank, multiMarkCount = t.multi,
            score = points(marks, key) ?: 0.0, scannedAt = s.scannedAt,
        )
    }
}

/** Marks rounded to hundredths, as the website keeps them. */
fun round2(v: Double): Double = BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).toDouble()

/** "26", "23.75", "24.5": marks without trailing zeros. */
fun fmtMarks(v: Double): String = if (v == 0.0) "0" else BigDecimal.valueOf(round2(v)).stripTrailingZeros().toPlainString()
