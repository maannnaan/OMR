package com.omrscanner.app

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.SentRecord
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.RemovalEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.data.pythagoras.GoneRow
import com.omrscanner.app.data.pythagoras.PublishInfo
import com.omrscanner.app.data.pythagoras.PythagorasException
import com.omrscanner.app.data.pythagoras.ResultRow
import com.omrscanner.app.data.pythagoras.ResultSync
import com.omrscanner.app.data.pythagoras.ResultsResponse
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
 * (and what waits), batching while a stack is scanned, waiting out a lost connection, a refusal, a sheet
 * that changed on its way, results taken off for deleted and corrected sheets (and kept for a website too
 * old to take that), and what the website says about publishing. The waits are cut to milliseconds.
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
    /** What each request asked the website to take off. */
    private val removed = Collections.synchronizedList(mutableListOf<List<GoneRow>>())
    /** A website older than this app: it takes no removals, and says nothing of publishing. */
    @Volatile private var oldWebsite = false
    @Volatile private var publishedAt: String? = null

    private fun sync() = ResultSync(
        db,
        send = { _, _, _, rows, gone ->
            delay(30) // the time a request takes, so a change can come while it's on its way
            answers.removeFirstOrNull()?.let { throw it }
            requests += rows
            removed += gone
            if (oldWebsite) ResultsResponse(rows.size, rows.size, 0)
            else ResultsResponse(rows.size, rows.size, 0, removed = gone.size, publish = PublishInfo(publishedAt))
        },
        // the app's own bookkeeping (SentRecord), applied to the stand-in database
        record = { examId, sent, gone, response, at ->
            db.update { all ->
                all.map { b ->
                    if (b.exam.id != examId) b
                    else SentRecord.of(b, sent, gone, response).let { r ->
                        b.copy(
                            exam = r.publishAt?.let { b.exam.copy(pyPublishAt = it) } ?: b.exam,
                            sheets = b.sheets.map { s ->
                                val row = r.sentAs[s.id]
                                when {
                                    row != null -> s.copy(uploadedAt = at, sentSet = row.setCode, sentRoll = row.rollNumber, sentScannedAt = row.scannedAt)
                                    s.id in r.nothingThere -> s.copy(sentSet = null, sentRoll = null, sentScannedAt = null)
                                    else -> s
                                }
                            },
                            removals = b.removals.filter { it.id !in r.removalsDone },
                        )
                    }
                }
            }
        },
        scope = scope, quiet = 60, maxWait = 400, firstRetry = 80, lastRetry = 160,
    ).also { it.start() }

    private fun gone(): List<String> = synchronized(removed) { removed.flatten().map { "${it.setCode}/${it.rollNumber}@${it.scannedAt}" } }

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
        removals: List<RemovalEntity> = emptyList(),
    ) = ExamBundle(
        e, (1..30).map { StudentEntity(id = it.toLong(), examId = e.id, roll = it.toString().padStart(3, '0'), name = "Student $it") },
        listOf(AnswerKeyEntity(e.id, "101", KeyCodec.encode(keyed), source, edited)), sheets, removals,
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
        // roll 0?1 has a digit that couldn't be read: the teacher puts it right first. Roll 031 isn't on the class
        // list of 30, but a roll number can be anything: it goes
        db.value = listOf(bundle(listOf(sheet(1, "0?1"), sheet(2, "002"), sheet(3, "031"))))
        sync()
        until("the fine ones sent") { sent().size >= 2 }
        delay(200)
        assertEquals(listOf("002", "031"), sent().sorted())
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

    // ── taking results off, and publishing ────────────────────

    @Test fun aSentSheetRemembersWhatTheWebsiteHas() = runBlocking {
        db.value = listOf(bundle(listOf(sheet(1, "001"))))
        sync()
        until("sent") { db.value[0].sheets[0].sentRoll != null }
        val s = db.value[0].sheets[0]
        assertEquals(listOf("101", "001", s.scannedAt), listOf(s.sentSet, s.sentRoll, s.sentScannedAt))
    }

    @Test fun aCorrectedRollTakesTheOldResultOff() = runBlocking {
        db.value = listOf(bundle(listOf(sheet(1, "003"))))
        sync()
        until("sent as 003") { db.value[0].sheets[0].sentRoll == "003" }
        // the teacher sees it's really roll 013's sheet
        db.update { all -> all.map { b -> b.copy(sheets = b.sheets.map { it.copy(roll = "013", uploadedAt = null) }) } }
        until("sent as 013") { db.value[0].sheets[0].sentRoll == "013" }
        assertEquals(listOf("101/003@1001"), gone())
        assertEquals(listOf("003", "013"), sent())
        assertTrue("nothing more to take off", db.value[0].gone.isEmpty())
    }

    @Test fun aCorrectedSheetThatNowNeedsACheckComesOffUntilItIsFixed() = runBlocking {
        db.value = listOf(bundle(listOf(sheet(1, "003"))))
        sync()
        until("sent") { db.value[0].sheets[0].sentRoll == "003" }
        // corrected to a set the exam doesn't have: it waits for a check, but the old result can't stay
        db.update { all -> all.map { b -> b.copy(sheets = b.sheets.map { it.copy(setCode = "105", uploadedAt = null) }) } }
        until("taken off") { gone().isNotEmpty() && db.value[0].sheets[0].sentRoll == null }
        assertEquals(listOf("003"), sent())
    }

    @Test fun aDeletedSheetsResultComesOff() = runBlocking {
        db.value = listOf(bundle(listOf(sheet(2, "002")), removals = listOf(RemovalEntity(7, 1, "101", "001", 1001))))
        sync()
        until("taken off") { db.value[0].removals.isEmpty() }
        assertEquals(listOf("101/001@1001"), gone())
    }

    @Test fun aWebsiteTooOldForRemovalsKeepsThemForLater() = runBlocking {
        oldWebsite = true
        db.value = listOf(bundle(listOf(sheet(2, "002")), removals = listOf(RemovalEntity(7, 1, "101", "001", 1001))))
        sync()
        until("sent") { db.value[0].sheets[0].uploadedAt != null }
        delay(300)
        assertEquals("kept until the website can take it", 1, db.value[0].removals.size)
        val asked = gone().size
        assertTrue("asked at most once more, not over and over", asked in 1..2)
    }

    @Test fun whatTheWebsiteSaysAboutPublishingIsKept() = runBlocking {
        publishedAt = "2026-12-05T10:00:00Z"
        db.value = listOf(bundle(listOf(sheet(1, "001"))))
        sync()
        until("told") { db.value[0].exam.pyPublishAt != null }
        assertEquals(java.time.Instant.parse("2026-12-05T10:00:00Z").toEpochMilli(), db.value[0].exam.pyPublishAt)
        assertEquals(false, db.value[0].published(now = java.time.Instant.parse("2026-12-04T00:00:00Z").toEpochMilli()))
        assertEquals(true, db.value[0].published(now = java.time.Instant.parse("2026-12-06T00:00:00Z").toEpochMilli()))
    }
}
