package com.omrscanner.app.ui

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.omrscanner.app.OmrApp
import com.omrscanner.app.data.DocWithPages
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.ExamChoices
import com.omrscanner.app.data.ResultSheet
import com.omrscanner.app.data.ResultSheetPdf
import com.omrscanner.app.data.StudentLines
import com.omrscanner.app.data.bank.Paper
import com.omrscanner.app.data.bank.PaperSummary
import com.omrscanner.app.data.db.DocPageEntity
import com.omrscanner.app.data.db.DocumentEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.data.lecturer.LecturerException
import com.omrscanner.app.data.lecturer.UploadSheet
import com.omrscanner.app.data.pythagoras.PythagorasException
import com.omrscanner.app.data.pythagoras.PythagorasImport
import com.omrscanner.app.data.pythagoras.ResultSync
import com.omrscanner.app.data.pythagoras.SyncLink
import com.omrscanner.app.data.pythagoras.host
import com.omrscanner.app.data.pythagoras.toPublishAt
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.docs.PageArt
import com.omrscanner.app.docs.Look
import com.omrscanner.app.docs.PageSize
import com.omrscanner.app.docs.PdfExporter
import com.omrscanner.app.docs.PdfQuality
import com.omrscanner.app.docs.Quad
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlin.math.abs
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
     * A new exam made here, with one answer key per set (set codes 101, 102…; one set needs no set-code grid on
     * the sheet): its students numbered 1, 2, 3…, or [copyFrom]'s class list, rolls and names. Make an exam
     * starts from these choices next time. The sheet's look can still change before printing.
     */
    fun createExam(
        title: String, questions: Int, options: Int, labels: String, students: Int, sets: Int, copyFrom: List<StudentEntity>? = null,
        onCreated: (Long) -> Unit,
    ) = io {
        val date = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date())
        val draft = ExamEntity.draft(title, questions, options, labels, students, sets, settings.schoolName, date)
        val (exam, list) = if (copyFrom != null) {
            val (digits, copied) = StudentLines.copyOf(copyFrom)
            draft.copy(rollDigits = digits) to copied
        } else draft to List(students) { i -> (i + 1).toString().padStart(draft.rollDigits, '0') to "Student ${i + 1}" }
        val id = c.exams.create(exam, list, List(sets) { (101 + it).toString() })
        settings.lastExam = ExamChoices(questions, options, labels, sets, list.size)
        onCreated(id)
    }

    /** Whether there's a question bank to fill keys from: Lecturer.bd, or the teacher's own server. */
    val bankAvailable: Boolean get() = settings.lecturerSignedIn || settings.bankUrl.startsWith("http")
    fun updateExam(exam: ExamEntity) = io { c.exams.update(exam) }
    fun deleteExam(id: Long) = io { c.exams.delete(id); toast("Exam deleted") }
    /** The exam's class list as the teacher typed or pasted it (see [StudentLines]): roll and name, in order. */
    fun setStudents(b: ExamBundle, students: List<Pair<String, String>>) = io {
        c.exams.setStudents(b.exam.id, students); toast("${plural(students.size, "student")} saved")
    }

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

    /** A sheet scanned again from its review: its new reading replaces the old one, under [roll] and [set]. */
    suspend fun rescan(old: SheetEntity, r: OmrReader.Result, roll: String, set: String): SheetEntity = c.exams.rescan(old, r, roll, set)

    /**
     * Saves a sheet from the scan screen under [roll] and [set], then [then] with it (null if it couldn't be saved,
     * said in a toast). With [replace] it takes that sheet's place: the same student's earlier scan. With [from] it
     * takes that sheet's roll: another student's sheet with this roll filled in, which is listed to check (see
     * ExamRepository.takeRoll). [approved]: checked by the teacher on the scan screen. It's saved even if the
     * screen closes meanwhile.
     */
    fun saveScan(
        examId: Long, r: OmrReader.Result, roll: String, set: String, replace: SheetEntity? = null, approved: Boolean = false,
        from: SheetEntity? = null, then: (SheetEntity?) -> Unit = {},
    ) =
        viewModelScope.launch {
            val s = try {
                when {
                    replace != null -> c.exams.rescan(replace, r, roll, set, approved)
                    from != null -> c.exams.takeRoll(examId, r, roll, set, from, approved)
                    else -> c.exams.addScan(examId, r, roll, set, approved)
                }
            } catch (e: Exception) {
                toast(e.message ?: "Couldn't save the sheet"); null
            }
            then(s)
        }
    private val sheetWrites = Mutex()
    fun updateSheet(s: SheetEntity) = io { sheetWrites.withLock { c.exams.updateSheet(s) } }
    fun deleteSheet(s: SheetEntity) = io { c.exams.deleteSheet(s) }
    /** Sheet [s] is roll [roll]'s: [other], the same student's earlier sheet with that roll, is deleted. */
    fun giveRoll(s: SheetEntity, roll: String, other: SheetEntity) = io { sheetWrites.withLock { c.exams.giveRoll(s, roll, other) } }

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

    /** The result sheet as a PDF, then [then] with it. */
    private fun resultPdf(sheet: ResultSheet, then: suspend (File) -> Unit) = io {
        val f = files.exportFile("${sheet.title} - Result sheet.pdf")
        withContext(Dispatchers.Default) { ResultSheetPdf.write(sheet, f) }
        then(f)
    }

    fun shareResultSheet(sheet: ResultSheet) = resultPdf(sheet) { files.share(it, "application/pdf", "Share the result sheet") }

    /** Android's print dialog for the result sheet (it can also save it as a PDF). */
    fun printResultSheet(activity: android.content.Context, sheet: ResultSheet) = resultPdf(sheet) { files.print(activity, it, "${sheet.title} result sheet") }

    fun saveResultSheet(sheet: ResultSheet) = resultPdf(sheet) { toast("Saved to " + withContext(Dispatchers.IO) { files.saveToDownloads(it, "application/pdf") }) }

    // ── documents ───────────────────────────────────────────
    /** Page pictures for the document screens, drawn off the main thread, a few at a time so scrolling stays smooth. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val art: PageArt = object : PageArt {
        private val drawing = Dispatchers.Default.limitedParallelism(3)
        override fun cached(page: DocPageEntity, maxDim: Int, look: Look) = c.docs.cachedThumbnail(page.copy(rotation = 0), maxDim, look)
        override suspend fun render(page: DocPageEntity, maxDim: Int, look: Look) = withContext(drawing) { c.docs.thumbnail(page.copy(rotation = 0), maxDim, look) }
        override suspend fun picture(page: DocPageEntity, maxDim: Int) = withContext(drawing) { c.docs.picture(page, maxDim) }
    }

    /**
     * What the last scan did, for the banner on the document it went into: how many pages it added, whether they
     * are still being checked for which way up they are, and those turned upright (Undo turns them back).
     */
    data class ScanNote(val docId: Long, val added: Int, val checking: Boolean, val turned: Map<Long, Int> = emptyMap())

    var scanNote by mutableStateOf<ScanNote?>(null)
        private set

    /**
     * Pages from the document scanner: saved, the document opened at once, and then each page checked for which
     * way up it is and turned upright if it was scanned sideways or upside down (when the setting is on).
     */
    fun importScan(uris: List<Uri>, idCard: Boolean, intoDoc: Long?, opened: (Long) -> Unit) = io {
        if (uris.isEmpty()) return@io
        val stamp = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date())
        val title = if (idCard && uris.size >= 2) "ID card" else "Scan $stamp"
        val r = c.docs.importScan(uris, idCard, intoDoc, title)
        if (idCard && uris.size < 2) toast("Only one side was scanned, so it's saved as a normal page")
        opened(r.docId)
        if (!settings.autoTurn || r.docPages.isEmpty()) return@io
        scanNote = ScanNote(r.docId, r.added, checking = true)
        val turned = c.docs.turnUpright(r.docPages)
        if (scanNote?.docId == r.docId) scanNote = if (turned.isEmpty()) null else ScanNote(r.docId, r.added, checking = false, turned = turned)
    }

    fun undoTurns() {
        val note = scanNote ?: return
        scanNote = null
        io { c.docs.undoTurns(note.turned) }
    }

    fun dismissScanNote() { scanNote = null }

    /** A page scanned again: its new picture takes the old one's place (and look), turned upright if need be. */
    fun retake(p: DocPageEntity, uris: List<Uri>) = io {
        if (uris.isEmpty() || !c.docs.replacePicture(p, uris)) return@io
        val turned = settings.autoTurn && c.docs.turnUpright(listOf(p.id)).isNotEmpty()
        toast(if (turned) "New picture in, turned upright" else "New picture in")
    }

    fun renameDoc(d: DocumentEntity, t: String) = io { c.docs.rename(d, t) }
    fun reorder(pages: List<DocPageEntity>) = io { c.docs.reorder(pages) }
    fun setLook(p: DocPageEntity, look: Look) = io { c.docs.setLook(p, look.id) }
    fun setLookForAll(docId: Long, look: Look) = io { c.docs.setLookForAll(docId, look.id); toast("Every page is ${look.label} now") }
    fun turn(p: DocPageEntity) = io { c.docs.turn(p) }

    /** The page trimmed to [crop] (on its picture as scanned; null or the whole picture: not trimmed) and straightened [skew]°. */
    fun saveTrim(p: DocPageEntity, crop: Quad?, skew: Float) = io {
        c.docs.setTrim(p, crop?.takeUnless { it.isFull() }?.encode(), if (abs(skew) < 0.05f) 0f else skew)
    }

    /** Where the page's edges are on its picture as scanned, found again; null if none can be trusted. */
    suspend fun findEdges(p: DocPageEntity): Quad? = c.docs.findEdges(p)

    /** The straightening that lays the page's lines of text level once trimmed as [p] says. */
    suspend fun findSkew(p: DocPageEntity): Float? = c.docs.findSkew(p)

    fun deletePage(p: DocPageEntity) = io { c.docs.deletePage(p) }
    fun deleteDoc(id: Long) = io { c.docs.deleteDoc(id); toast("Document deleted") }

    /** What the PDF of [pages] will weigh at each quality, measured on a few of its pages. */
    suspend fun estimatePdf(pages: List<DocPageEntity>, size: PageSize, numbers: Boolean): Map<PdfQuality, Long> =
        withContext(Dispatchers.Default) { runCatching { PdfExporter.estimate(pages, size, numbers) }.getOrDefault(emptyMap()) }

    /** Makes the PDF, then shares it, saves it to Downloads ("save") or opens it ("open"), saying how big it came out. */
    fun exportPdf(pages: List<DocPageEntity>, name: String, size: PageSize, quality: PdfQuality, numbers: Boolean, action: String, done: () -> Unit = {}) = viewModelScope.launch {
        try {
            val out: File = files.exportFile(name.ifBlank { "Scan" }.removeSuffix(".pdf") + ".pdf")
            val bytes = withContext(Dispatchers.Default) { PdfExporter.export(pages, out, size, quality, numbers, name.ifBlank { null }) }
            when (action) {
                "save" -> toast("Saved · ${fileSize(bytes)} · " + withContext(Dispatchers.IO) { files.saveToDownloads(out, "application/pdf") })
                "open" -> files.open(out, "application/pdf")
                else -> files.share(out, "application/pdf", "Share PDF · ${fileSize(bytes)}")
            }
        } catch (e: Exception) {
            toast(e.message ?: "Couldn't make the PDF")
        }
        done()
    }

    /** The pages as photos (JPG), for chats that show pictures better than a PDF. */
    fun sharePhotos(pages: List<DocPageEntity>, name: String, done: () -> Unit = {}) = viewModelScope.launch {
        try {
            val photos = c.docs.photos(pages, name)
            if (photos.isNotEmpty()) files.shareAll(photos, "image/jpeg", "Share ${plural(photos.size, "photo")}")
        } catch (e: Exception) {
            toast(e.message ?: "Couldn't make the photos")
        }
        done()
    }
}

/** "640 KB", "1.2 MB". */
fun fileSize(bytes: Long): String = when {
    bytes >= 1000L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
    else -> "${(bytes + 1023) / 1024} KB"
}
