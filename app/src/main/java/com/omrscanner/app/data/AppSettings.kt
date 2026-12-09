package com.omrscanner.app.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.omrscanner.app.data.lecturer.LECTURER_URL
import com.omrscanner.app.data.pythagoras.PYTHAGORAS_URL
import com.omrscanner.app.data.pythagoras.normalizeServer

/**
 * What Make an exam starts from: how many questions, choices each and their letters ("ABC", "BANGLA" or "123"),
 * sets and students. The defaults until an exam is made; then the last exam's.
 */
data class ExamChoices(val questions: Int = 30, val options: Int = 4, val letters: String = "ABC", val sets: Int = 1, val students: Int = 30) {
    fun encode() = "$questions,$options,$letters,$sets,$students"

    companion object {
        /** The choices [s] keeps; the defaults for anything missing or out of range. */
        fun decode(s: String?): ExamChoices {
            val f = s?.split(",").orEmpty()
            val d = ExamChoices()
            fun int(i: Int, range: IntRange, default: Int) = f.getOrNull(i)?.toIntOrNull()?.takeIf { it in range } ?: default
            return ExamChoices(
                questions = int(0, 1..100, d.questions), options = int(1, 2..6, d.options),
                letters = f.getOrNull(2)?.takeIf { it in listOf("ABC", "BANGLA", "123") } ?: d.letters,
                sets = int(3, 1..899, d.sets), students = int(4, 1..999, d.students),
            )
        }
    }
}

/** App-wide settings, persisted in SharedPreferences and observable from Compose. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    /** The Lecturer.bd session, kept apart from the other settings and out of backups (see the backup rules in res/xml). */
    private val auth = context.getSharedPreferences("lecturer_auth", Context.MODE_PRIVATE)

    private var _lecturerUrl by mutableStateOf(prefs.getString(K_LURL, LECTURER_URL) ?: LECTURER_URL)
    private var _lecturerToken by mutableStateOf(auth.getString(K_TOKEN, "") ?: "")
    private var _lecturerName by mutableStateOf(auth.getString(K_NAME, "") ?: "")

    /** The Lecturer.bd server: the public one unless changed. */
    var lecturerUrl: String
        get() = _lecturerUrl
        set(v) { _lecturerUrl = v.trim().ifEmpty { LECTURER_URL }; prefs.edit().putString(K_LURL, _lecturerUrl).apply() }

    val lecturerToken: String get() = _lecturerToken
    /** The teacher signed in to Lecturer.bd, as Lecturer.bd names them. */
    val lecturerName: String get() = _lecturerName
    val lecturerSignedIn: Boolean get() = _lecturerToken.isNotEmpty()

    fun lecturerSignIn(token: String, name: String) {
        _lecturerToken = token; _lecturerName = name
        auth.edit().putString(K_TOKEN, token).putString(K_NAME, name).apply()
    }

    fun lecturerSignOut() {
        _lecturerToken = ""; _lecturerName = ""
        auth.edit().clear().apply()
    }

    private var _pythagorasUrl by mutableStateOf(prefs.getString(K_PURL, PYTHAGORAS_URL) ?: PYTHAGORAS_URL)

    /** The Pythagoras website an Exam ID typed in is looked up on. A Sync QR carries its own and sets this too. */
    var pythagorasUrl: String
        get() = _pythagorasUrl
        set(v) { _pythagorasUrl = normalizeServer(v).ifEmpty { PYTHAGORAS_URL }; prefs.edit().putString(K_PURL, _pythagorasUrl).apply() }

    private var _autoCapture by mutableStateOf(prefs.getBoolean(K_AUTO, true))
    private var _maxTilt by mutableStateOf(prefs.getInt(K_TILT, 25))
    private var _erasePct by mutableStateOf(prefs.getInt(K_ERASE, 55))
    private var _school by mutableStateOf(prefs.getString(K_SCHOOL, "") ?: "")
    private var _bankUrl by mutableStateOf(prefs.getString(K_BANK, "") ?: "")

    /** OMR scanner: capture as soon as the 4 corners are steady. */
    var autoCapture: Boolean
        get() = _autoCapture
        set(v) { _autoCapture = v; prefs.edit().putBoolean(K_AUTO, v).apply() }

    /** Steeper photos are refused — bubbles foreshorten too much to read reliably. */
    var maxTilt: Int
        get() = _maxTilt
        set(v) { _maxTilt = v.coerceIn(10, 40); prefs.edit().putInt(K_TILT, _maxTilt).apply() }

    /** A second mark lighter than this % of the darker one counts as erased. */
    var erasePct: Int
        get() = _erasePct
        set(v) { _erasePct = v.coerceIn(30, 80); prefs.edit().putInt(K_ERASE, _erasePct).apply() }

    var schoolName: String
        get() = _school
        set(v) { _school = v; prefs.edit().putString(K_SCHOOL, v).apply() }

    /** Base URL of the question-bank API. Empty = built-in sample bank. */
    var bankUrl: String
        get() = _bankUrl
        set(v) { _bankUrl = v.trim(); prefs.edit().putString(K_BANK, _bankUrl).apply() }

    private var _autoTurn by mutableStateOf(prefs.getBoolean(K_TURN, true))
    private var _scanTipsSeen by mutableStateOf(prefs.getBoolean(K_TIPS, false))

    /** Documents: new pages scanned sideways or upside down are turned upright, when their text says so for sure. */
    var autoTurn: Boolean
        get() = _autoTurn
        set(v) { _autoTurn = v; prefs.edit().putBoolean(K_TURN, v).apply() }

    /** Documents: the scanning tips have been shown once, before the first scan. */
    var scanTipsSeen: Boolean
        get() = _scanTipsSeen
        set(v) { _scanTipsSeen = v; prefs.edit().putBoolean(K_TIPS, v).apply() }

    private var _scanBeep by mutableStateOf(prefs.getBoolean(K_BEEP, true))

    /** A beep when a sheet is read and saved with nothing to check. */
    var scanBeep: Boolean
        get() = _scanBeep
        set(v) { _scanBeep = v; prefs.edit().putBoolean(K_BEEP, v).apply() }

    private var _resultHeading by mutableStateOf(prefs.getString(K_RESULT_HEADING, null) ?: ResultSheet.HEADING)
    private var _resultByPosition by mutableStateOf(prefs.getBoolean(K_RESULT_ORDER, false))

    /** The line at the top of every result sheet, above the exam's name. */
    var resultHeading: String
        get() = _resultHeading
        set(v) { _resultHeading = v.trim().ifEmpty { ResultSheet.HEADING }; prefs.edit().putString(K_RESULT_HEADING, _resultHeading).apply() }

    /** Result sheets list the highest marks first, rather than by roll. */
    var resultByPosition: Boolean
        get() = _resultByPosition
        set(v) { _resultByPosition = v; prefs.edit().putBoolean(K_RESULT_ORDER, v).apply() }

    private var _lastExam by mutableStateOf(ExamChoices.decode(prefs.getString(K_LAST_EXAM, null)))

    /** The choices of the last exam made here: Make an exam starts from them. */
    var lastExam: ExamChoices
        get() = _lastExam
        set(v) { _lastExam = v; prefs.edit().putString(K_LAST_EXAM, v.encode()).apply() }

    private companion object {
        const val K_LAST_EXAM = "last_exam"
        const val K_BEEP = "scan_beep"
        const val K_RESULT_HEADING = "result_heading"
        const val K_RESULT_ORDER = "result_by_position"
        const val K_TURN = "doc_auto_turn"
        const val K_TIPS = "doc_tips_seen"
        const val K_AUTO = "auto_capture"
        const val K_TILT = "max_tilt"
        const val K_ERASE = "erase_pct"
        const val K_SCHOOL = "school"
        const val K_BANK = "bank_url"
        const val K_LURL = "lecturer_url"
        const val K_PURL = "pythagoras_url"
        const val K_TOKEN = "token"
        const val K_NAME = "name"
    }
}
