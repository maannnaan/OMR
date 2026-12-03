package com.omrscanner.app.ui

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.omrscanner.app.OmrApp
import com.omrscanner.app.data.DocWithPages
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.bank.Paper
import com.omrscanner.app.data.bank.PaperSummary
import com.omrscanner.app.data.db.DocPageEntity
import com.omrscanner.app.data.db.DocumentEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.lecturer.LecturerException
import com.omrscanner.app.data.lecturer.UploadSheet
import com.omrscanner.app.data.pythagoras.PythagorasException
import com.omrscanner.app.data.pythagoras.PythagorasImport
import com.omrscanner.app.data.pythagoras.ResultSync
import com.omrscanner.app.data.pythagoras.SyncLink
import com.omrscanner.app.data.pythagoras.host
import com.omrscanner.app.data.pythagoras.toPublishAt
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.docs.PageSize
import com.omrscanner.app.docs.PdfExporter
import com.omrscanner.app.docs.PdfQuality
import com.omrscanner.app.omr.OmrReader
import com.omrscanner.app.omr.SheetCode
import com.omrscanner.app.omr.SheetPdf
import com.omrscanner.app.omr.layout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One view model for the whole app; screens read state from it and call its actions. */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as OmrApp).container
    val settings = c.settings
    val files = c.files

    val bundles: StateFlow<List<ExamBundle>> = c.bundles
    /** How each Pythagoras exam's results stand on their way to the website (none: all there, or none to send). */
    val sending: StateFlow<Map<Long, ResultSync.State>> = c.sync.states
    val documents: StateFlow<List<DocWithPages>> = c.docs.documents.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun toast(msg: String) = Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()

    private fun io(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: Exception) { toast(e.message ?: "Something went wrong") }
    }

    // ── exams ───────────────────────────────────────────────
    /**
     * A new exam made here: students numbered 1, 2, 3… and one answer key per set (set codes 101, 102…;
     * one set needs no set-code grid on the sheet). The sheet's look can still change before printing.
     */
    fun createExam(title: String, questions: Int, options: Int, labels: String, students: Int, sets: Int, onCreated: (Long) -> Unit) = io {
        val date = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date())
        val exam = ExamEntity.draft(title, questions, options, labels, students, sets, settings.schoolName, date)
        val id = c.exams.create(exam, List(students) { "Student ${it + 1}" }, List(sets) { (101 + it).toString() })
        onCreated(id)
    }

    /** Whether there's a question bank to fill keys from: Lecturer.bd, or the teacher's own server. */
    val bankAvailable: Boolean get() = settings.lecturerSignedIn || settings.bankUrl.startsWith("http")
    fun updateExam(exam: ExamEntity) = io { c.exams.update(exam) }
    fun deleteExam(id: Long) = io { c.exams.delete(id); toast("Exam deleted") }
    fun setStudents(b: ExamBundle, names: List<String>) = io { c.exams.setStudents(b.exam.id, b.exam.rollDigits, names); toast("${names.size} students saved") }

    /** Key answers are saved one after another, in the order they were tapped. */
    private val keyWrites = Mutex()
    fun saveKey(examId: Long, set: String, key: IntArray, source: String? = null, edited: Boolean = false) =
        io { keyWrites.withLock { c.exams.saveKey(examId, set, key, source, edited) } }
    fun deleteKey(examId: Long, set: String) = io { c.exams.deleteKey(examId, set) }

    suspend fun searchBank(q: String): List<PaperSummary> = withContext(Dispatchers.IO) { c.bank.search(q) }
    /** Copies every set's answers from a question-bank paper; [done] gets how many sets, and how many waiting sheets that marked. */
    fun fetchPaper(exam: ExamEntity, p: PaperSummary, done: (sets: Int, marked: Int) -> Unit) = io {
        val paper: Paper = withContext(Dispatchers.IO) { c.bank.paper(p.id) }
        val before = c.exams.markable(exam.id)
        val n = c.exams.applyPaper(exam, paper)
        done(n, c.exams.markable(exam.id) - before)
    }

    /** How many sheets of the exam can be marked now (their set has answers): to tell the teacher what a new key marked. */
    suspend fun markable(examId: Long): Int = c.exams.markable(examId)

    // ── Lecturer.bd ─────────────────────────────────────────
    /** Runs a Lecturer.bd call; if it says the session is gone, the app signs out too. */
    private suspend fun <T> lecturer(block: suspend () -> T): T = try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: LecturerException) {
        if (e.signedOut) settings.lecturerSignOut()
        throw e
    }

    fun lecturerSignIn(identifier: String, password: String, done: (Boolean) -> Unit) = viewModelScope.launch {
        try {
            val r = lecturer { c.lecturer.login(identifier.trim(), password) }
            settings.lecturerSignIn(r.token, r.teacher.name)
            toast("Signed in to Lecturer.bd as ${r.teacher.name}")
            done(true)
        } catch (e: Exception) {
            toast(e.message ?: "Couldn't sign in")
            done(false)
        }
    }

    fun lecturerSignOut() = viewModelScope.launch {
        withContext(Dispatchers.IO) { c.lecturer.logout() }
        settings.lecturerSignOut()
        toast("Signed out of Lecturer.bd")
    }

    suspend fun searchLecturer(q: String): List<PaperSummary> = lecturer { c.lecturer.search(q) }

    /** Sets up an exam from a Lecturer.bd paper (or opens the one made from it before). */
    fun importLecturerPaper(p: PaperSummary, opened: (Long) -> Unit, failed: () -> Unit) = viewModelScope.launch {
        try {
            val paper = lecturer { c.lecturer.lecturerPaper(p.id) }
            opened(c.exams.importLecturerPaper(paper, SimpleDateFormat("MMM d", Locale.getDefault()).format(Date())))
        } catch (e: Exception) {
            toast(e.message ?: "Couldn't import the paper")
            failed()
        }
    }

    /**
     * Sends the exam's checked sheets that Lecturer.bd doesn't have yet (in batches), then says what
     * happened: how many were saved there, and which were refused and why.
     */
    fun uploadResults(b: ExamBundle, done: (String?) -> Unit) = viewModelScope.launch {
        val paperId = b.exam.remotePaperId ?: return@launch done(null)
        val sending = b.toUpload
        if (sending.isEmpty()) { toast("Nothing new to upload"); return@launch done(null) }
        var saved = 0
        val refused = mutableListOf<String>()
        try {
            sending.chunked(200).forEach { batch ->
                val r = lecturer { c.lecturer.upload(paperId, batch.map { UploadSheet(it.roll, it.setCode, it.marks, it.scannedAt) }) }
                c.exams.markUploaded(batch.zip(r.sheets).filter { (_, result) -> result.ok }.map { (sheet, _) -> sheet.id }, System.currentTimeMillis())
                saved += r.saved
                r.sheets.filterNot { it.ok }.forEach {
                    refused += "Roll ${it.roll}: " + when (it.error) {
                        "roll" -> "the roll can't be read"
                        "set" -> "that set code isn't on the paper"
                        "marks" -> "the marks can't be read"
                        else -> "refused"
                    }
                }
            }
            done(
                "$saved sheet${if (saved == 1) "" else "s"} uploaded to Lecturer.bd." +
                    if (refused.isEmpty()) "" else "\n\nNot uploaded (fix these in review, then upload again):\n" + refused.joinToString("\n"),
            )
        } catch (e: Exception) {
            toast(e.message ?: "Upload failed")
            done(if (saved > 0) "$saved sheets uploaded before the connection failed. Upload again for the rest." else null)
        }
    }

    // ── Pythagoras ──────────────────────────────────────────
    /**
     * Sets up an exam from a Pythagoras exam (its answer keys, marking, class list and sheet), or brings an
     * exam here before up to date; with [into], brings the Pythagoras exam's answers into that exam on the
     * phone. Either way the sheets already scanned are marked at once: [opened] gets the exam and how many
     * of them waited for these answers. [failed] gets why not, and whether scanning can go ahead without
     * the answers (no internet, say). The website becomes the one an Exam ID is looked up on next time.
     */
    fun importPythagoras(link: SyncLink, into: Long? = null, opened: (id: Long, marked: Int) -> Unit, failed: (String, canWait: Boolean) -> Unit) = viewModelScope.launch {
        try {
            val bundle = withContext(Dispatchers.IO) { c.pythagoras.keys(link) }
            val px = PythagorasImport.exam(bundle, link, settings.schoolName, today())
            val r = c.exams.importPythagoras(px, into)
            settings.pythagorasUrl = link.server
            opened(r.id, r.newlyMarked)
        } catch (e: Exception) {
            failed(e.message ?: "Couldn't get the exam from Pythagoras", (e as? PythagorasException)?.canWait ?: false)
        }
    }

    /** An exam's answers from the Pythagoras exam it's linked to: fetched again, and its sheets marked. */
    fun getPythagorasAnswers(b: ExamBundle, done: () -> Unit) {
        val e = b.exam
        val link = SyncLink(e.pyServer ?: return done(), e.pyExamCode ?: return done(), e.pyToken ?: return done())
        importPythagoras(
            link, into = e.id,
            opened = { _, marked -> done(); toast(if (marked > 0) "Answers in: ${plural(marked, "sheet")} marked" else "Answers from ${host(link.server)} are up to date") },
            failed = { msg, _ -> done(); toast(msg) },
        )
    }

    /**
     * Starts a Pythagoras exam whose answers can't be fetched now: its sheets are scanned at once and marked
     * when the answers come (Get the answers, on its page). [questions] and [options] say its sheet until the
     * first one scanned says it itself.
     */
    fun startPythagorasLater(link: SyncLink, questions: Int, options: Int, bangla: Boolean, opened: (Long) -> Unit) = io {
        val id = c.exams.startWaiting(PythagorasImport.waitingExam(link, questions, options, bangla, settings.schoolName, today()))
        settings.pythagorasUrl = link.server
        opened(id)
    }

    /**
     * A sheet's own layout code, for an exam started before its answers came whose sheet was a guess: nothing
     * scanned or keyed depends on it yet, so the exam takes the printed sheet's layout.
     */
    fun takeSheetLayout(e: ExamEntity, r: SheetCode.Read) = io {
        c.exams.update(e.copy(questions = r.questions, options = r.options, rollDigits = r.rollDigits, setCode = r.setCode, nameFields = r.nameFields))
        toast("Set to the sheet: ${plural(r.questions, "question")} of ${r.options} choices")
    }

    private fun today() = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date())

    /**
     * Sends the exam's checked sheets that the website doesn't have yet now, as the teacher asked (they go by
     * themselves too, see [ResultSync]), then says what happened. The website keeps one result per set code
     * and roll, so a sheet sent again replaces its earlier result.
     */
    fun sendToPythagoras(b: ExamBundle, done: (String?) -> Unit) = viewModelScope.launch {
        val site = b.exam.pyServer?.let { host(it) } ?: "the website"
        when (val r = c.sync.sendNow(b.exam.id)) {
            ResultSync.Outcome.Nothing -> { toast("Nothing new to send"); done(null) }
            is ResultSync.Outcome.Failed -> { toast(r.message); done(null) }
            is ResultSync.Outcome.Sent -> done(
                "${plural(r.count, "result")} sent to $site.\n\n" +
                    "Students see theirs at $site/result with the Exam ID ${b.exam.pyExamCode}, their set code and roll, once the exam's results are published on the website.",
            )
        }
    }

    /** Publishes the exam's results on the website now, so students can see theirs; [done] once the website has answered. */
    fun publishResults(b: ExamBundle, done: () -> Unit) = viewModelScope.launch {
        val e = b.exam
        val server = e.pyServer; val code = e.pyExamCode; val token = e.pyToken
        if (server == null || code == null || token == null) return@launch done()
        try {
            c.pythagoras.publish(server, code, token, on = true).toPublishAt()?.let { c.exams.setPublishAt(e.id, it) }
            toast("Published: students can see their results at ${host(server)}/result")
        } catch (ex: Exception) {
            toast(ex.message ?: "Couldn't publish the results")
        }
        done()
    }

    /** A sheet scanned again: its new reading replaces the old one. */
    suspend fun rescan(old: SheetEntity, r: OmrReader.Result): SheetEntity = c.exams.rescan(old, r)

    suspend fun saveScan(examId: Long, r: OmrReader.Result): SheetEntity = c.exams.addScan(examId, r)
    private val sheetWrites = Mutex()
    fun updateSheet(s: SheetEntity) = io { sheetWrites.withLock { c.exams.updateSheet(s) } }
    fun deleteSheet(s: SheetEntity) = io { c.exams.deleteSheet(s) }

    fun shareResults(b: ExamBundle) = io { files.share(c.exams.exportCsv(b), "text/csv", "Share results") }

    /** The printable OMR sheets, one A4 page per student, then [then] with the PDF. */
    private fun sheetPdf(exam: ExamEntity, copies: Int, then: (File) -> Unit) = io {
        val f = files.exportFile("${exam.title} - OMR sheets.pdf")
        withContext(Dispatchers.Default) { SheetPdf.write(exam.layout(), copies.coerceAtLeast(1), f) }
        then(f)
    }

    /** Android's print dialog for the sheets (it can also save them as a PDF). */
    fun printSheets(activity: android.content.Context, b: ExamBundle) = sheetPdf(b.exam, b.copies) { files.print(activity, it, b.exam.title) }

    /** The sheets as a PDF to send on, e.g. to a print shop. */
    fun shareSheets(b: ExamBundle) = sheetPdf(b.exam, b.copies) { files.share(it, "application/pdf", "Send the OMR sheets") }

    /** One sheet per student; one page when there's no class list (the print dialog sets how many). */
    private val ExamBundle.copies get() = if (openRoll) 1 else total

    // ── documents ───────────────────────────────────────────
    fun importScan(uris: List<Uri>, idCard: Boolean, intoDoc: Long?, opened: (Long) -> Unit) = io {
        if (uris.isEmpty()) return@io
        val stamp = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date())
        val title = if (idCard) "ID card — front & back" else "Scan $stamp"
        val id = c.docs.importScan(uris, idCard, intoDoc, title)
        if (idCard && uris.size < 2) toast("Only one side was scanned — saved as a normal page")
        opened(id)
    }
    fun renameDoc(d: DocumentEntity, t: String) = io { c.docs.rename(d, t) }
    fun reorder(pages: List<DocPageEntity>) = io { c.docs.reorder(pages) }
    fun updatePage(p: DocPageEntity) = io { c.docs.updatePage(p) }
    fun deletePage(p: DocPageEntity) = io { c.docs.deletePage(p) }
    fun deleteDoc(id: Long) = io { c.docs.deleteDoc(id); toast("Document deleted") }
    suspend fun thumbnail(p: DocPageEntity, maxDim: Int) = c.docs.thumbnail(p, maxDim)

    fun exportPdf(pages: List<DocPageEntity>, name: String, size: PageSize, quality: PdfQuality, numbers: Boolean, action: String) = io {
        val out: File = files.exportFile(name.ifBlank { "Scan" }.removeSuffix(".pdf") + ".pdf")
        withContext(Dispatchers.Default) { PdfExporter.export(pages, out, size, quality, numbers) }
        when (action) {
            "save" -> toast("Saved to " + files.saveToDownloads(out, "application/pdf"))
            "open" -> files.open(out, "application/pdf")
            else -> files.share(out, "application/pdf", "Share PDF")
        }
    }
}
