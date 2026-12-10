package com.asrith.attendance.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal val COVERAGE_MIGRATION = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS schedule_day_revisions (
                semesterId TEXT NOT NULL, date INTEGER NOT NULL, revision INTEGER NOT NULL,
                PRIMARY KEY(semesterId, date),
                FOREIGN KEY(semesterId) REFERENCES semesters(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent())
    }
}
