package com.asrith.attendance.data.local

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/** Room's exported table schema is complemented by these v1 cross-row constraints. */
internal object DatabaseConstraints : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        installScheduleConstraints(db)
        db.installSessionConstraints()
    }

    private fun installScheduleConstraints(db: SupportSQLiteDatabase) {
        val semesterShape = """
            NEW.startDate > NEW.lastInstructionalDate OR NEW.lastInstructionalDate > NEW.endDate
            OR EXISTS (
                SELECT 1 FROM semesters s WHERE s.id != NEW.id
                  AND s.startDate <= NEW.endDate AND NEW.startDate <= s.endDate
            )
        """.trimIndent()
        db.guard("semester_insert", "INSERT", "semesters", semesterShape, "Invalid or overlapping semester dates")
        db.guard(
            "semester_update", "UPDATE", "semesters", """
                $semesterShape
                OR NEW.id != OLD.id
                OR EXISTS (
                    SELECT 1 FROM class_sessions s WHERE s.semesterId = OLD.id
                    AND (s.date NOT BETWEEN NEW.startDate AND NEW.lastInstructionalDate OR NEW.zoneId != OLD.zoneId)
                )
                OR EXISTS (
                    SELECT 1 FROM timetable_period_revisions r
                    JOIN timetable_periods p ON p.id = r.periodId
                    WHERE p.semesterId = OLD.id AND (
                        r.effectiveFrom < NEW.startDate OR r.effectiveUntilExclusive > NEW.lastInstructionalDate + 1
                    )
                )
                OR EXISTS (
                    SELECT 1 FROM semester_day_overrides d WHERE d.semesterId = OLD.id AND (
                        d.date NOT BETWEEN NEW.startDate AND NEW.endDate
                        OR (d.kind = 'SPECIAL_WORKING' AND d.date > NEW.lastInstructionalDate)
                    )
                )
            """.trimIndent(), "Semester edit conflicts with saved data or the locked time zone",
        )

        db.guard(
            "period_identity", "UPDATE", "timetable_periods",
            "NEW.id != OLD.id OR NEW.semesterId != OLD.semesterId OR NEW.subjectId != OLD.subjectId",
            "Timetable period identity is fixed",
        )
        val revisionShape = """
            NEW.effectiveFrom >= NEW.effectiveUntilExclusive
            OR NEW.weekday NOT BETWEEN 1 AND 7 OR $invalidTimeRange
            OR NOT EXISTS (
                SELECT 1 FROM timetable_periods p JOIN semesters s ON s.id = p.semesterId
                WHERE p.id = NEW.periodId AND NEW.effectiveFrom >= s.startDate
                  AND NEW.effectiveUntilExclusive <= s.lastInstructionalDate + 1
            )
        """.trimIndent()
        val overlapsExisting = """
            SELECT 1 FROM timetable_period_revisions r WHERE r.periodId = NEW.periodId
            AND r.effectiveFrom < NEW.effectiveUntilExclusive AND NEW.effectiveFrom < r.effectiveUntilExclusive
        """.trimIndent()
        db.guard(
            "revision_insert", "INSERT", "timetable_period_revisions",
            "$revisionShape OR EXISTS ($overlapsExisting)", "Invalid or overlapping timetable revision",
        )
        db.guard(
            "revision_update", "UPDATE", "timetable_period_revisions", """
                $revisionShape
                OR EXISTS ($overlapsExisting AND r.effectiveFrom != OLD.effectiveFrom)
                OR NEW.periodId != OLD.periodId OR NEW.effectiveFrom != OLD.effectiveFrom
                OR NEW.weekday != OLD.weekday OR NEW.startTime != OLD.startTime OR NEW.endTime != OLD.endTime
                OR NEW.roomNumber IS NOT OLD.roomNumber OR NEW.effectiveUntilExclusive > OLD.effectiveUntilExclusive
            """.trimIndent(), "A timetable revision can only be shortened to a valid range",
        )

        val dayShape = """
            NEW.kind NOT IN ('HOLIDAY','EXAM','SPECIAL_WORKING')
            OR (NEW.followWeekday IS NOT NULL AND (NEW.kind != 'SPECIAL_WORKING' OR NEW.followWeekday NOT BETWEEN 1 AND 7))
            OR NOT EXISTS (
                SELECT 1 FROM semesters s WHERE s.id = NEW.semesterId AND NEW.date BETWEEN s.startDate AND s.endDate
                  AND (NEW.kind != 'SPECIAL_WORKING' OR NEW.date <= s.lastInstructionalDate)
            )
        """.trimIndent()
        db.guard("day_insert", "INSERT", "semester_day_overrides", dayShape, "Invalid semester day override")
        db.guard("day_update", "UPDATE", "semester_day_overrides", dayShape, "Invalid semester day override")
    }

    internal const val invalidTimeRange =
        "NEW.startTime NOT BETWEEN 0 AND 1439 OR NEW.endTime NOT BETWEEN 0 AND 1439 OR NEW.startTime >= NEW.endTime"
}

/** All trigger definitions are application-owned SQL. */
internal fun SupportSQLiteDatabase.guard(name: String, event: String, table: String, condition: String, error: String) {
    execSQL("""
        CREATE TRIGGER $name BEFORE $event ON $table
        WHEN $condition
        BEGIN SELECT RAISE(ABORT, '$error'); END
    """.trimIndent())
}
