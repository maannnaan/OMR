package com.omrscanner.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ExamEntity::class, StudentEntity::class, AnswerKeyEntity::class, SheetEntity::class,
        DocumentEntity::class, DocPageEntity::class, RemovalEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun exams(): ExamDao
    abstract fun docs(): DocDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        /** 1 → 2: which Lecturer.bd paper an exam came from, and when each sheet was last uploaded there. Keeps every exam and scan. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE exams ADD COLUMN remotePaperId TEXT")
                db.execSQL("ALTER TABLE sheets ADD COLUMN uploadedAt INTEGER")
            }
        }

        /** 2 → 3: which Pythagoras exam an exam came from (website, Exam ID, token) and its marking. Keeps every exam and scan. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE exams ADD COLUMN pyServer TEXT")
                db.execSQL("ALTER TABLE exams ADD COLUMN pyExamCode TEXT")
                db.execSQL("ALTER TABLE exams ADD COLUMN pyToken TEXT")
                db.execSQL("ALTER TABLE exams ADD COLUMN marksRight REAL")
                db.execSQL("ALTER TABLE exams ADD COLUMN marksWrong REAL")
            }
        }

        /**
         * 3 → 4: what the Pythagoras website holds for each sheet (so a deleted or corrected sheet's result can be
         * taken off it), deleted sheets' results waiting to be taken off, and whether an exam's results are
         * published. A sheet already sent and unchanged since holds its own set, roll and scan time there.
         * Keeps every exam and scan. The statements are a list so the upgrade test runs exactly these.
         */
        val MIGRATION_3_4_SQL = listOf(
            "ALTER TABLE sheets ADD COLUMN sentSet TEXT",
            "ALTER TABLE sheets ADD COLUMN sentRoll TEXT",
            "ALTER TABLE sheets ADD COLUMN sentScannedAt INTEGER",
            "ALTER TABLE exams ADD COLUMN pyPublishAt INTEGER",
            "CREATE TABLE IF NOT EXISTS `removals` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `examId` INTEGER NOT NULL, " +
                "`setCode` TEXT NOT NULL, `roll` TEXT NOT NULL, `scannedAt` INTEGER NOT NULL)",
            "CREATE INDEX IF NOT EXISTS `index_removals_examId` ON `removals` (`examId`)",
            "UPDATE sheets SET sentSet = setCode, sentRoll = roll, sentScannedAt = scannedAt " +
                "WHERE uploadedAt IS NOT NULL AND examId IN (SELECT id FROM exams WHERE pyExamCode IS NOT NULL)",
        )
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) = MIGRATION_3_4_SQL.forEach { db.execSQL(it) }
        }

        /**
         * 4 → 5: a scanned page's trim (its corners in the picture) and straighten angle, kept beside the picture
         * rather than cut into it, so they can be changed or undone. Keeps every document and page.
         */
        val MIGRATION_4_5_SQL = listOf(
            "ALTER TABLE doc_pages ADD COLUMN crop TEXT",
            "ALTER TABLE doc_pages ADD COLUMN skew REAL NOT NULL DEFAULT 0",
        )
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) = MIGRATION_4_5_SQL.forEach { db.execSQL(it) }
        }

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "omr.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigration()
                .build()
                .also { instance = it }
        }
    }
}
