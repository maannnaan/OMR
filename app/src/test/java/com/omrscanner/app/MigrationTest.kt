package com.omrscanner.app

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.omrscanner.app.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * The database upgrades (version 3, the app up to 1.5.0, to 4; and 4 to 5 for 1.7.0), run on SQLite against
 * the layouts Room records in app/schemas: each must keep everything saved, and end up exactly as a new
 * install's database, or Room refuses to open it and the app can't start on the teacher's phone.
 */
class MigrationTest {
    /** Unit tests run in the app module's folder. */
    private fun schema(version: Int): JsonObject =
        JsonParser.parseString(File("schemas/com.omrscanner.app.data.db.AppDatabase/$version.json").readText()).asJsonObject["database"].asJsonObject

    /** A database laid out as [version] is, from its recorded layout. */
    private fun create(c: Connection, version: Int) = schema(version)["entities"].asJsonArray.forEach { e ->
        val table = e.asJsonObject
        val name = table["tableName"].asString
        c.exec(table["createSql"].asString.replace("\${TABLE_NAME}", name))
        table["indices"]?.asJsonArray?.forEach { c.exec(it.asJsonObject["createSql"].asString.replace("\${TABLE_NAME}", name)) }
    }

    /** Every table's columns (name, type, not null, default, primary key) and indices, as SQLite reports them: what Room checks. */
    private fun layout(c: Connection): Map<String, Any> {
        val tables = c.rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name").map { it[0] as String }
        return tables.associateWith { t ->
            val columns = c.rows("PRAGMA table_info(`$t`)").map { listOf(it[1], it[2], it[3], it[4], it[5]) }.sortedBy { it[0] as String }
            val indices = c.rows("PRAGMA index_list(`$t`)").map { ix ->
                val n = ix[1] as String
                listOf(n, ix[2], c.rows("PRAGMA index_info(`$n`)").map { it[2] })
            }.sortedBy { it[0] as String }
            listOf(columns, indices)
        }
    }

    @Test fun threeToFourKeepsEveryExamAndScanAndMatchesANewInstall() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            create(db, 3)
            val exam = "INSERT INTO exams (id, title, className, date, questions, options, labels, language, rollDigits, setCode, nameFields, institution, doubleRule, createdAt"
            db.exec("$exam, pyServer, pyExamCode, pyToken) VALUES (1, 'Physics weekly test', '', '', 30, 4, 'ABC', 'English', 3, 1, 1, '', 'wrong', 0, 'https://pythagoras.bd', 'PHY-W12', 'tok')")
            db.exec("$exam, remotePaperId) VALUES (2, 'Chemistry', '', '', 30, 4, 'ABC', 'English', 3, 1, 1, '', 'wrong', 0, 'p1')")
            val sheet = "INSERT INTO sheets (id, examId, rollRead, roll, setRead, setCode, marks, rollAlt, setAlt, approved, tilt, rotation, scannedAt, uploadedAt) VALUES"
            db.exec("$sheet (1, 1, '001', '001', '101', '101', 'm1', '', '', 0, 0, 0, 1000, 5000)") // on Pythagoras
            db.exec("$sheet (2, 1, '002', '002', '102', '102', 'm2', '', '', 0, 0, 0, 2000, NULL)") // not sent yet
            db.exec("$sheet (3, 2, '001', '001', '101', '101', 'm3', '', '', 0, 0, 0, 3000, 6000)") // on Lecturer.bd

            AppDatabase.MIGRATION_3_4_SQL.forEach { db.exec(it) }

            DriverManager.getConnection("jdbc:sqlite::memory:").use { fresh ->
                create(fresh, 4)
                assertEquals("upgraded = a new install", layout(fresh), layout(db))
            }
            assertEquals(listOf(2L), db.rows("SELECT COUNT(*) FROM exams").single())
            assertEquals(listOf("m1", "m2", "m3"), db.rows("SELECT marks FROM sheets ORDER BY id").map { it[0] })
            // the sheet on Pythagoras knows what the website holds for it; the others hold nothing there
            assertEquals(listOf("101", "001", 1000L), db.rows("SELECT sentSet, sentRoll, sentScannedAt FROM sheets WHERE id = 1").single())
            assertEquals(listOf(null, null, null), db.rows("SELECT sentSet, sentRoll, sentScannedAt FROM sheets WHERE id = 2").single())
            assertEquals(listOf(null, null, null), db.rows("SELECT sentSet, sentRoll, sentScannedAt FROM sheets WHERE id = 3").single())
            assertEquals(listOf(null), db.rows("SELECT pyPublishAt FROM exams WHERE id = 1").single())
        }
    }

    /** 1.7.0 keeps a page's trim and straightening beside its picture: every document and page stays as it was, untrimmed. */
    @Test fun fourToFiveKeepsEveryDocumentAndPageAndMatchesANewInstall() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            create(db, 4)
            db.exec("INSERT INTO documents (id, title, createdAt) VALUES (1, 'Physics notes', 1000), (2, 'ID card', 2000)")
            val page = "INSERT INTO doc_pages (id, docId, position, kind, imagePath, backImagePath, filter, rotation) VALUES"
            db.exec("$page (1, 1, 0, 'doc', '/a.jpg', NULL, 'enhanced', 0), (2, 1, 1, 'doc', '/b.jpg', NULL, 'bw', 90), (3, 2, 0, 'id', '/f.jpg', '/k.jpg', 'gray', 0)")

            AppDatabase.MIGRATION_4_5_SQL.forEach { db.exec(it) }

            DriverManager.getConnection("jdbc:sqlite::memory:").use { fresh ->
                create(fresh, 5)
                assertEquals("upgraded = a new install", layout(fresh), layout(db))
            }
            assertEquals(listOf("Physics notes", "ID card"), db.rows("SELECT title FROM documents ORDER BY id").map { it[0] })
            assertEquals(
                listOf(
                    listOf(1L, "/a.jpg", null, "enhanced", 0L, null, 0.0),
                    listOf(1L, "/b.jpg", null, "bw", 90L, null, 0.0),
                    listOf(2L, "/f.jpg", "/k.jpg", "gray", 0L, null, 0.0),
                ),
                db.rows("SELECT docId, imagePath, backImagePath, filter, rotation, crop, skew FROM doc_pages ORDER BY id"),
            )
        }
    }

    private fun Connection.exec(sql: String) = createStatement().use { it.execute(sql) }

    private fun Connection.rows(sql: String): List<List<Any?>> = createStatement().use { st ->
        st.executeQuery(sql).use { rs ->
            val n = rs.metaData.columnCount
            buildList { while (rs.next()) add((1..n).map { i -> rs.getObject(i)?.let { if (it is Int) it.toLong() else it } }) }
        }
    }
}
