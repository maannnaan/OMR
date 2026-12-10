package com.omrscanner.app.data

import android.net.Uri
import androidx.room.withTransaction
import com.omrscanner.app.data.bank.Paper
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.AppDatabase
import com.omrscanner.app.data.db.DocPageEntity
import com.omrscanner.app.data.db.DocumentEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.RemovalEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.data.lecturer.LecturerPaper
import com.omrscanner.app.data.lecturer.RosterEntry
import com.omrscanner.app.data.pythagoras.PythagorasException
import com.omrscanner.app.data.pythagoras.PythagorasExam
import com.omrscanner.app.data.pythagoras.PythagorasImport
import com.omrscanner.app.data.pythagoras.ResultRow
import com.omrscanner.app.data.pythagoras.ResultsResponse
import com.omrscanner.app.docs.Clean
import com.omrscanner.app.docs.ImageOps
import com.omrscanner.app.docs.Look
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.MarkCodec
import com.omrscanner.app.omr.NO_SET
import com.omrscanner.app.omr.OmrReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.io.File

class ExamRepository(private val db: AppDatabase, private val files: FileStore) {
    private val dao = db.exams()

    val bundles: Flow<List<ExamBundle>> = combine(dao.exams(), dao.students(), dao.keys(), dao.sheets(), dao.removals()) { exams, students, keys, sheets, removals ->
        exams.map { e ->
            ExamBundle(
                e, students.filter { it.examId == e.id }, keys.filter { it.examId == e.id }, sheets.filter { it.examId == e.id },
                removals.filter { it.examId == e.id },
            )
        }
    }

    /**
     * A new exam with its [students] (roll and name, the rolls written as its sheet has them), and an empty key
     * for each of [sets] (or the one key, without set codes).
     */
    suspend fun create(exam: ExamEntity, students: List<Pair<String, String>>, sets: List<String> = emptyList()): Long {
        val id = dao.insertExam(exam)
        setStudents(id, students)
        val blank = KeyCodec.encode(KeyCodec.blank(exam.questions))
        dao.upsertKeys(if (exam.setCode) sets.map { AnswerKeyEntity(id, it, blank) } else listOf(AnswerKeyEntity(id, NO_SET, blank)))
        return id
    }

    /** The exam's class list, [students] (roll and name) in their order, in place of the one it had. */
    suspend fun setStudents(examId: Long, students: List<Pair<String, String>>) = db.withTransaction {
        dao.clearStudents(examId)
        dao.insertStudents(students.map { (roll, name) -> StudentEntity(examId = examId, roll = roll, name = name.trim()) })
    }

    /** Saves layout changes; keys are resized when the question / option count changes. */
    suspend fun update(exam: ExamEntity) {
        val old = dao.exam(exam.id)
        dao.updateExam(exam)
        // two answers on one question now counted differently: a Pythagoras exam's marks go to the website again
        if (old != null && exam.pyExamCode != null && old.doubleRule != exam.doubleRule) dao.clearUploaded(exam.id)
        if (old != null && (old.questions != exam.questions || old.options != exam.options)) {
            val keys = dao.keysFor(exam.id).map { it.copy(answers = KeyCodec.encode(KeyCodec.fit(KeyCodec.decode(it.answers), exam.questions, exam.options)), source = null) }
            dao.upsertKeys(keys)
        }
        // Set codes on or off: the first set's answers carry over as the one key (or as set 101).
        if (old != null && old.setCode != exam.setCode) {
            val first = dao.keysFor(exam.id).sortedWith(compareBy({ it.setCode.length }, { it.setCode })).firstOrNull()
            dao.clearKeys(exam.id)
            dao.upsertKeys(
                listOf(
                    AnswerKeyEntity(
                        exam.id, if (exam.setCode) "101" else NO_SET,
                        first?.answers ?: KeyCodec.encode(KeyCodec.blank(exam.questions)), first?.source, first?.edited ?: false,
                    ),
                ),
            )
        }
        // A roll grid with more or fewer digits: the rolls are written to match it ("7" → "007").
        if (old != null && old.rollDigits != exam.rollDigits && exam.rollDigits > 0) {
            val students = dao.studentsFor(exam.id)
            val rolls = students.map { it.roll.trimStart('0').ifEmpty { "0" } }
            if (rolls.all { r -> r.all(Char::isDigit) && r.length <= exam.rollDigits }) {
                dao.clearStudents(exam.id)
                dao.insertStudents(students.zip(rolls) { s, r -> s.copy(id = 0, roll = r.padStart(exam.rollDigits, '0')) })
            }
        }
    }

    suspend fun delete(examId: Long) {
        dao.sheetsFor(examId).forEach { files.delete(it.imagePath) }
        // an exam deleted from the phone keeps its results on the website: only its sheets here go
        dao.clearSheets(examId); dao.clearKeys(examId); dao.clearStudents(examId); dao.clearRemovals(examId); dao.deleteExam(examId)
    }

    suspend fun saveKey(examId: Long, set: String, key: IntArray, source: String?, edited: Boolean) {
        dao.upsertKeys(listOf(AnswerKeyEntity(examId, set, KeyCodec.encode(key), source, edited)))
        // the marks made with it change, so on a Pythagoras exam that set's sheets go to the website again
        val e = dao.exam(examId) ?: return
        if (e.pyExamCode != null) { if (e.setCode) dao.clearUploadedForSet(examId, set) else dao.clearUploaded(examId) }
    }

    suspend fun deleteKey(examId: Long, set: String) = dao.deleteKey(examId, set)

    /** Brings in every set of a question-bank paper. Returns how many sets were written. */
    suspend fun applyPaper(exam: ExamEntity, paper: Paper): Int {
        val rows = if (exam.setCode) paper.sets.map { (set, ans) -> AnswerKeyEntity(exam.id, set, KeyCodec.encode(KeyCodec.fit(ans.toIntArray(), exam.questions, exam.options)), paper.code) }
        else listOf(AnswerKeyEntity(exam.id, NO_SET, KeyCodec.encode(KeyCodec.fit(paper.sets.values.first().toIntArray(), exam.questions, exam.options)), paper.code))
        dao.upsertKeys(rows)
        return rows.size
    }

    /**
     * Saves a sheet just read, under [roll] and [set]: what was read, or what the teacher put right on the scan
     * screen. [approved]: checked there by the teacher, so it isn't listed to check.
     */
    suspend fun addScan(examId: Long, r: OmrReader.Result, roll: String = r.roll, set: String = r.set, approved: Boolean = false): SheetEntity = withContext(Dispatchers.IO) {
        val s = newSheet(examId, r, roll, set, files.saveJpeg(r.image, "scans", 82), approved)
        s.copy(id = dao.insertSheet(s))
    }

    /**
     * Sheet [r] is roll [roll]'s, and [from], saved before with that roll, is another student's sheet with it
     * filled in: [r] is saved under the roll, at once, and [from] keeps its answers and photo but not the roll,
     * which becomes unread ("???"), so it's listed to check, to be given its own. Its result on the Pythagoras
     * website, if it went there, comes off, as for any corrected roll.
     */
    suspend fun takeRoll(examId: Long, r: OmrReader.Result, roll: String, set: String, from: SheetEntity, approved: Boolean = false): SheetEntity =
        withContext(Dispatchers.IO) {
            val path = files.saveJpeg(r.image, "scans", 82)
            db.withTransaction {
                dao.sheet(from.id)?.let { cur -> dao.updateSheet(cur.copy(roll = "?".repeat(roll.length), approved = false, uploadedAt = null).keepingSent()) }
                val s = newSheet(examId, r, roll, set, path, approved)
                s.copy(id = dao.insertSheet(s))
            }
        }

    private fun newSheet(examId: Long, r: OmrReader.Result, roll: String, set: String, path: String?, approved: Boolean) =
        SheetEntity(examId = examId, rollRead = r.roll, roll = roll, setRead = r.set, setCode = set, marks = MarkCodec.encode(r.marks),
            rollAlt = r.rollAlt, setAlt = r.setAlt, tilt = r.tilt, rotation = r.rotation, imagePath = path, approved = approved)

    /** Saves a sheet changed in review. A changed sheet goes to Lecturer.bd again with the next upload. */
    suspend fun updateSheet(s: SheetEntity) = db.withTransaction { dao.updateSheet(s.copy(uploadedAt = null).keepingSent()) }

    /**
     * This sheet with what the website holds for it as the database has it now: a screen's copy may be from
     * before a send, and saving it mustn't forget a result that's on the website.
     */
    private suspend fun SheetEntity.keepingSent(): SheetEntity =
        dao.sheet(id)?.let { cur -> copy(sentSet = cur.sentSet, sentRoll = cur.sentRoll, sentScannedAt = cur.sentScannedAt) } ?: this

    /** Records that these sheets, as they are now, are on Lecturer.bd. */
    suspend fun markUploaded(ids: List<Long>, at: Long) { if (ids.isNotEmpty()) dao.markUploaded(ids, at) }

    /**
     * Records which of [sent] (a sheet → the result that went for it) are on the Pythagoras website as they are
     * now. A sheet that changed while it was on its way (a bubble fixed, its roll or set, its set's answer key)
     * isn't, so it goes again.
     */
    suspend fun markSent(examId: Long, sent: Map<Long, ResultRow>, at: Long) = recordSent(examId, sent, emptyList(), null, at)

    /**
     * Records what one request to the Pythagoras website did: which of [sent] are there as they are now (see
     * [markSent]), which [gone] results it took off (only when [response] says it took removals: a website older
     * than this app doesn't, so they wait), and whether the results are published, as it said.
     */
    suspend fun recordSent(examId: Long, sent: Map<Long, ResultRow>, gone: List<Gone>, response: ResultsResponse?, at: Long) = db.withTransaction {
        val e = dao.exam(examId) ?: return@withTransaction
        val r = SentRecord.of(ExamBundle(e, dao.studentsFor(examId), dao.keysFor(examId), dao.sheetsFor(examId)), sent, gone, response)
        r.sentAs.forEach { (id, row) -> dao.markSentAs(id, at, row.setCode, row.rollNumber, row.scannedAt) }
        if (r.removalsDone.isNotEmpty()) dao.deleteRemovals(r.removalsDone)
        r.nothingThere.forEach { dao.clearSentAs(it) }
        r.publishAt?.let { dao.setPublishAt(examId, it) }
    }

    /** Whether students can see the exam's results, as the website just said: 0 hidden, else from that time. */
    suspend fun setPublishAt(examId: Long, at: Long) = dao.setPublishAt(examId, at)

    /** The students exactly as given (rolls already as the sheet's roll grid reads them), replacing the list. */
    suspend fun setRoster(examId: Long, roster: List<RosterEntry>) {
        dao.clearStudents(examId)
        dao.insertStudents(roster.map { StudentEntity(examId = examId, roll = it.roll, name = it.name) })
    }

    /**
     * Sets up an exam from a final Lecturer.bd paper: the answer sheet laid out as Lecturer.bd says,
     * its students by roll, and every set's key. A paper imported before opens its existing exam.
     */
    suspend fun importLecturerPaper(paper: LecturerPaper, date: String): Long {
        dao.examForPaper(paper.id)?.let { return it.id }
        val l = paper.layout
        val id = dao.insertExam(
            ExamEntity(
                title = paper.title, className = paper.code, date = date, questions = paper.questions, options = paper.options,
                labels = l.labels, language = l.language, rollDigits = l.rollDigits, setCode = l.setCode,
                institution = l.institution, remotePaperId = paper.id,
            ),
        )
        setRoster(id, paper.students)
        dao.exam(id)?.let { applyPaper(it, paper.asPaper()) }
        return id
    }
    /**
     * Sets up an exam from a Pythagoras exam: its sheet as the website prints it, every set's key, the class
     * list and the marking. Bringing in an exam that's already here updates it instead of making a second
     * one: new keys, marking and students, and every sheet to be sent again, since its marks may have changed.
     */
    /** What bringing in a Pythagoras exam did: the exam, and how many of its scanned sheets it marked that had waited for answers. */
    data class Imported(val id: Long, val newlyMarked: Int)

    /**
     * Sets up an exam from a Pythagoras exam, or — with [into] — brings a Pythagoras exam's answers into an
     * exam already on this phone (one made here, whose sheets may be scanned already). An exam that's here for
     * that Exam ID already is updated rather than made twice. Its sheets must have been read on the website's
     * sheet; then they're all marked with the new answers at once.
     */
    suspend fun importPythagoras(px: PythagorasExam, into: Long? = null): Imported {
        val e = px.exam
        val linked = dao.examForPythagoras(e.pyServer.orEmpty(), e.pyExamCode.orEmpty())
        if (into != null && linked != null && linked.id != into) {
            throw PythagorasException("Exam ${e.pyExamCode} is already on this phone as “${linked.title}”. Open that exam instead.")
        }
        val old = into?.let { dao.exam(it) } ?: linked
        val id: Long
        val before: Int
        if (old == null) {
            id = dao.insertExam(e)
            before = 0
        } else {
            id = old.id
            before = markable(id)
            update(PythagorasImport.into(old, e, dao.sheetsFor(id).size))
            dao.clearUploaded(id)
        }
        dao.clearKeys(id)
        dao.upsertKeys(px.keys.map { (set, key) -> AnswerKeyEntity(id, set, KeyCodec.encode(key), e.pyExamCode) })
        // no class list on the website: an exam here before keeps its own
        if (px.students.isNotEmpty() || old == null) setRoster(id, px.students.map { (roll, name) -> RosterEntry(roll, name) })
        return Imported(id, markable(id) - before)
    }

    /**
     * Starts a Pythagoras exam whose answers can't be fetched yet (see [PythagorasImport.waitingExam]). An exam
     * that's here for that Exam ID already opens as it is.
     */
    suspend fun startWaiting(e: ExamEntity): Long = dao.examForPythagoras(e.pyServer.orEmpty(), e.pyExamCode.orEmpty())?.id ?: dao.insertExam(e)

    /** How many of the exam's sheets can be marked: their set has a key with at least one answer. */
    suspend fun markable(examId: Long): Int {
        val e = dao.exam(examId) ?: return 0
        val keyed = dao.keysFor(examId).filter { k -> KeyCodec.decode(k.answers).any { it >= 0 } }.map { it.setCode }.toSet()
        return dao.sheetsFor(examId).count { (if (e.setCode) it.setCode else NO_SET) in keyed }
    }

    /**
     * Replaces a sheet's reading with a new scan of it: what was read and the photo; nothing sent yet, and not
     * approved unless [approved] (checked by the teacher on the scan screen). It goes under [roll] and [set]: by
     * default the new reading's, but a roll or set the teacher put right stays when the new scan reads it as the
     * old one did.
     */
    suspend fun rescan(
        old: SheetEntity, r: OmrReader.Result,
        roll: String = if (r.roll == old.rollRead) old.roll else r.roll,
        set: String = if (r.set == old.setRead) old.setCode else r.set,
        approved: Boolean = false,
    ): SheetEntity = withContext(Dispatchers.IO) {
        val path = files.saveJpeg(r.image, "scans", 82)
        files.delete(old.imagePath)
        val s = old.copy(
            rollRead = r.roll, roll = roll, setRead = r.set, setCode = set, marks = MarkCodec.encode(r.marks),
            rollAlt = r.rollAlt, setAlt = r.setAlt, tilt = r.tilt, rotation = r.rotation, imagePath = path,
            approved = approved, scannedAt = System.currentTimeMillis(), uploadedAt = null,
        )
        db.withTransaction { s.keepingSent().also { dao.updateSheet(it) } }
    }

    /** Deletes a scanned sheet. If its result is on the Pythagoras website, it's taken off there too, as soon as the website can be reached. */
    suspend fun deleteSheet(s: SheetEntity) {
        files.delete(s.imagePath)
        db.withTransaction { dao.sheet(s.id)?.let { removeSheet(it) } }
    }

    /**
     * Sheet [s] is roll [roll]'s, and [other], which has that roll, is the same student's sheet scanned before:
     * [other] is deleted (and taken off the website if it went there) and [s] takes the roll, at once, so no
     * two sheets ever share it.
     */
    suspend fun giveRoll(s: SheetEntity, roll: String, other: SheetEntity) {
        files.delete(other.imagePath)
        db.withTransaction {
            dao.sheet(other.id)?.let { removeSheet(it) }
            dao.updateSheet(s.copy(roll = roll, uploadedAt = null).keepingSent())
        }
    }

    /** Deletes [cur] inside a transaction, noting its result on the website, if it was sent, to be taken off. */
    private suspend fun removeSheet(cur: SheetEntity) {
        val set = cur.sentSet; val roll = cur.sentRoll
        if (set != null && roll != null) dao.insertRemoval(RemovalEntity(examId = cur.examId, setCode = set, roll = roll, scannedAt = cur.sentScannedAt ?: cur.scannedAt))
        dao.deleteSheet(cur.id)
    }

    /** results_<exam>.csv: roll, name, set, marks, percent, then one column per question. */
    suspend fun exportCsv(b: ExamBundle): File = withContext(Dispatchers.IO) {
        val labels = b.layout.optionLabels()
        val f = files.exportFile("results_${b.exam.title}.csv")
        f.bufferedWriter().use { w ->
            w.write("Roll,Name,Set,Score,Percent," + (1..b.n).joinToString(",") { "Q$it" }); w.newLine()
            b.sheets.sortedBy { it.roll }.forEach { s ->
                val sc = b.points(s)
                val ans = b.marks(s).joinToString(",") { m -> when { m.v >= 0 -> labels.getOrElse(m.v) { "?" }; m.v == -2 -> "*"; else -> "" } }
                w.write(listOf(s.roll, "\"${b.nameOf(s)}\"", s.setCode, sc?.let { fmtMarks(it) } ?: "", sc?.let { b.percentOf(it).toInt() }?.toString() ?: "", ans).joinToString(","))
                w.newLine()
            }
        }
        f
    }
}

data class DocWithPages(val doc: DocumentEntity, val pages: List<DocPageEntity>)

class DocRepository(private val db: AppDatabase, private val files: FileStore) {
    private val dao = db.docs()

    val documents: Flow<List<DocWithPages>> = combine(dao.documents(), dao.pages()) { docs, pages ->
        docs.map { d -> DocWithPages(d, pages.filter { it.docId == d.id }.sortedBy { it.position }) }
    }

    /** What a scan added: to which document, how many pages, and the ids of its document pages (not ID cards). */
    data class Imported(val docId: Long, val added: Int, val docPages: List<Long>)

    /**
     * Saves pages returned by the document scanner. In ID mode the first two images are the card's
     * front and back and become one page; otherwise each image is its own page.
     */
    suspend fun importScan(uris: List<Uri>, idCard: Boolean, intoDoc: Long?, title: String): Imported = withContext(Dispatchers.IO) {
        val paths = uris.mapNotNull { files.importUri(it, "docs") }
        val docId = intoDoc ?: dao.insertDoc(DocumentEntity(title = title))
        val start = dao.pagesFor(docId).size
        val pages = if (idCard && paths.size >= 2) {
            listOf(DocPageEntity(docId = docId, position = start, kind = "id", imagePath = paths[0], backImagePath = paths[1])) +
                paths.drop(2).mapIndexed { i, p -> DocPageEntity(docId = docId, position = start + 1 + i, kind = "doc", imagePath = p) }
        } else paths.mapIndexed { i, p -> DocPageEntity(docId = docId, position = start + i, kind = "doc", imagePath = p) }
        val ids = dao.insertPages(pages)
        Imported(docId, pages.size, pages.zip(ids).filter { (p, _) -> p.kind == "doc" }.map { it.second })
    }

    /**
     * Turns each of the pages [ids] upright where its text says for sure that it was scanned sideways or upside
     * down (see Orientation); returns how far each one turned was turned, in degrees clockwise. Only the turn is
     * written, so a page changed meanwhile (its look, say) keeps the change.
     */
    suspend fun turnUpright(ids: List<Long>): Map<Long, Int> = withContext(Dispatchers.Default) {
        val turned = LinkedHashMap<Long, Int>()
        for (id in ids) {
            val p = dao.page(id)?.takeIf { it.kind == "doc" } ?: continue
            val o = runCatching { ImageOps.orientation(p.imagePath) }.getOrNull() ?: continue
            if (!o.sure || o.turn == 0) continue
            dao.turnBy(id, o.turn)
            turned[id] = o.turn
        }
        turned
    }

    /** Takes back what [turnUpright] did ([turns], as it returned them), leaving any turn made by hand since. */
    suspend fun undoTurns(turns: Map<Long, Int>) = turns.forEach { (id, turn) -> dao.turnBy(id, 360 - turn) }

    /** A quarter turn clockwise. */
    suspend fun turn(page: DocPageEntity) = dao.turnBy(page.id, 90)

    suspend fun setLook(page: DocPageEntity, look: String) = dao.setFilter(page.id, look)

    /** Where the page is trimmed to on its picture (null: not trimmed) and how far it is straightened. */
    suspend fun setTrim(page: DocPageEntity, crop: String?, skew: Float) = dao.setTrim(page.id, crop, skew)

    /**
     * Retake: a new picture (two for an ID card: front and back) for [page], in the same place and the same
     * look. The old trim, straightening and turn belonged to the old picture, so they go.
     */
    suspend fun replacePicture(page: DocPageEntity, uris: List<Uri>): Boolean = withContext(Dispatchers.IO) {
        val paths = uris.mapNotNull { files.importUri(it, "docs") }
        if (paths.isEmpty()) return@withContext false
        val id = page.kind == "id" && paths.size >= 2
        val now = dao.page(page.id) ?: page
        dao.updatePages(listOf(now.copy(kind = if (id) "id" else "doc", imagePath = paths[0], backImagePath = if (id) paths[1] else null, rotation = 0, crop = null, skew = 0f)))
        files.delete(now.imagePath); files.delete(now.backImagePath)
        paths.drop(if (id) 2 else 1).forEach { files.delete(it) }
        true
    }

    /** Draws every page of [docId] in [look] (a Look id). */
    suspend fun setLookForAll(docId: Long, look: String) = dao.setFilterOf(docId, look)

    /**
     * Each of [pages] finished as a JPEG photo for sharing: the long side [maxDim] pixels, named after the
     * document ("Notes 1.jpg", …). Photos shared before are cleared out first.
     */
    suspend fun photos(pages: List<DocPageEntity>, name: String, maxDim: Int = 2000): List<File> = withContext(Dispatchers.Default) {
        val dir = files.cleanDir("photos")
        val base = name.ifBlank { "Page" }.replace(Regex("[\\\\/:*?\"<>|]+"), "-").take(60)
        pages.mapIndexedNotNull { i, p ->
            val m = runCatching { ImageOps.renderMat(p, maxDim) }.getOrNull() ?: return@mapIndexedNotNull null
            val f = File(dir, if (pages.size == 1) "$base.jpg" else "$base ${i + 1}.jpg")
            f.writeBytes(Clean.jpeg(m, 88))
            m.release()
            f
        }
    }

    suspend fun rename(doc: DocumentEntity, title: String) = dao.updateDoc(doc.copy(title = title))

    /** Writes the given order back as positions 0..n-1 (only the positions: nothing else of the pages changes). */
    suspend fun reorder(pages: List<DocPageEntity>) = db.withTransaction { pages.forEachIndexed { i, p -> dao.setPosition(p.id, i) } }

    suspend fun deletePage(p: DocPageEntity) {
        files.delete(p.imagePath); files.delete(p.backImagePath); dao.deletePage(p.id)
        reorder(dao.pagesFor(p.docId))
    }

    suspend fun deleteDoc(docId: Long) {
        dao.pagesFor(docId).forEach { files.delete(it.imagePath); files.delete(it.backImagePath) }
        dao.deletePagesOf(docId); dao.deleteDoc(docId)
    }

    /** The finished page if it was drawn lately: at once, without drawing it. */
    fun cachedThumbnail(p: DocPageEntity, maxDim: Int, look: Look = Look.of(p.filter)) = ImageOps.cachedPage(p, maxDim, look)

    /**
     * The finished page, its longer side [maxDim] pixels (see ImageOps.renderPage); null if its picture is gone.
     * Slow: call it off the main thread (the caller picks where, see AppViewModel.art).
     */
    fun thumbnail(p: DocPageEntity, maxDim: Int, look: Look = Look.of(p.filter)) = runCatching { ImageOps.renderPage(p, maxDim, look) }.getOrNull()

    /** The picture as scanned (for the trim screen). Slow, as [thumbnail]. */
    fun picture(p: DocPageEntity, maxDim: Int) = runCatching { ImageOps.renderPicture(p, maxDim) }.getOrNull()

    suspend fun findEdges(p: DocPageEntity) = withContext(Dispatchers.Default) { runCatching { ImageOps.findEdges(p) }.getOrNull() }

    suspend fun findSkew(p: DocPageEntity) = withContext(Dispatchers.Default) { runCatching { ImageOps.findSkew(p) }.getOrNull() }
}
