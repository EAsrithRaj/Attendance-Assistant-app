package com.asrith.attendance.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal val GPS_MIGRATION = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS gps_verification_attempts (
                id TEXT NOT NULL PRIMARY KEY, semesterId TEXT NOT NULL, date INTEGER NOT NULL, periodId TEXT,
                plannedSessionId TEXT NOT NULL, sessionId TEXT, planVersion TEXT NOT NULL,
                settingsVersion TEXT NOT NULL, targetAt INTEGER NOT NULL, deadlineAt INTEGER NOT NULL,
                plannedAt INTEGER NOT NULL, plannedElapsedMillis INTEGER NOT NULL, plannedBootCount INTEGER,
                radiusMetres INTEGER NOT NULL, state TEXT NOT NULL, runToken TEXT, leaseUntil INTEGER,
                startedAt INTEGER, startedElapsedMillis INTEGER, bootCount INTEGER, expectedRevision INTEGER,
                finishedAt INTEGER, reason TEXT, distanceMetres INTEGER, accuracyMetres INTEGER,
                fixAgeSeconds INTEGER, appliedRevision INTEGER, alertState TEXT NOT NULL,
                FOREIGN KEY(sessionId) REFERENCES class_sessions(id) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
        """.trimIndent())
        db.execSQL("CREATE UNIQUE INDEX index_gps_verification_attempts_sessionId ON gps_verification_attempts(sessionId)")
        db.execSQL("CREATE INDEX index_gps_verification_attempts_state_targetAt ON gps_verification_attempts(state, targetAt)")
        db.execSQL("CREATE INDEX index_gps_verification_attempts_date ON gps_verification_attempts(date)")
        db.execSQL("CREATE INDEX index_gps_verification_attempts_alertState ON gps_verification_attempts(alertState)")
    }
}
