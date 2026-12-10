package com.omrscanner.app.data

import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.RemovalEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.data.pythagoras.ResultRow
import com.omrscanner.app.data.pythagoras.ResultsResponse
import com.omrscanner.app.data.pythagoras.toPublishAt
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

/** The few answers that may read differently on the same sheet scanned again. */
const val SAME_SHEET = 3

/**
 * How a sheet just read differs from an earlier scan, question by question: [gained], answered now and blank
 * then (a light mark the earlier scan missed); [lost], answered then and blank now; [faint], two filled on one
 * scan and one or none of them on the other, or a rubbed-out mark taken the other way round; [changed], one
 * answer on each scan, not the same. Reading one paper twice can change how a light mark is seen, never turn
 * one answer into another, so a changed answer means another paper.
 */
data class MarksDiff(val gained: List<Int>, val lost: List<Int>, val faint: List<Int>, val changed: List<Int>) {
    /** Every question that reads differently, in order. */
    val all: List<Int> get() = (gained + lost + faint + changed).sorted()
    val count: Int get() = gained.size + lost.size + faint.size + changed.size
    /** The same paper read again: no answer changed into another, and no more than [SAME_SHEET] read differently. */
    val samePaper: Boolean get() = changed.isEmpty() && count <= SAME_SHEET
}

/**
 * A result on the Pythagoras website that the phone no longer has as it is there: a deleted sheet's ([removalId]),
 * or a sheet's under the roll or set it had before they were corrected ([sheetId]). [scannedAt] says which scan,
 * so the website removes only this phone's.
 */
data class Gone(val setCode: String, val roll: String, val scannedAt: Long, val removalId: Long? = null, val sheetId: Long? = null)

/**
 * An exam with its roster, answer keys and scanned sheets, plus the grading questions the screens ask.
 * [removals]: its deleted sheets' results still to come off the Pythagoras website.
 */
data class ExamBundle(
    val exam: ExamEntity,
    val students: List<StudentEntity>,
    val keyRows: List<AnswerKeyEntity>,
    val sheets: List<SheetEntity>,
    val removals: List<RemovalEntity> = emptyList(),
) {
    val layout get() = exam.layout()
    val n get() = exam.questions
    val keys: Map<String, IntArray> = keyRows.associate { it.setCode to KeyCodec.fit(KeyCodec.decode(it.answers), exam.questions, exam.options) }
    val sets: List<String> get() = if (exam.setCode) keys.keys.sortedWith(compareBy({ it.length }, { it })) else listOf(NO_SET)

    /** Whether this exam came from a Pythagoras exam: its keys came from that website, and its results go back there. */
    val fromPythagoras: Boolean get() = exam.pyExamCode != null
    /** A Pythagoras exam without a class list: any roll read in full is taken, and the student is named by it. */
    val openRoll: Boolean get() = fromPythagoras && students.isEmpty() && exam.rollDigits > 0

    /**
     * Whether any roll read in full is a student's: a roll number can be anything (a school's own numbers, not
     * just the 01, 02… a class list made here counts up to), named by its number when it isn't on the list. Only
     * an exam from a Lecturer.bd paper takes just its own students' rolls, as that website does.
     */
    val anyRoll: Boolean get() = exam.rollDigits > 0 && !fromLecturer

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
    /** The student whose roll this is: on the class list, or (see [anyRoll]) any roll read in full, named by its number. */
    fun student(roll: String): StudentEntity? = students.firstOrNull { it.roll == roll }
        ?: if (anyRoll && roll.length == exam.rollDigits && roll.all(Char::isDigit)) StudentEntity(examId = exam.id, roll = roll, name = "Roll $roll") else null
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

    // ── a sheet just read, before it's saved ─────────────────
    /**
     * Whether a roll can be saved as it is: the exam has no roll, or it's read in full, one bubble in each column
     * (on an exam from a Lecturer.bd paper, one of its students').
     */
    fun rollOk(roll: String) = exam.rollDigits == 0 || student(roll) != null

    /**
     * Whether a set code can be saved as it is: the exam has no set code, it's one of the exam's sets, or,
     * before any answers are in (so the sets aren't known yet), it was read or typed in full.
     */
    fun setOk(set: String) = !exam.setCode || if (noKey) set.isNotEmpty() && set.all(Char::isDigit) else key(set) != null

    /** The sheet already saved under [roll], other than [except]; none when the exam has no roll. */
    fun sheetWithRoll(roll: String, except: Long? = null): SheetEntity? =
        if (exam.rollDigits == 0) null else sheets.firstOrNull { it.id != except && it.roll == roll }

    /**
     * The sheet other than [except] that already has [roll]: no two sheets share a roll, so no sheet is saved
     * under one that's taken. Null when the exam has no roll, or [roll] has a digit that wasn't read ("0?4").
     */
    fun rollTaken(roll: String, except: Long? = null): SheetEntity? =
        if (roll.isEmpty() || !roll.all(Char::isDigit)) null else sheetWithRoll(roll, except)

    /** The roll a sheet held on the scan screen is saved under to check later: the one typed if it's a student's, else the one read. */
    fun rollToKeep(typed: String, read: String): String = typed.takeIf { rollOk(it) } ?: read

    /**
     * The saved sheet this reading is, scanned again: the same roll and set as the scanner read them then, and
     * the same answers (but for ones the teacher has fixed since). Null for a new sheet.
     */
    fun alreadyScanned(roll: String, set: String, marks: List<Mark>): SheetEntity? = sheets.firstOrNull { s ->
        s.rollRead == roll && s.setRead == set && marks(s).let { was ->
            was.size == marks.size && was.indices.all { i -> was[i].fixed || (was[i].v == marks[i].v && was[i].multi == marks[i].multi) }
        }
    }

    /**
     * How [marks], read now, differ from [was], an earlier scan's, question by question (see [MarksDiff]). An
     * answer the teacher fixed on the earlier scan counts as the same.
     */
    fun diff(marks: List<Mark>, was: List<Mark>): MarksDiff {
        val gained = mutableListOf<Int>(); val lost = mutableListOf<Int>(); val faint = mutableListOf<Int>(); val changed = mutableListOf<Int>()
        marks.forEachIndexed { i, now ->
            val w = was.getOrNull(i)
            when {
                w == null -> changed += i
                w.fixed || (now.v == w.v && (now.v != Mark.DOUBLE || now.multi == w.multi)) -> {}
                w.v == Mark.BLANK && now.v >= 0 -> gained += i
                w.v >= 0 && now.v == Mark.BLANK -> lost += i
                faintly(now, w) -> faint += i
                else -> changed += i
            }
        }
        return MarksDiff(gained, lost, faint, changed)
    }

    /**
     * Whether two readings of one question, not the same, could be one paper's: one blank (two filled seen once),
     * an answer that's one of the other's two filled, two filled on each sharing a bubble, or a rubbed-out mark
     * and the answer taken the other way round.
     */
    private fun faintly(a: Mark, b: Mark): Boolean = when {
        a.v == Mark.BLANK || b.v == Mark.BLANK -> true
        a.v == Mark.DOUBLE && b.v == Mark.DOUBLE -> a.multi.any { it in b.multi }
        a.v == Mark.DOUBLE -> b.v in a.multi
        b.v == Mark.DOUBLE -> a.v in b.multi
        else -> a.erased == b.v || b.erased == a.v
    }

    /**
     * The questions on [marks] with two answers filled that the teacher chooses between on each sheet (the exam's
     * rule for two answers); none when two answers count wrong, as in board exams.
     */
    fun toChoose(marks: List<Mark>): List<Int> =
        if (exam.doubleRule == "review") marks.indices.filter { marks[it].v == Mark.DOUBLE } else emptyList()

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

    /**
     * Each marked sheet's place in the class, by its id: 1 for the highest marks. Equal marks share a place, and
     * the next is skipped: 1, 2, 2, 4. Sheets that can't be marked yet have none.
     */
    val positions: Map<Long, Int> by lazy {
        val marked = sheets.mapNotNull { s -> points(s)?.let { s.id to it } }
        val highFirst = marked.map { it.second }.sortedDescending()
        marked.associate { (id, p) -> id to 1 + highFirst.indexOfFirst { it <= p } }
    }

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

    /**
     * Results to take off the Pythagoras website: deleted sheets', and those sent under a roll or set the sheet
     * no longer has (it goes again under the right ones once it's ready).
     */
    val gone: List<Gone> get() = if (!fromPythagoras) emptyList() else
        removals.map { Gone(it.setCode, it.roll, it.scannedAt, removalId = it.id) } +
            sheets.filter { s -> s.sentRoll != null && (s.sentRoll != s.roll || s.sentSet != s.setCode) }
                .map { s -> Gone(s.sentSet.orEmpty(), s.sentRoll.orEmpty(), s.sentScannedAt ?: s.scannedAt, sheetId = s.id) }

    /** Whether students can see the results on the website now, as it last said (null: not heard yet). */
    fun published(now: Long = System.currentTimeMillis()): Boolean? = exam.pyPublishAt?.let { it in 1..now }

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

/**
 * What one request to the Pythagoras website did, to write down (ExamRepository.recordSent): which sheets are
 * there as they are now ([sentAs]: a sheet changed on the way isn't, so it goes again), which deleted sheets'
 * results it took off ([removalsDone]) and which corrected sheets have nothing there now ([nothingThere]) --
 * both only when the website said it took removals, as one older than this app doesn't -- and whether
 * students can see the results, when that changed ([publishAt]).
 */
data class SentRecord(val sentAs: Map<Long, ResultRow>, val removalsDone: List<Long>, val nothingThere: List<Long>, val publishAt: Long?) {
    companion object {
        /** [now]: the exam as it is after the request; [sent] and [gone]: what the request carried. */
        fun of(now: ExamBundle, sent: Map<Long, ResultRow>, gone: List<Gone>, response: ResultsResponse?): SentRecord {
            val same = now.unchangedSince(sent).toSet()
            val removed = response?.removed != null
            return SentRecord(
                sentAs = sent.filterKeys { it in same },
                removalsDone = if (removed) gone.mapNotNull { it.removalId } else emptyList(),
                // a corrected sheet's old result is gone; unless it went again just now, nothing of it is there
                nothingThere = if (!removed) emptyList() else gone.mapNotNull { g ->
                    g.sheetId?.takeIf { id -> id !in same && now.sheets.any { it.id == id && it.sentRoll == g.roll && it.sentSet == g.setCode } }
                },
                // only when it changed, so a request that changed nothing doesn't set off another
                publishAt = response?.publish.toPublishAt()?.takeIf { it != now.exam.pyPublishAt },
            )
        }
    }
}

/** Marks rounded to hundredths, as the website keeps them. */
fun round2(v: Double): Double = BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).toDouble()

/** "26", "23.75", "24.5": marks without trailing zeros. */
fun fmtMarks(v: Double): String = if (v == 0.0) "0" else BigDecimal.valueOf(round2(v)).stripTrailingZeros().toPlainString()
