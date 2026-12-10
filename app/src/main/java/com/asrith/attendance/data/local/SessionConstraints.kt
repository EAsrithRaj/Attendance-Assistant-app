package com.asrith.attendance.data.local

import androidx.sqlite.db.SupportSQLiteDatabase

internal fun SupportSQLiteDatabase.installSessionConstraints() {
    guard(
        "session_insert", "INSERT", "class_sessions", """
            ${DatabaseConstraints.invalidTimeRange}
            OR NOT EXISTS (
                SELECT 1 FROM semesters s WHERE s.id = NEW.semesterId
                  AND NEW.date BETWEEN s.startDate AND s.lastInstructionalDate
            )
            OR EXISTS (
                SELECT 1 FROM class_sessions s
                WHERE s.id = NEW.id OR (s.periodId = NEW.periodId AND s.date = NEW.date)
            )
        """.trimIndent(), "Invalid or duplicate class session",
    )
    protectRows("session", "class_sessions", "Saved class sessions are immutable")

    val invalidDecision = """
        NEW.status NOT IN ('PRESENT', 'ABSENT', 'UNVERIFIED', 'CANCELLED')
        OR NEW.method NOT IN ('MANUAL', 'GPS', 'IMPORT')
        OR (NEW.status = 'CANCELLED' AND NEW.method != 'MANUAL')
        OR (NEW.method = 'GPS' AND NEW.status NOT IN ('PRESENT', 'UNVERIFIED'))
    """.trimIndent()
    guard(
        "attendance_insert", "INSERT", "attendance_records", """
            $invalidDecision OR NEW.revisionNumber != 1 OR NEW.createdAt != NEW.recordedAt
            OR EXISTS (SELECT 1 FROM attendance_records a WHERE a.id = NEW.id OR a.sessionId = NEW.sessionId)
        """.trimIndent(), "Invalid or duplicate initial attendance",
    )
    guard(
        "attendance_update", "UPDATE", "attendance_records", """
            $invalidDecision OR NEW.id != OLD.id OR NEW.sessionId != OLD.sessionId OR NEW.createdAt != OLD.createdAt
            OR NEW.revisionNumber != OLD.revisionNumber + 1
            OR (NEW.method = 'GPS' AND OLD.status != 'UNVERIFIED')
            OR NOT EXISTS (
                SELECT 1 FROM attendance_revisions r WHERE r.recordId = OLD.id AND r.revisionNumber = OLD.revisionNumber
                AND r.previousStatus = OLD.status AND r.previousMethod = OLD.method
                AND r.previousRecordedAt = OLD.recordedAt AND r.previousNote IS OLD.note AND r.changedAt = NEW.recordedAt
            )
        """.trimIndent(), "Attendance changes require a matching audit revision",
    )
    guard("attendance_delete", "DELETE", "attendance_records", "1", "Attendance records are retained")
    guard(
        "audit_insert", "INSERT", "attendance_revisions", """
            EXISTS (
                SELECT 1 FROM attendance_revisions r
                WHERE r.recordId = NEW.recordId AND r.revisionNumber = NEW.revisionNumber
            )
            OR NOT EXISTS (
                SELECT 1 FROM attendance_records a WHERE a.id = NEW.recordId AND a.revisionNumber = NEW.revisionNumber
                AND a.status = NEW.previousStatus AND a.method = NEW.previousMethod
                AND a.recordedAt = NEW.previousRecordedAt AND a.note IS NEW.previousNote
            )
        """.trimIndent(), "An audit revision must archive the current attendance state once",
    )
    protectRows("audit", "attendance_revisions", "Attendance revisions are append-only")

    guard(
        "receipt_insert", "INSERT", "write_receipts", """
            EXISTS (SELECT 1 FROM write_receipts w WHERE w.operationId = NEW.operationId)
            OR (NEW.attendanceRecordId IS NULL AND NEW.appliedRevisionNumber IS NOT NULL)
            OR (NEW.attendanceRecordId IS NOT NULL AND NOT EXISTS (
                SELECT 1 FROM attendance_records a WHERE a.id = NEW.attendanceRecordId
                  AND a.sessionId = NEW.sessionId AND a.revisionNumber = NEW.appliedRevisionNumber
            ))
        """.trimIndent(), "Invalid or duplicate write receipt",
    )
    protectRows("receipt", "write_receipts", "Committed write receipts are immutable")
}

private fun SupportSQLiteDatabase.protectRows(prefix: String, table: String, message: String) {
    guard("${prefix}_update", "UPDATE", table, "1", message)
    guard("${prefix}_delete", "DELETE", table, "1", message)
}
