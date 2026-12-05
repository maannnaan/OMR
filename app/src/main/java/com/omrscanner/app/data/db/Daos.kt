package com.omrscanner.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ExamDao {
    @Query("SELECT * FROM exams ORDER BY createdAt DESC") fun exams(): Flow<List<ExamEntity>>
    @Query("SELECT * FROM students ORDER BY roll") fun students(): Flow<List<StudentEntity>>
    @Query("SELECT * FROM answer_keys ORDER BY setCode") fun keys(): Flow<List<AnswerKeyEntity>>
    @Query("SELECT * FROM sheets ORDER BY scannedAt") fun sheets(): Flow<List<SheetEntity>>

    @Query("SELECT * FROM exams WHERE id = :id") suspend fun exam(id: Long): ExamEntity?
    @Query("SELECT * FROM exams WHERE remotePaperId = :paperId ORDER BY createdAt DESC LIMIT 1") suspend fun examForPaper(paperId: String): ExamEntity?
    @Query("SELECT * FROM exams WHERE pyServer = :server AND pyExamCode = :code ORDER BY createdAt DESC LIMIT 1") suspend fun examForPythagoras(server: String, code: String): ExamEntity?
    @Insert suspend fun insertExam(e: ExamEntity): Long
    @Update suspend fun updateExam(e: ExamEntity)
    @Query("DELETE FROM exams WHERE id = :id") suspend fun deleteExam(id: Long)

    @Query("SELECT * FROM students WHERE examId = :examId ORDER BY roll") suspend fun studentsFor(examId: Long): List<StudentEntity>
    @Insert suspend fun insertStudents(s: List<StudentEntity>)
    @Query("DELETE FROM students WHERE examId = :examId") suspend fun clearStudents(examId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertKeys(k: List<AnswerKeyEntity>)
    @Query("SELECT * FROM answer_keys WHERE examId = :examId") suspend fun keysFor(examId: Long): List<AnswerKeyEntity>
    @Query("DELETE FROM answer_keys WHERE examId = :examId") suspend fun clearKeys(examId: Long)
    @Query("DELETE FROM answer_keys WHERE examId = :examId AND setCode = :set") suspend fun deleteKey(examId: Long, set: String)

    @Insert suspend fun insertSheet(s: SheetEntity): Long
    @Update suspend fun updateSheet(s: SheetEntity)
    @Query("SELECT * FROM sheets WHERE examId = :examId") suspend fun sheetsFor(examId: Long): List<SheetEntity>
    @Query("SELECT * FROM sheets WHERE id = :id") suspend fun sheet(id: Long): SheetEntity?
    @Query("DELETE FROM sheets WHERE id = :id") suspend fun deleteSheet(id: Long)
    @Query("DELETE FROM sheets WHERE examId = :examId") suspend fun clearSheets(examId: Long)
    @Query("UPDATE sheets SET uploadedAt = :at WHERE id IN (:ids)") suspend fun markUploaded(ids: List<Long>, at: Long)
    @Query("UPDATE sheets SET uploadedAt = NULL WHERE examId = :examId") suspend fun clearUploaded(examId: Long)
    @Query("UPDATE sheets SET uploadedAt = NULL WHERE examId = :examId AND setCode = :set") suspend fun clearUploadedForSet(examId: Long, set: String)

    /** The sheet's result is on the Pythagoras website as [set], [roll] and [scannedAt], as of [at]. */
    @Query("UPDATE sheets SET uploadedAt = :at, sentSet = :set, sentRoll = :roll, sentScannedAt = :scannedAt WHERE id = :id")
    suspend fun markSentAs(id: Long, at: Long, set: String, roll: String, scannedAt: Long)
    /** Nothing of this sheet's is on the website any more. */
    @Query("UPDATE sheets SET sentSet = NULL, sentRoll = NULL, sentScannedAt = NULL WHERE id = :id") suspend fun clearSentAs(id: Long)
    @Query("UPDATE exams SET pyPublishAt = :at WHERE id = :id") suspend fun setPublishAt(id: Long, at: Long)

    @Query("SELECT * FROM removals ORDER BY id") fun removals(): Flow<List<RemovalEntity>>
    @Insert suspend fun insertRemoval(r: RemovalEntity): Long
    @Query("DELETE FROM removals WHERE id IN (:ids)") suspend fun deleteRemovals(ids: List<Long>)
    @Query("DELETE FROM removals WHERE examId = :examId") suspend fun clearRemovals(examId: Long)
    @Query("SELECT * FROM removals WHERE examId = :examId ORDER BY id") suspend fun removalsFor(examId: Long): List<RemovalEntity>
}

@Dao
interface DocDao {
    @Query("SELECT * FROM documents ORDER BY createdAt DESC") fun documents(): Flow<List<DocumentEntity>>
    @Query("SELECT * FROM doc_pages ORDER BY docId, position") fun pages(): Flow<List<DocPageEntity>>

    @Insert suspend fun insertDoc(d: DocumentEntity): Long
    @Update suspend fun updateDoc(d: DocumentEntity)
    @Query("DELETE FROM documents WHERE id = :id") suspend fun deleteDoc(id: Long)

    @Query("SELECT * FROM doc_pages WHERE docId = :docId ORDER BY position") suspend fun pagesFor(docId: Long): List<DocPageEntity>
    @Insert suspend fun insertPages(p: List<DocPageEntity>): List<Long>
    @Query("SELECT * FROM doc_pages WHERE id = :id") suspend fun page(id: Long): DocPageEntity?
    @Update suspend fun updatePages(p: List<DocPageEntity>)
    // One setting of a page at a time, leaving the rest as they are now (not as some older copy of the page had
    // them): auto-turn works in the background while the teacher may be changing the same page.
    @Query("UPDATE doc_pages SET rotation = (rotation + :degrees) % 360 WHERE id = :id") suspend fun turnBy(id: Long, degrees: Int)
    @Query("UPDATE doc_pages SET filter = :filter WHERE id = :id") suspend fun setFilter(id: Long, filter: String)
    @Query("UPDATE doc_pages SET filter = :filter WHERE docId = :docId") suspend fun setFilterOf(docId: Long, filter: String)
    @Query("UPDATE doc_pages SET crop = :crop, skew = :skew WHERE id = :id") suspend fun setTrim(id: Long, crop: String?, skew: Float)
    @Query("UPDATE doc_pages SET position = :position WHERE id = :id") suspend fun setPosition(id: Long, position: Int)
    @Query("DELETE FROM doc_pages WHERE id = :id") suspend fun deletePage(id: Long)
    @Query("DELETE FROM doc_pages WHERE docId = :docId") suspend fun deletePagesOf(docId: Long)
}
