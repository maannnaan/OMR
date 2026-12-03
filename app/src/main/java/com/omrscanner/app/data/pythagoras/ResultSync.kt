package com.omrscanner.app.data.pythagoras

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.db.SheetEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Puts the marks of a Pythagoras exam's sheets on the website by itself, for the students' result page
 * (`<website>/result`, once the exam's results are published there). A sheet goes up a few seconds after it's
 * marked, so a stack being scanned goes in batches, and again whenever its marks change: a bubble fixed, its
 * roll or set corrected, its answer key changed. Sheets that need a check, or whose answer key is still being
 * typed in, wait ([ExamBundle.toSendNow]); the teacher can still send those ([sendNow]). Without internet the
 * sheets wait on the phone and are tried again every little while, longer and longer apart, until they go.
 *
 * [send] puts result rows on the website; [markSent] records which sheets are there as they are now (see
 * `ExamRepository.markSent`). The waits are parameters so tests can run them in a moment.
 */
class ResultSync(
    private val bundles: Flow<List<ExamBundle>>,
    private val send: suspend (server: String, examCode: String, token: String, rows: List<ResultRow>) -> Unit,
    private val markSent: suspend (examId: Long, sent: Map<Long, ResultRow>, at: Long) -> Unit,
    private val scope: CoroutineScope,
    private val quiet: Long = 2_500,
    private val maxWait: Long = 15_000,
    private val firstRetry: Long = 10_000,
    private val lastRetry: Long = 120_000,
) {
    /** How an exam's results stand on their way to the website. No entry: nothing is on its way. */
    sealed interface State {
        val count: Int

        data class Sending(override val count: Int) : State

        /** No internet, or the website is down for now: tried again by itself. */
        data class Waiting(override val count: Int, val message: String) : State

        /**
         * The website said no (a wrong token, an exam no longer there): tried again when the teacher says so, or
         * when the exam's link to the website changes (it's brought in again from its Sync QR).
         */
        data class Refused(override val count: Int, val message: String, val link: String) : State
    }

    /** What sending now did, for the teacher. */
    sealed interface Outcome {
        data object Nothing : Outcome
        data class Sent(val count: Int) : Outcome
        data class Failed(val message: String) : Outcome
    }

    private val _states = MutableStateFlow<Map<Long, State>>(emptyMap())
    val states: StateFlow<Map<Long, State>> = _states.asStateFlow()

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val lock = Mutex()
    @Volatile private var latest: List<ExamBundle> = emptyList()
    private var retry: Job? = null

    fun start() {
        scope.launch { bundles.collect { latest = it; wake.trySend(Unit) } }
        scope.launch {
            var backoff = firstRetry
            while (isActive) {
                wake.receive()
                settle()
                if (sendReady()) {
                    // some couldn't go: try again in a while, unless something changes first
                    val wait = backoff
                    retry?.cancel()
                    retry = scope.launch { delay(wait); wake.trySend(Unit) }
                    backoff = (backoff * 2).coerceAtMost(lastRetry)
                } else {
                    backoff = firstRetry
                }
            }
        }
    }

    /** Waits until nothing has changed for [quiet] (a stack being scanned changes every second or two), at most [maxWait]. */
    private suspend fun settle() {
        val end = System.currentTimeMillis() + maxWait
        while (System.currentTimeMillis() < end) {
            withTimeoutOrNull(quiet) { wake.receive() } ?: return
        }
    }

    /** Sends every exam's ready sheets. True when some couldn't go for now and should be tried again. */
    private suspend fun sendReady(): Boolean = lock.withLock {
        var again = false
        val exams = latest
        for (b in exams) {
            val id = b.exam.id
            val ready = b.toSendNow
            val st = _states.value[id]
            when {
                ready.isEmpty() -> clear(id)
                // refused: waits for the teacher, or for the exam to be brought in again
                st is State.Refused && st.link == b.link() -> {}
                else -> if (sendLocked(b, ready) is State.Waiting) again = true
            }
        }
        _states.update { m -> m.filterKeys { k -> exams.any { it.exam.id == k } } }
        again
    }

    /**
     * Sends an exam's results now, as the teacher asked: every sheet ready to send, including the ones whose
     * answer key is still being finished.
     */
    suspend fun sendNow(examId: Long): Outcome = lock.withLock {
        val b = latest.firstOrNull { it.exam.id == examId } ?: return@withLock Outcome.Nothing
        val ready = b.toUpload.filter { b.resultRow(it) != null }
        if (ready.isEmpty()) {
            clear(examId)
            return@withLock Outcome.Nothing
        }
        when (val st = sendLocked(b, ready)) {
            null -> Outcome.Sent(ready.size)
            is State.Waiting -> Outcome.Failed(st.message)
            is State.Refused -> Outcome.Failed(st.message)
            is State.Sending -> Outcome.Nothing
        }
    }

    /** Sends [sheets] of [b] and records which went. Returns what's left: null once they're all on the website. */
    private suspend fun sendLocked(b: ExamBundle, sheets: List<SheetEntity>): State? {
        val e = b.exam
        val server = e.pyServer
        val code = e.pyExamCode
        val token = e.pyToken
        val rows = sheets.mapNotNull { s -> b.resultRow(s)?.let { s.id to it } }
        if (server == null || code == null || token == null || rows.isEmpty()) {
            clear(e.id)
            return null
        }
        put(e.id, State.Sending(rows.size))
        var left = rows.size
        val st: State? = try {
            rows.chunked(BATCH).forEach { batch ->
                send(server, code, token, batch.map { it.second })
                markSent(e.id, batch.toMap(), System.currentTimeMillis())
                left -= batch.size
            }
            null
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: PythagorasException) {
            if (ex.retry) State.Waiting(left, ex.message.orEmpty()) else State.Refused(left, ex.message.orEmpty(), b.link())
        } catch (ex: Exception) {
            State.Waiting(left, ex.message ?: "Couldn't send the results")
        }
        if (st == null) clear(e.id) else put(e.id, st)
        return st
    }

    private fun put(id: Long, st: State) = _states.update { it + (id to st) }
    private fun clear(id: Long) = _states.update { if (id in it) it - id else it }

    private fun ExamBundle.link() = "${exam.pyServer}|${exam.pyExamCode}|${exam.pyToken}"

    private companion object {
        /** Results per request; the website takes up to 2000. */
        const val BATCH = 500
    }
}
