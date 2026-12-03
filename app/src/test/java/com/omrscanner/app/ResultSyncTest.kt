package com.omrscanner.app

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.data.pythagoras.PythagorasException
import com.omrscanner.app.data.pythagoras.ResultRow
import com.omrscanner.app.data.pythagoras.ResultSync
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.MarkCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * Results going to the Pythagoras website by themselves, against a stand-in website and database: what goes
 * (and what waits), batching while a stack is scanned, waiting out a lost connection, a refusal, and a sheet
 * that changed on its way. The waits are cut to milliseconds.
 */
class ResultSyncTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun stop() = scope.cancel()

    // ── the stand-in database and website ────────────────────
    private val db = MutableStateFlow<List<ExamBundle>>(emptyList())
    /** What the website got: each request's rows. */
    private val requests = Collections.synchronizedList(mutableListOf<List<ResultRow>>())
    /** What the website says to the next requests: null takes them. */
    private val answers = Collections.synchronizedList(mutableListOf<PythagorasException?>())

    private fun sync() = ResultSync(
        db,
        send = { _, _, _, rows ->
            delay(30) // the time a request takes, so a change can come while it's on its way
            answers.removeFirstOrNull()?.let { throw it }
            requests += rows
        },
        markSent = { examId, sent, at ->
            db.update { all ->
                all.map { b ->
                    if (b.exam.id != examId) b
                    else b.unchangedSince(sent).toSet().let { ok -> b.copy(sheets = b.sheets.map { s -> if (s.id in ok) s.copy(uploadedAt = at) else s }) }
                }
            }
        },
        scope = scope, quiet = 60, maxWait = 400, firstRetry = 80, lastRetry = 160,
    ).also { it.start() }

    private fun sent(): List<String> = synchronized(requests) { requests.flatten().map { it.rollNumber } }

    private suspend fun until(what: String, ms: Long = 3000, ok: () -> Boolean) {
        try { withTimeout(ms) { while (!ok()) delay(10) } } catch (e: Exception) { throw AssertionError("Timed out waiting: $what; sent ${sent()}") }
    }

    // ── sample exams ─────────────────────────────────────────
    private val key = IntArray(10) { it % 4 }

    private fun exam(id: Long = 1, pythagoras: Boolean = true) = ExamEntity(
        id = id, title = "Exam $id", className = "", date = "", questions = 10, options = 4, rollDigits = 3, setCode = true,
        pyServer = if (pythagoras) "https://pythagoras.bd" else null, pyExamCode = if (pythagoras) "PHY-W12" else null,
        pyToken = if (pythagoras) "9f3a71c2b8e4" else null,
    )

    private fun sheet(id: Long, roll: String, examId: Long = 1, set: String = "101", right: Int = 10) = SheetEntity(
        id = id, examId = examId, rollRead = roll, roll = roll, setRead = set, setCode = set,
        marks = MarkCodec.encode(key.mapIndexed { i, k -> Mark(if (i < right) k else (k + 1) % 4) }), scannedAt = 1_000L + id,
    )

    private fun bundle(
        sheets: List<SheetEntity>, keyed: IntArray = key, source: String? = "PHY-W12", edited: Boolean = false, e: ExamEntity = exam(),
    ) = ExamBundle(
        e, (1..30).map { StudentEntity(id = it.toLong(), examId = e.id, roll = it.toString().padStart(3, '0'), name = "Student $it") },
        listOf(AnswerKeyEntity(e.id, "101", KeyCodec.encode(keyed), source, edited)), sheets,
    )

    // ── what goes, and what waits ────────────────────────────

    @Test fun eachMarkedSheetGoesUpByItself() = runBlocking {
        db.value = listOf(bundle(listOf(sheet(1, "001"), sheet(2, "002"), sheet(3, "003", right = 7))))
        sync()
        until("all three on the website") { db.value[0].sheets.all { it.uploadedAt != null } }
        assertEquals(listOf("001", "002", "003"), sent().sorted())
        val third = requests.flatten().first { it.rollNumber == "003" }
        assertEquals(7, third.correctCount)
        assertEquals(7.0, third.score, 0.0)
    }

    @Test fun aStackBeingScannedGoesUpInOneBatch() = runBlocking {
        db.value = listOf(bundle(emptyList()))
        sync()
        // a sheet every 20 ms: quicker than the quiet wait, so they gather
        for (i in 1..6L) {
            db.update { all -> all.map { it.copy(sheets = it.sheets + sheet(i, i.toString().padStart(3, '0'))) } }
            delay(20)
        }
        until("all six on the website") { db.value[0].sheets.size == 6 && db.value[0].sheets.all { it.uploadedAt != null } }
        assertEquals(1, requests.size)
        assertEquals(6, requests[0].size)
    }

    @Test fun marksMadeWithHalfAKeyTypedInDoNotGoOut() = runBlocking {
        val half = key.copyOf().also { it[7] = -1; it[8] = -1; it[9] = -1 }
        db.value = listOf(bundle(listOf(sheet(1, "001")), keyed = half, source = null))
        val sync = sync()
        delay(300)
        assertTrue("nothing goes while the key is being typed", sent().isEmpty())
        assertEquals(1, db.value[0].toUpload.size)
        // the teacher can still send it…
        assertEquals(ResultSync.Outcome.Sent(1), sync.sendNow(1))
        assertEquals(listOf("001"), sent())
        // …and once the key is finished, the changed marks go up again by themselves
        db.update { all -> all.map { b -> bundle(b.sheets.map { it.copy(uploadedAt = null) }, keyed = key, source = null) } }
        until("sent again with the whole key") { requests.size == 2 }
        assertEquals(10, requests[1][0].correctCount)
    }

    @Test fun aKeyFromTheWebsiteGoesAsItIsEvenWithAQuestionLeftOut() = runBlocking {
        val cancelled = key.copyOf().also { it[4] = -1 }
        db.value = listOf(bundle(listOf(sheet(1, "001")), keyed = cancelled, source = "PHY-W12", edited = false))
        sync()
        until("sent") { sent().isNotEmpty() }
        assertEquals(9, requests[0][0].correctCount)
    }

    @Test fun sheetsThatNeedACheckWait() = runBlocking {
        // roll 031 isn't on the class list of 30: the teacher picks the student first
        db.value = listOf(bundle(listOf(sheet(1, "031"), sheet(2, "002"))))
        sync()
        until("the fine one sent") { sent().isNotEmpty() }
        delay(200)
        assertEquals(listOf("002"), sent())
    }

    @Test fun examsNotFromPythagorasStayOnThePhone() = runBlocking {
        db.value = listOf(bundle(listOf(sheet(1, "001")), e = exam(pythagoras = false)))
        sync()
        delay(300)
        assertTrue(sent().isEmpty())
    }

    // ── no internet, refusals, changes on the way ────────────

    @Test fun withoutInternetTheyWaitAndGoWhenItIsBack() = runBlocking {
        val offline = PythagorasException("Can't reach pythagoras.bd.", retry = true)
        answers += listOf(offline, offline)
        db.value = listOf(bundle(listOf(sheet(1, "001"), sheet(2, "002"))))
        val sync = sync()
        until("waiting for internet") { sync.states.value[1L] is ResultSync.State.Waiting }
        assertEquals(2, sync.states.value[1L]?.count)
        until("sent once it's back") { db.value[0].sheets.all { it.uploadedAt != null } }
        until("nothing left on its way") { sync.states.value.isEmpty() }
        assertEquals(listOf("001", "002"), sent().sorted())
    }

    @Test fun aRefusalWaitsForTheTeacher() = runBlocking {
        answers += PythagorasException("Wrong token for exam PHY-W12.", retry = false)
        db.value = listOf(bundle(listOf(sheet(1, "001"))))
        val sync = sync()
        until("refused") { sync.states.value[1L] is ResultSync.State.Refused }
        delay(400)
        assertTrue("not tried again by itself", sent().isEmpty() && answers.isEmpty())
        assertEquals(ResultSync.Outcome.Sent(1), sync.sendNow(1))
        until("cleared") { sync.states.value.isEmpty() }
    }

    @Test fun aSheetFixedWhileOnItsWayGoesAgain() = runBlocking {
        db.value = listOf(bundle(listOf(sheet(1, "001", right = 6))))
        val sync = sync()
        // the teacher fixes a bubble just as the first send leaves
        until("on its way") { sync.states.value[1L] is ResultSync.State.Sending }
        db.update { all -> all.map { b -> b.copy(sheets = b.sheets.map { it.copy(marks = sheet(1, "001", right = 8).marks, uploadedAt = null) }) } }
        until("the fixed marks on the website") { requests.any { r -> r.any { it.correctCount == 8 } } }
        until("recorded as sent") { db.value[0].sheets.all { it.uploadedAt != null } }
        assertEquals(8, requests.last()[0].correctCount)
    }
}
