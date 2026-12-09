package com.omrscanner.app

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.fmtMarks
import com.omrscanner.app.data.pythagoras.KeyBundle
import com.omrscanner.app.data.pythagoras.PythagorasApi
import com.omrscanner.app.data.pythagoras.PythagorasException
import com.omrscanner.app.data.pythagoras.PythagorasImport
import com.omrscanner.app.data.pythagoras.SyncLink
import com.omrscanner.app.data.pythagoras.normalizeServer
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.MarkCodec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

/**
 * Pythagoras: the Sync QR's link, the answer-key bundle the website sends (its src/lib/omr/keyBundle.ts)
 * as this app's exam, the marks the website shows, and the rows its results feed takes
 * (src/app/api/omr/results/route.ts), against a stand-in for the website.
 */
class PythagorasTest {
    private val gson = Gson()

    @Test fun readsTheSyncQrLink() {
        assertEquals(SyncLink("https://pythagoras.bd", "MATH2026", "abc123def456"), SyncLink.parse("https://pythagoras.bd/api/omr/keys?examCode=MATH2026&token=abc123def456"))
        assertEquals(SyncLink("https://site.bd/school", "X-1", "t k"), SyncLink.parse(" https://site.bd/school/api/omr/keys?examCode=X-1&token=t%20k "))
        assertEquals("http://192.168.0.5:3000", SyncLink.parse("http://192.168.0.5:3000/api/omr/keys?examCode=A&token=b")!!.server)
        assertNull(SyncLink.parse("MATH2026"))
        assertNull(SyncLink.parse("https://pythagoras.bd/api/omr/keys?examCode=MATH2026"))
        assertNull(SyncLink.parse("PYTHAGORAS.BD/30X4"))
        assertEquals("https://pythagoras.bd", normalizeServer("pythagoras.bd/"))
        assertEquals("http://localhost:3000", normalizeServer("localhost:3000"))
        assertEquals("https://a.b", normalizeServer(" https://a.b// "))
    }

    private val link = SyncLink("https://pythagoras.bd", "MATH2026", "abc123")

    private fun bundle(json: String) = gson.fromJson(json, KeyBundle::class.java)

    private val bangla = """{"schema":"omr-keys-v1","examCode":"MATH2026","title":"সাপ্তাহিক পরীক্ষা","numQuestions":4,"optionsPerQuestion":4,
        "marksCorrect":1,"marksWrong":0.25,"sets":[{"setCode":"001","answerKey":[1,1,3,0]},{"setCode":"2","answerKey":[0,9,2]}],
        "className":"Class 9","students":[{"roll":"7","name":"Rahim Uddin"},{"roll":"012","name":"Karim Ali"},{"roll":"7","name":"twin"}],
        "sheet":{"rollDigits":3,"setCode":true,"nameFields":true,"labels":"BANGLA","language":"Bangla"}}"""

    @Test fun anExamFromTheWebsiteIsSetUpWithItsOwnSheet() {
        val px = PythagorasImport.exam(bundle(bangla), link, "Dhaka Ideal School", "Dec 2")
        val e = px.exam
        assertEquals("সাপ্তাহিক পরীক্ষা", e.title)
        assertEquals("Class 9", e.className)
        assertEquals(4, e.questions); assertEquals(4, e.options)
        assertEquals("BANGLA", e.labels); assertEquals("Bangla", e.language)
        assertEquals(3, e.rollDigits); assertTrue(e.setCode); assertTrue(e.nameFields)
        assertEquals("Dhaka Ideal School", e.institution)
        assertEquals(link.server, e.pyServer); assertEquals("MATH2026", e.pyExamCode); assertEquals("abc123", e.pyToken)
        assertEquals(1.0, e.marksRight!!, 0.0); assertEquals(0.25, e.marksWrong!!, 0.0)
        // set codes as the sheet's 3-digit grid reads them; a key too short or out of range leaves that answer unset
        assertEquals(setOf("001", "002"), px.keys.keys)
        assertArrayEquals(intArrayOf(1, 1, 3, 0), px.keys["001"])
        assertArrayEquals(intArrayOf(0, -1, 2, -1), px.keys["002"])
        // rolls padded the same way, one student per roll
        assertEquals(listOf("007" to "Rahim Uddin", "012" to "Karim Ali"), px.students)
    }

    @Test fun anOlderExamWithoutSheetDetailsGetsTheWebsitesUsualSheet() {
        val px = PythagorasImport.exam(bundle("""{"schema":"omr-keys-v1","examCode":"OLD1","title":"","numQuestions":30,"optionsPerQuestion":4,"marksCorrect":2,"marksWrong":0,"sets":[{"setCode":"001","answerKey":[]}]}"""), link, "", "")
        val e = px.exam
        assertEquals("Exam OLD1", e.title)
        assertEquals("ABC", e.labels); assertEquals("English", e.language)
        assertEquals(3, e.rollDigits); assertTrue(e.setCode); assertTrue(e.nameFields)
        assertEquals(2.0, e.marksRight!!, 0.0)
        assertTrue(px.students.isEmpty())
    }

    @Test fun refusesWhatCantBeAnExamHere() {
        fun refused(json: String, msg: String, canWait: Boolean = false) = try {
            PythagorasImport.exam(bundle(json), link, "", ""); fail("should refuse")
        } catch (e: PythagorasException) {
            assertTrue(e.message, e.message!!.contains(msg)); assertEquals(e.message, canWait, e.canWait)
        }
        refused("""{"schema":"omr-keys-v2","examCode":"A","numQuestions":4,"optionsPerQuestion":4,"sets":[{"setCode":"001","answerKey":[0]}]}""", "format this app doesn't read")
        // no answers on the website yet: the sheets can be scanned first
        refused("""{"schema":"omr-keys-v1","examCode":"A","numQuestions":4,"optionsPerQuestion":4,"sets":[]}""", "no answers saved on the website yet", canWait = true)
        refused("""{"schema":"omr-keys-v1","examCode":"A","numQuestions":120,"optionsPerQuestion":4,"sets":[{"setCode":"001","answerKey":[0]}]}""", "120 questions")
        refused("""{"schema":"omr-keys-v1","examCode":"A","numQuestions":100,"optionsPerQuestion":6,"sets":[{"setCode":"001","answerKey":[0]}]}""", "at most 82 fit")
    }

    /** Without the answers (no internet, say), an exam can start on the website's usual sheet, linked to its Exam ID, with no key. */
    @Test fun anExamCanStartBeforeItsAnswersCome() {
        val e = PythagorasImport.waitingExam(link, 25, 4, bangla = true, school = "Dhaka Ideal School", date = "Dec 2")
        assertEquals("Exam MATH2026", e.title)
        assertEquals(25, e.questions); assertEquals(4, e.options)
        assertEquals("BANGLA", e.labels); assertEquals("Bangla", e.language)
        assertEquals(3, e.rollDigits); assertTrue(e.setCode); assertTrue(e.nameFields)
        assertEquals(link.server, e.pyServer); assertEquals("MATH2026", e.pyExamCode); assertEquals("abc123", e.pyToken)
        // its sheets wait for the answers, then the answers come with the real name and marking
        val came = PythagorasImport.exam(bundle(bangla), link, "", "")
        val merged = PythagorasImport.into(e.copy(id = 9, questions = 4), came.exam, scanned = 3)
        assertEquals(9, merged.id)
        assertEquals("সাপ্তাহিক পরীক্ষা", merged.title)
        assertEquals(0.25, merged.marksWrong!!, 0.0)
        assertEquals("Dhaka Ideal School", merged.institution)
    }

    /**
     * An exam made on the phone gets a Pythagoras exam's answers later: it keeps its own name, date, class and
     * marking rule, and takes the website's link, marks and sheet. Not when its sheets were read on another sheet.
     */
    @Test fun answersFromTheWebsiteComeIntoAnExamOnThePhone() {
        val mine = ExamEntity(id = 5, title = "Physics weekly", className = "Class 9 B", date = "Nov 30", questions = 4, options = 4, rollDigits = 3,
            setCode = true, nameFields = true, institution = "Dhaka Ideal School", doubleRule = "review", createdAt = 42)
        val site = PythagorasImport.exam(bundle(bangla), link, "", "").exam
        val e = PythagorasImport.into(mine, site, scanned = 12)
        assertEquals(5, e.id); assertEquals(42, e.createdAt)
        assertEquals("Physics weekly", e.title); assertEquals("Class 9", e.className)   // the website's class, as it has one
        assertEquals("Nov 30", e.date); assertEquals("review", e.doubleRule); assertEquals("Dhaka Ideal School", e.institution)
        assertEquals("MATH2026", e.pyExamCode); assertEquals("abc123", e.pyToken); assertEquals(0.25, e.marksWrong!!, 0.0)
        assertEquals("Class 9 B", PythagorasImport.into(mine, site.copy(className = ""), 12).className)

        // sheets read on a sheet of other questions or grids would be read in the wrong places
        fun refused(old: ExamEntity, msg: String) = try { PythagorasImport.into(old, site, scanned = 12); fail("should refuse") } catch (x: PythagorasException) { assertTrue(x.message, x.message!!.contains(msg)) }
        refused(mine.copy(questions = 30), "12 sheets were already scanned for this exam on a sheet of 30 questions of 4 choices. Exam MATH2026 has 4 of 4")
        refused(mine.copy(rollDigits = 2), "laid out differently")
        // nothing scanned yet: the website's sheet is simply taken
        assertEquals(4, PythagorasImport.into(mine.copy(questions = 30, rollDigits = 2), site, scanned = 0).questions)
    }

    /** A Pythagoras exam of 5 questions, +1 for a right answer and −0.25 for a wrong one. */
    private fun exam(students: Boolean, vararg sheets: SheetEntity) = ExamBundle(
        ExamEntity(id = 1, title = "Weekly", className = "", date = "", questions = 5, options = 4, rollDigits = 3, setCode = true,
            pyServer = "https://pythagoras.bd", pyExamCode = "W1", pyToken = "t", marksRight = 1.0, marksWrong = 0.25),
        if (students) listOf(com.omrscanner.app.data.db.StudentEntity(1, 1, "007", "Rahim")) else emptyList(),
        listOf(AnswerKeyEntity(1, "001", KeyCodec.encode(intArrayOf(0, 1, 2, 3, 0)))),
        sheets.toList(),
    )
    private fun sheet(id: Long, roll: String, marks: List<Mark>, set: String = "001") =
        SheetEntity(id = id, examId = 1, rollRead = roll, roll = roll, setRead = set, setCode = set, marks = MarkCodec.encode(marks), scannedAt = 1_763_600_000_000)

    @Test fun marksAreTheWebsitesWithItsDeductionForWrongAnswers() {
        // right, wrong, blank, two answers (wrong by the board rule), right
        val s = sheet(1, "007", listOf(Mark(0), Mark(2), Mark(Mark.BLANK), Mark(Mark.DOUBLE, multi = listOf(1, 3)), Mark(0)))
        val b = exam(true, s)
        assertEquals(2 - 2 * 0.25, b.points(s)!!, 1e-9)
        assertEquals("1.5/5", b.scoreText(s))
        assertEquals("30%", b.average)
        assertEquals("23.75", fmtMarks(23.75)); assertEquals("24.5", fmtMarks(24.50)); assertEquals("26", fmtMarks(26.0))
        // under "I choose on each sheet", two answers wait for the teacher and lose nothing
        assertEquals(2 - 1 * 0.25, b.copy(exam = b.exam.copy(doubleRule = "review")).points(s)!!, 1e-9)
    }

    @Test fun anyRollReadInFullIsTakenWithOrWithoutAClassList() {
        val ok = sheet(1, "045", List(5) { Mark(0) })
        val unclear = sheet(2, "0?5", List(5) { Mark(0) })
        val b = exam(false, ok, unclear)
        assertTrue(b.openRoll)
        assertEquals("Roll 045", b.nameOf(ok))
        assertFalse(b.needsCheck(ok))
        assertTrue(b.needsCheck(unclear))
        assertEquals(2, b.total)
        assertTrue(b.unmatched.isEmpty())
        assertEquals(listOf(1L), b.toUpload.map { it.id })
        // with a class list too: a roll number can be anything, named by its number when it isn't on the list
        val listed = exam(true, ok)
        assertFalse(listed.openRoll)
        assertFalse(listed.needsCheck(ok))
        assertEquals("Roll 045", listed.nameOf(ok))
        assertTrue(exam(true, unclear).needsCheck(unclear))
    }

    @Test fun sendsEachSheetAsTheResultsFeedReadsIt() {
        val s = sheet(1, "007", listOf(Mark(0), Mark(2, erased = 1), Mark(Mark.BLANK), Mark(Mark.DOUBLE, multi = listOf(1, 3)), Mark(0, fixed = true)))
        val row = exam(true, s).resultRow(s)!!
        val json = JsonParser.parseString(gson.toJson(row)).asJsonObject
        assertEquals(setOf("setCode", "rollNumber", "answers", "multiMarked", "correctCount", "wrongCount", "blankCount", "multiMarkCount", "score", "scannedAt"), json.keySet())
        assertEquals("001", json["setCode"].asString)
        assertEquals("007", json["rollNumber"].asString)
        assertEquals(listOf(0, 2, -1, -1, 0), json.getAsJsonArray("answers").map { it.asInt })
        assertEquals(listOf(false, false, false, true, false), json.getAsJsonArray("multiMarked").map { it.asBoolean })
        assertEquals(listOf(2, 1, 1, 1), listOf("correctCount", "wrongCount", "blankCount", "multiMarkCount").map { json[it].asInt })
        assertEquals(1.5, json["score"].asDouble, 1e-9)
        assertEquals(1_763_600_000_000, json["scannedAt"].asLong)
        // a sheet whose set has no key, or whose roll isn't read in full, can't be a result
        assertNull(exam(true, sheet(2, "007", List(5) { Mark(0) }, set = "009")).let { it.resultRow(it.sheets[0]) })
        assertNull(exam(false, sheet(3, "0?7", List(5) { Mark(0) })).let { it.resultRow(it.sheets[0]) })
    }

    /** The website, stood in for by a small HTTP server: what the app asks for, and what it makes of the answers. */
    @Test fun talksToTheWebsite() = runBlocking {
        val posted = mutableListOf<String>()
        val server = FakeSite { method, target, body ->
            val path = target.substringBefore('?')
            val q = target.substringAfter('?', "")
            when {
                method == "GET" && path == "/api/omr/keys" -> when {
                    "examCode=MATH2026" in q && "token=abc123" !in q -> 401 to """{"error":"Invalid token"}"""
                    "examCode=MATH2026" in q -> 200 to bangla
                    else -> 404 to """{"error":"Exam not found"}"""
                }
                method == "POST" && path == "/api/omr/results" -> { posted += body; 200 to """{"saved":1,"inserted":1,"updated":0}""" }
                path.startsWith("/elsewhere") -> 200 to "<html>hello</html>"
                else -> 404 to "<h1>Not found</h1>"
            }
        }
        val site = server.url
        val api = PythagorasApi()
        try {
            val b = api.keys(SyncLink(site, "MATH2026", "abc123"))
            assertEquals("MATH2026", b.examCode)
            assertEquals("Bangla", b.sheet?.language)

            suspend fun refused(l: SyncLink, msg: String, canWait: Boolean = false) = try { api.keys(l); fail("should refuse") } catch (e: PythagorasException) {
                assertTrue(e.message, e.message!!.contains(msg)); assertEquals(e.message, canWait, e.canWait)
            }
            refused(SyncLink(site, "MATH2026", "nope"), "Wrong token for exam MATH2026")
            refused(SyncLink(site, "math2026", "abc123"), "No exam “math2026”")
            refused(SyncLink("$site/nofeed", "MATH2026", "abc123"), "doesn't have the Pythagoras answer-key feed")
            refused(SyncLink("$site/elsewhere", "MATH2026", "abc123"), "didn't answer like the Pythagoras website")
            // no connection: the sheets can be scanned now and marked when the answers come
            refused(SyncLink("http://127.0.0.1:9", "MATH2026", "abc123"), "Can't reach 127.0.0.1:9", canWait = true)

            val s = sheet(1, "007", List(5) { Mark(0) })
            val r = api.sendResults(site, "W1", "t", listOf(exam(true, s).resultRow(s)!!))
            assertEquals(1, r.saved)
            val sent = JsonParser.parseString(posted.single()).asJsonObject
            assertEquals("W1", sent["examCode"].asString)
            assertEquals("t", sent["token"].asString)
            assertEquals("007", sent.getAsJsonArray("results")[0].asJsonObject["rollNumber"].asString)
        } finally {
            server.close()
        }
    }
}

/** A tiny HTTP/1.1 server on 127.0.0.1: [handle] gets the method, the path with its query and the body, and returns the status and body. */
private class FakeSite(private val handle: (method: String, target: String, body: String) -> Pair<Int, String>) : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url = "http://127.0.0.1:${socket.localPort}"

    init {
        Thread {
            while (!socket.isClosed) {
                val conn = try { socket.accept() } catch (e: Exception) { break }
                conn.use { c ->
                    val ins = c.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) { val b = ins.read(); if (b < 0) break; head.append(b.toChar()) }
                    val lines = head.split("\r\n")
                    val parts = lines[0].split(" ")
                    val len = lines.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
                    val body = ByteArray(len)
                    var read = 0
                    while (read < len) { val n = ins.read(body, read, len - read); if (n < 0) break; read += n }
                    val (status, text) = handle(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "/" }, String(body, Charsets.UTF_8))
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    val type = if (text.startsWith("{")) "application/json" else "text/html"
                    c.getOutputStream().apply {
                        write("HTTP/1.1 $status X\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }

    override fun close() = socket.close()
}
