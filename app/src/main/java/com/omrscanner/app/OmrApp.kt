package com.omrscanner.app

import android.app.Application
import android.content.Context
import android.util.Log
import com.omrscanner.app.data.AppSettings
import com.omrscanner.app.data.DocRepository
import com.omrscanner.app.data.ExamRepository
import com.omrscanner.app.data.FileStore
import com.omrscanner.app.data.bank.QuestionBank
import com.omrscanner.app.data.bank.RemoteQuestionBank
import com.omrscanner.app.data.bank.SampleQuestionBank
import com.omrscanner.app.data.db.AppDatabase
import com.omrscanner.app.data.lecturer.LecturerApi
import com.omrscanner.app.data.pythagoras.PythagorasApi
import org.opencv.android.OpenCVLoader

class OmrApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        if (!OpenCVLoader.initLocal()) Log.e("OmrApp", "OpenCV failed to load")
        container = AppContainer(this)
    }
}

/** Simple manual dependency container. */
class AppContainer(context: Context) {
    val db = AppDatabase.get(context)
    val settings = AppSettings(context)
    val files = FileStore(context)
    val exams = ExamRepository(db, files)
    val docs = DocRepository(db, files)

    /** Pythagoras: any website, since each exam carries its own address and token. */
    val pythagoras = PythagorasApi()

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
