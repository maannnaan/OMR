package com.omrscanner.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** An exam and the layout of the answer sheet printed for it. */
@Entity(tableName = "exams")
data class ExamEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val className: String,
    val date: String,
    val questions: Int = 30,
    val options: Int = 4,
    /** "ABC", "BANGLA" (ক খ গ) or "123" */
    val labels: String = "ABC",
    /** "English" or "Bangla" — language printed on the sheet */
    val language: String = "English",
    val rollDigits: Int = 3,
    val setCode: Boolean = true,
    val nameFields: Boolean = true,
    val institution: String = "",
    /** What two firm marks on one question mean: "wrong" (0 marks) or "review" (teacher decides). */
    val doubleRule: String = "wrong",
    val createdAt: Long = System.currentTimeMillis(),
    /** The Lecturer.bd question paper this exam was imported from; its results upload there. Null for exams made here. */
    val remotePaperId: String? = null,
    /** The Pythagoras website this exam came from (its answer keys, and where its results go), its Exam ID, and the
     *  token from its Sync QR. Null for other exams. */
    val pyServer: String? = null,
    val pyExamCode: String? = null,
    val pyToken: String? = null,
    /** Marks for a right answer and taken off for a wrong one, as a Pythagoras exam sets them. Null: 1 and 0. */
    val marksRight: Double? = null,
    val marksWrong: Double? = null,
    /**
     * When a Pythagoras exam's results are published for students, as the website last said: 0 when no publish
     * time is set (hidden), else the time in milliseconds (past: published; future: from then). Null: not heard yet.
     */
    val pyPublishAt: Long? = null,
) {
    companion object {
        /**
         * An exam made in the app, as New exam describes it: [questions] of [options] choices lettered
         * [labels] ("ABC", "BANGLA" or "123"; বাংলা letters print the sheet in Bangla), rolls 1…[students],
         * and a set-code grid when there's more than one set.
         */
        fun draft(title: String, questions: Int, options: Int, labels: String, students: Int, sets: Int, school: String, date: String = "") = ExamEntity(
            title = title, className = "", date = date, questions = questions, options = options,
            labels = labels, language = if (labels == "BANGLA") "Bangla" else "English",
            rollDigits = maxOf(3, students.toString().length), setCode = sets > 1, institution = school,
        )
    }
}

@Entity(tableName = "students", indices = [Index("examId")])
data class StudentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val examId: Long,
    val roll: String,
    val name: String,
)

/** One answer key per set code. [answers] is comma separated option indexes; -1 = not set yet. */
@Entity(tableName = "answer_keys", primaryKeys = ["examId", "setCode"])
data class AnswerKeyEntity(
    val examId: Long,
    val setCode: String,
    val answers: String,
    /** Question-bank paper code when fetched from the database, null when typed by hand. */
    val source: String? = null,
    val edited: Boolean = false,
)

/** A scanned answer sheet. Roll / set are what the teacher confirmed; *Read are what the scanner saw. */
@Entity(tableName = "sheets", indices = [Index("examId")])
data class SheetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val examId: Long,
    val rollRead: String,
    val roll: String,
    val setRead: String,
    val setCode: String,
    /** Encoded marks, see [com.omrscanner.app.omr.MarkCodec]. */
    val marks: String,
    /** "col:d1d2" when two bubbles were filled in one roll / set column. */
    val rollAlt: String = "",
    val setAlt: String = "",
    val approved: Boolean = false,
    val tilt: Int = 0,
    val rotation: Int = 0,
    val imagePath: String? = null,
    val scannedAt: Long = System.currentTimeMillis(),
    /** When this sheet, as it is now, was sent to Lecturer.bd or Pythagoras; null if never, or changed since. */
    val uploadedAt: Long? = null,
    /**
     * What the Pythagoras website holds for this sheet: the set, roll and scan time its result went with (null:
     * nothing). When the sheet's roll or set is corrected, or it's deleted, that result is taken off the website.
     */
    val sentSet: String? = null,
    val sentRoll: String? = null,
    val sentScannedAt: Long? = null,
)

/**
 * A result on the Pythagoras website whose sheet was deleted on the phone: kept until the website says it's
 * gone. [scannedAt] makes sure only this phone's scan is removed there, never another phone's.
 */
@Entity(tableName = "removals", indices = [Index("examId")])
data class RemovalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val examId: Long,
    val setCode: String,
    val roll: String,
    val scannedAt: Long,
)

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** A page of a scanned document. kind = "doc" (one image) or "id" (front + back on one page). */
@Entity(tableName = "doc_pages", indices = [Index("docId")])
data class DocPageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val docId: Long,
    val position: Int,
    val kind: String,
    val imagePath: String,
    val backImagePath: String? = null,
    /** original | enhanced | gray | bw (Look.id) */
    val filter: String = "enhanced",
    /** Clockwise quarter turns, in degrees: 0, 90, 180 or 270. */
    val rotation: Int = 0,
    /** Where the page is in its picture, if trimmed: Quad.encode(), as fractions of the picture as stored (before turning). */
    val crop: String? = null,
    /** Straightened by this many degrees clockwise: the small angle of the straighten slider. */
    @ColumnInfo(defaultValue = "0") val skew: Float = 0f,
)
