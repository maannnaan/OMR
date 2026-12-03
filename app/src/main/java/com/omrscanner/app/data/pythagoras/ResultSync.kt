package com.omrscanner.app.data.pythagoras

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.Gone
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
 * Keeps a Pythagoras exam's results on the website as they are on the phone, by itself, for the students'
 * result page (`<website>/result`, once the exam's results are published there). A sheet goes up a few
 * seconds after it's marked, so a stack being scanned goes in batches, and again whenever its marks change:
 * a bubble fixed, its roll or set corrected, its answer key changed. A deleted sheet's result comes off the
 * website, and so does a corrected sheet's under its old roll or set ([ExamBundle.gone]). Sheets that need a
 * check, or whose answer key is still being typed in, wait ([ExamBundle.toSendNow]); the teacher can still
 * send those ([sendNow]). Without internet it all waits on the phone and is tried again every little while,
 * longer and longer apart, until it goes.
 *
 * [send] does one request to the website; [record] writes down what it did (see `ExamRepository.recordSent`).
 * The waits are parameters so tests can run them in a moment.
 */
class ResultSync(
    private val bundles: Flow<List<ExamBundle>>,
    private val send: suspend (server: String, examCode: String, token: String, rows: List<ResultRow>, removed: List<GoneRow>) -> ResultsResponse,
    private val record: suspend (examId: Long, sent: Map<Long, ResultRow>, gone: List<Gone>, response: ResultsResponse, at: Long) -> Unit,
    private val scope: CoroutineScope,
    private val quiet: Long = 2_500,
    private val maxWait: Long = 15_000,
    private val firstRetry: Long = 10_000,
    private val lastRetry: Long = 120_000,
) {
    /** How an exam's results stand on their way to the website. No entry: nothing is on its way. */
    sealed interface State {
        /** Results on their way (corrections and removals alone don't count). */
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

    /** Sends every exam's ready sheets and removals. True when some couldn't go for now and should be tried again. */
    private suspend fun sendReady(): Boolean = lock.withLock {
        var again = false
        val exams = latest
        for (b in exams) {
            val id = b.exam.id
            val ready = b.toSendNow
            val gone = b.gone
            val st = _states.value[id]
            when {
                ready.isEmpty() && gone.isEmpty() -> clear(id)
                // refused: waits for the teacher, or for the exam to be brought in again
                st is State.Refused && st.link == b.link() -> {}
                else -> if (sendLocked(b, ready, gone) is State.Waiting) again = true
            }
        }
        _states.update { m -> m.filterKeys { k -> exams.any { it.exam.id == k } } }
        again
    }

    /**
     * Sends an exam's results now, as the teacher asked: every sheet ready to send, including the ones whose
     * answer key is still being finished, and whatever is to come off the website.
     */
    suspend fun sendNow(examId: Long): Outcome = lock.withLock {
        val b = latest.firstOrNull { it.exam.id == examId } ?: return@withLock Outcome.Nothing
        val ready = b.toUpload.filter { b.resultRow(it) != null }
        val gone = b.gone
        if (ready.isEmpty() && gone.isEmpty()) {
            clear(examId)
            return@withLock Outcome.Nothing
        }
        when (val st = sendLocked(b, ready, gone)) {
            null -> if (ready.isEmpty()) Outcome.Nothing else Outcome.Sent(ready.size)
            is State.Waiting -> Outcome.Failed(st.message)
            is State.Refused -> Outcome.Failed(st.message)
            is State.Sending -> Outcome.Nothing
        }
    }

    /**
     * Sends [sheets] of [b], takes the [gone] results off the website, and records what went. Returns what's
     * left: null once it's all done.
     */
    private suspend fun sendLocked(b: ExamBundle, sheets: List<SheetEntity>, gone: List<Gone>): State? {
        val e = b.exam
        val server = e.pyServer
        val code = e.pyExamCode
        val token = e.pyToken
        val rows = sheets.mapNotNull { s -> b.resultRow(s)?.let { s.id to it } }
        if (server == null || code == null || token == null || (rows.isEmpty() && gone.isEmpty())) {
            clear(e.id)
            return null
        }
        if (rows.isNotEmpty()) put(e.id, State.Sending(rows.size))
        var left = rows.size
        val st: State? = try {
            // the removals go with the first request, before its results, so a corrected sheet can take a freed roll
            val batches = rows.chunked(BATCH).ifEmpty { listOf(emptyList()) }
            batches.forEachIndexed { i, batch ->
                val goes = if (i == 0) gone else emptyList()
                val response = send(server, code, token, batch.map { it.second }, goes.map { GoneRow(it.setCode, it.roll, it.scannedAt) })
                record(e.id, batch.toMap(), goes, response, System.currentTimeMillis())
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
