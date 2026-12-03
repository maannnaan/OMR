package com.omrscanner.app

import android.app.Application
import android.content.Context
import android.util.Log
import com.omrscanner.app.data.AppSettings
import com.omrscanner.app.data.DocRepository
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.ExamRepository
import com.omrscanner.app.data.FileStore
import com.omrscanner.app.data.bank.QuestionBank
import com.omrscanner.app.data.bank.RemoteQuestionBank
import com.omrscanner.app.data.bank.SampleQuestionBank
import com.omrscanner.app.data.db.AppDatabase
import com.omrscanner.app.data.lecturer.LecturerApi
import com.omrscanner.app.data.pythagoras.PythagorasApi
import com.omrscanner.app.data.pythagoras.ResultSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import org.opencv.android.OpenCVLoader

class OmrApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        if (!OpenCVLoader.initLocal()) Log.e("OmrApp", "OpenCV failed to load")
        container = AppContainer(this)
        container.sync.start()
    }
}

/** Simple manual dependency container. */
class AppContainer(context: Context) {
    val db = AppDatabase.get(context)
    val settings = AppSettings(context)
    val files = FileStore(context)
    val exams = ExamRepository(db, files)
    val docs = DocRepository(db, files)

    /** Work that outlives any one screen, such as sending results while the teacher moves around the app. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Every exam with its students, keys and sheets, as they are now: shared by the screens and [sync]. */
    val bundles: StateFlow<List<ExamBundle>> = exams.bundles.stateIn(appScope, SharingStarted.Eagerly, emptyList())

    /** Pythagoras: any website, since each exam carries its own address and token. */
    val pythagoras = PythagorasApi()

    /** Puts each marked sheet of a Pythagoras exam on the website by itself, for the students' result page. */
    val sync = ResultSync(
        bundles,
        send = { server, code, token, rows, removed -> pythagoras.sendResults(server, code, token, rows, removed) },
        record = { examId, sent, gone, response, at -> exams.recordSent(examId, sent, gone, response, at) },
        scope = appScope,
    )

    private var lecturerFor: Pair<String, LecturerApi>? = null

    /** Lecturer.bd at the server set in Settings (one client per address). */
    val lecturer: LecturerApi
        get() {
            val url = settings.lecturerUrl
            lecturerFor?.let { (at, api) -> if (at == url) return api }
            return LecturerApi(url) { settings.lecturerToken }.also { lecturerFor = url to it }
        }

    /** Lecturer.bd's papers when signed in there; else your own server when a URL is set in Settings; else the built-in sample bank. */
    val bank: QuestionBank
        get() = when {
            settings.lecturerSignedIn -> lecturer
            settings.bankUrl.startsWith("http") -> RemoteQuestionBank(settings.bankUrl)
            else -> SampleQuestionBank
        }
}
