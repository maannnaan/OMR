package com.omrscanner.app.data.pythagoras

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.omr.NO_SET
import com.omrscanner.app.omr.SheetLayout
import com.omrscanner.app.omr.layout
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Url
import java.io.EOFException
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** The Pythagoras website, unless changed in Settings or by a Sync QR. */
const val PYTHAGORAS_URL = "https://pythagoras.bd"

// What the Pythagoras website sends and takes: GET /api/omr/keys (its src/lib/omr/keyBundle.ts),
// POST /api/omr/results (src/app/api/omr/results/route.ts) and POST /api/omr/publish (its
// src/app/api/omr/publish/route.ts). Every field is nullable because Gson
// fills these without Kotlin's null checks; PythagorasImport checks what an exam needs. Listed in
// proguard-rules.pro so release builds keep the field names.

/** One set's answer key: answerKey[i] is the right option (0-based) of question i + 1 on that set's paper. */
data class KeySet(val setCode: String?, val answerKey: List<Int>?)

data class KeyStudent(val roll: String?, val name: String?)

/** How the website prints the exam's OMR sheet, in this app's words for an exam (ExamEntity). */
data class BundleSheet(val rollDigits: Int?, val setCode: Boolean?, val nameFields: Boolean?, val labels: String?, val language: String?)

/** An exam as the website describes it: its sets and keys, marking, class list and sheet. */
data class KeyBundle(
    val schema: String?,
    val examCode: String?,
    val title: String?,
    val numQuestions: Int?,
    val optionsPerQuestion: Int?,
    val marksCorrect: Double?,
    val marksWrong: Double?,
    val sets: List<KeySet>?,
    val className: String?,
    val students: List<KeyStudent>?,
    val sheet: BundleSheet?,
    /** Whether students can see the results yet; absent from a website older than this app. */
    val publish: PublishInfo? = null,
)

/** When students may see an exam's results, as the website says it: [at] the publish time (ISO), null when none is set. */
data class PublishInfo(val at: String?)

/** As [com.omrscanner.app.data.db.ExamEntity.pyPublishAt] keeps it: 0 when hidden, the time when set, null when not said. */
fun PublishInfo?.toPublishAt(): Long? = when {
    this == null -> null
    at == null -> 0L
    else -> runCatching { Instant.parse(at).toEpochMilli() }.getOrNull()
}

/** A result to take off the website: the set, roll and scan time it went with (the website removes only that scan). */
data class GoneRow(val setCode: String, val rollNumber: String, val scannedAt: Long)

/**
 * One scanned sheet as the results feed takes it, keyed on the website by (exam, set code, roll), so
 * sending a sheet again replaces its row. answers[i] is the option filled on question i + 1, -1 when
 * blank or filled twice (multiMarked says which). The counts don't overlap: right + wrong + blank +
 * multi = questions. The website shows [score] as it is and ranks students by it.
 */
data class ResultRow(
    val setCode: String,
    val rollNumber: String,
    val answers: List<Int>,
    val multiMarked: List<Boolean>,
    val correctCount: Int,
    val wrongCount: Int,
    val blankCount: Int,
    val multiMarkCount: Int,
    val score: Double,
    val scannedAt: Long,
)

data class ResultsRequest(val examCode: String, val token: String, val results: List<ResultRow>, val removed: List<GoneRow> = emptyList())

/** [removed] is absent from a website older than this app, which doesn't take removals: they wait. */
data class ResultsResponse(val saved: Int?, val inserted: Int?, val updated: Int?, val removed: Int? = null, val publish: PublishInfo? = null)

data class PublishRequest(val examCode: String, val token: String, val publish: Boolean)
data class PublishResponse(val publish: PublishInfo?)
private data class ErrorBody(val error: String?)

/**
 * A call to Pythagoras that failed, said so a teacher can act on it. [canWait]: the exam itself is fine but
 * its answers can't be had right now (no internet, or none on the website yet), so its sheets can be
 * scanned now and marked when the answers come. [retry]: the same call may well work in a while (no
 * internet, the website busy or down), unlike one the website refused (a wrong token, say).
 */
class PythagorasException(message: String, val canWait: Boolean = false, val retry: Boolean = false) : Exception(message)

/** The website, without a trailing slash, and with https:// (http:// for a computer on the same network). */
fun normalizeServer(v: String): String {
    var t = v.trim().trimEnd('/')
    if (t.isEmpty()) return ""
    if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
        t = (if (Regex("^(localhost|127\\.|10\\.|192\\.168\\.)").containsMatchIn(t)) "http://" else "https://") + t
    }
    return t
}

/** "pythagoras.bd" for https://pythagoras.bd. */
fun host(server: String) = server.replace(Regex("^https?://", RegexOption.IGNORE_CASE), "")

/** An exam on a Pythagoras website and the token that opens it: what the Sync QR on the question paper carries. */
data class SyncLink(val server: String, val examCode: String, val token: String) {
    companion object {
        /** Reads a Sync QR's link, https://site/api/omr/keys?examCode=…&token=…; null for anything else. */
        fun parse(text: String): SyncLink? {
            val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
            if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.rawAuthority.isNullOrEmpty()) return null
            val query = (uri.rawQuery ?: "").split('&').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else URLDecoder.decode(part.substring(0, i), "UTF-8") to URLDecoder.decode(part.substring(i + 1), "UTF-8")
            }.toMap()
            val code = query["examCode"]?.trim().orEmpty()
            val token = query["token"]?.trim().orEmpty()
            if (code.isEmpty() || token.isEmpty()) return null
            val path = (uri.rawPath ?: "").replace(Regex("/api/omr/keys/?$"), "").trimEnd('/')
            return SyncLink("${uri.scheme.lowercase()}://${uri.rawAuthority}$path", code, token)
        }
    }
}

/** A Pythagoras exam as this app keeps it: the exam with its sheet, every set's answer key, and the class list. */
data class PythagorasExam(val exam: ExamEntity, val keys: Map<String, IntArray>, val students: List<Pair<String, String>>)

object PythagorasImport {
    const val SCHEMA = "omr-keys-v1"

    /** Codes match without leading zeros on the website ("7" = "007"); the sheet's grids read 3 digits, so numbers are padded to 3. */
    fun code3(v: String?): String {
        val t = v?.trim().orEmpty()
        if (t.isEmpty() || !t.all(Char::isDigit)) return t
        val c = t.trimStart('0').ifEmpty { "0" }
        return if (c.length <= 3) c.padStart(3, '0') else c
    }

    /**
     * The exam a website's bundle describes, set up with the very sheet the website prints for it so
     * the scanner reads bubbles where they are. Throws a [PythagorasException] a teacher can act on
     * when the bundle can't be an exam here.
     */
    fun exam(b: KeyBundle, link: SyncLink, school: String, date: String): PythagorasExam {
        val code = b.examCode?.trim().orEmpty().ifEmpty { link.examCode }
        if (b.schema != SCHEMA) throw PythagorasException("The website sent answer keys in a format this app doesn't read (${b.schema ?: "unknown"}). Update the app.")
        val raw = b.sets.orEmpty().filter { !it.setCode.isNullOrBlank() }
        if (raw.isEmpty()) throw PythagorasException("Exam $code has no answers saved on the website yet.", canWait = true)
        val n = b.numQuestions ?: raw.first().answerKey?.size ?: 0
        val o = b.optionsPerQuestion ?: 0
        if (n !in 1..100 || o !in 2..6) throw PythagorasException("Exam $code has $n questions of $o choices. This app reads 1 to 100 questions of 2 to 6 choices.")

        val sheet = b.sheet
        val labels = sheet?.labels?.takeIf { it in setOf("ABC", "BANGLA", "123") } ?: "ABC"
        val exam = ExamEntity(
            title = b.title?.trim().orEmpty().ifEmpty { "Exam $code" },
            className = b.className?.trim().orEmpty(),
            date = date,
            questions = n,
            options = o,
            labels = labels,
            language = if (sheet?.language == "Bangla") "Bangla" else "English",
            rollDigits = (sheet?.rollDigits ?: 3).coerceIn(0, 8),
            setCode = sheet?.setCode ?: true,
            nameFields = sheet?.nameFields ?: true,
            institution = school,
            pyServer = link.server,
            pyExamCode = code,
            pyToken = link.token,
            marksRight = b.marksCorrect?.takeIf { it > 0 } ?: 1.0,
            marksWrong = abs(b.marksWrong ?: 0.0),
            pyPublishAt = b.publish.toPublishAt(),
        )
        if (!SheetLayout.fits(exam.layout())) {
            throw PythagorasException("Exam $code has $n questions of $o choices: too many for one OMR sheet (at most ${SheetLayout.maxQuestions(exam.layout())} fit).")
        }

        val keyOf = { k: List<Int>? -> IntArray(n) { i -> k?.getOrNull(i)?.takeIf { it in 0 until o } ?: -1 } }
        val keys = if (exam.setCode) raw.associate { code3(it.setCode) to keyOf(it.answerKey) } else mapOf(NO_SET to keyOf(raw.first().answerKey))
        val width = maxOf(exam.rollDigits, 1)
        val students = b.students.orEmpty()
            .mapNotNull { s -> code3(s.roll).takeIf { it.isNotEmpty() }?.let { r -> (if (r.all(Char::isDigit)) r.trimStart('0').ifEmpty { "0" }.padStart(width, '0') else r) to s.name?.trim().orEmpty() } }
            .distinctBy { it.first }
            .sortedBy { it.first }
        return PythagorasExam(exam, keys, students)
    }

    /**
     * An exam for a Pythagoras exam whose answers can't be had yet (no internet, say): linked to its Exam ID and
     * token, on the website's usual sheet (a 3-digit roll, the set code, name lines) of [questions] questions of
     * [options] choices, and no key. Its sheets are scanned now and marked when the answers come, which also
     * bring its real name, marking and class list.
     */
    fun waitingExam(link: SyncLink, questions: Int, options: Int, bangla: Boolean, school: String, date: String) = ExamEntity(
        title = "Exam ${link.examCode}", className = "", date = date, questions = questions, options = options,
        labels = if (bangla) "BANGLA" else "ABC", language = if (bangla) "Bangla" else "English",
        rollDigits = 3, setCode = true, nameFields = true, institution = school,
        pyServer = link.server, pyExamCode = link.examCode, pyToken = link.token,
    )

    /**
     * [new], the website's exam, brought into [old], an exam on the phone with [scanned] sheets read already. An
     * exam made here keeps its own name (and class, unless the website has one); one from the website, or started
     * before its answers came, takes the website's. Its date, marking rule and school stay. Refused when sheets
     * were read on a sheet other than the website's, as their bubbles would be read in the wrong places.
     */
    fun into(old: ExamEntity, new: ExamEntity, scanned: Int): ExamEntity {
        if (scanned > 0 && !sameSheet(old, new)) {
            val also = if (old.rollDigits != new.rollDigits || old.setCode != new.setCode || old.nameFields != new.nameFields) ", laid out differently" else ""
            throw PythagorasException(
                "${if (scanned == 1) "1 sheet was" else "$scanned sheets were"} already scanned for this exam on a sheet of ${old.questions} questions of ${old.options} choices$also. " +
                    "Exam ${new.pyExamCode} has ${new.questions} of ${new.options}: delete those sheets first, or keep the exam as it is.",
            )
        }
        return new.copy(
            id = old.id, title = if (old.pyExamCode == new.pyExamCode) new.title else old.title, className = new.className.ifBlank { old.className },
            createdAt = old.createdAt, date = old.date, doubleRule = old.doubleRule, institution = old.institution.ifBlank { new.institution },
        )
    }

    /** Whether sheets scanned for [old] are still read right with [new]: everything that moves a bubble is the same. */
    fun sameSheet(old: ExamEntity, new: ExamEntity): Boolean =
        old.questions == new.questions && old.options == new.options && old.rollDigits == new.rollDigits &&
            old.setCode == new.setCode && old.nameFields == new.nameFields
}

private interface PythagorasService {
    @GET suspend fun keys(@Url url: String, @Query("examCode") examCode: String, @Query("token") token: String): KeyBundle
    @POST suspend fun results(@Url url: String, @Body body: ResultsRequest): ResultsResponse
    @POST suspend fun publish(@Url url: String, @Body body: PublishRequest): PublishResponse
}

/**
 * The Pythagoras website: an exam's answer keys come from it, and scanned results go back to it for
 * the students' result page. No sign-in -- each exam has its own token, printed in its Sync QR.
 */
class PythagorasApi {
    private val gson = Gson()
    private val service: PythagorasService = Retrofit.Builder()
        .baseUrl("$PYTHAGORAS_URL/")
        .client(OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build())
        .addConverterFactory(GsonConverterFactory.create(gson))
        .build()
        .create(PythagorasService::class.java)

    suspend fun keys(link: SyncLink): KeyBundle = call(link.server, link.examCode, sending = false) {
        service.keys("${link.server}/api/omr/keys", link.examCode, link.token)
    }

    /** Puts [rows] on the website (each replacing its set and roll's earlier result) and takes the [removed] ones off. */
    suspend fun sendResults(server: String, examCode: String, token: String, rows: List<ResultRow>, removed: List<GoneRow> = emptyList()): ResultsResponse =
        call(server, examCode, sending = true) { service.results("$server/api/omr/results", ResultsRequest(examCode, token, rows, removed)) }

    /** Publishes the exam's results for students now ([on]), or hides them again. Says how they stand after. */
    suspend fun publish(server: String, examCode: String, token: String, on: Boolean): PublishInfo =
        call(server, examCode, sending = true, missing = "${host(server)} can't publish results from the app yet. Publish them on the website's OMR উত্তর page.") {
            service.publish("$server/api/omr/publish", PublishRequest(examCode, token, on)).publish ?: PublishInfo(null)
        }

    /** [missing]: what to say when the website has no such address at all (it's older than this app). */
    private suspend fun <T> call(server: String, code: String, sending: Boolean, missing: String? = null, block: suspend () -> T): T {
        val site = host(server)
        return try {
            block()
        } catch (e: HttpException) {
            val error = runCatching { gson.fromJson(e.response()?.errorBody()?.string(), ErrorBody::class.java)?.error }.getOrNull()
            throw PythagorasException(
                when (e.code()) {
                    400 -> if (sending) "The website refused the results ($error)." else "Enter both the Exam ID and the token."
                    401 -> "Wrong token for exam $code. Copy it again from the Sync QR card."
                    404 -> when {
                        error == null -> missing ?: "$site doesn't have the Pythagoras answer-key feed. Check the website address."
                        sending -> "Exam $code isn't on $site any more."
                        else -> "No exam “$code” on $site. Exam IDs are case-sensitive."
                    }
                    413 -> "Too many results at once. Send them again."
                    else -> "$site answered with an error (${e.code()}). Try again in a moment."
                },
                retry = e.code() == 413 || e.code() == 429 || e.code() >= 500,
            )
        } catch (e: Exception) {
            // Retrofit's Gson converter lets the JSON reader's own errors out as they are: a page that isn't JSON is a
            // MalformedJsonException and an empty one an EOFException, both IOExceptions -- so look for those first.
            if (e is JsonParseException || e is MalformedJsonException || e is EOFException) {
                throw PythagorasException("$site didn't answer like the Pythagoras website. Check the website address.")
            }
            if (e !is IOException) throw e
            throw PythagorasException("Can't reach $site. Check the internet connection and the website address.", canWait = !sending, retry = true)
        }
    }
}
