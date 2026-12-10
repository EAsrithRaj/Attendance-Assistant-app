package com.asrith.attendance.domain.model

import java.time.Instant
import java.util.UUID

enum class AttendanceStatus { PRESENT, ABSENT, UNVERIFIED, CANCELLED }

enum class VerificationMethod { MANUAL, GPS, IMPORT }

data class AttendanceRecord(
    val id: UUID,
    val sessionId: UUID,
    val status: AttendanceStatus,
    val method: VerificationMethod,
    val createdAt: Instant,
    val recordedAt: Instant,
    val revisionNumber: Long,
    val note: String?,
)

data class AttendanceRevision(
    val recordId: UUID,
    val revisionNumber: Long,
    val previousStatus: AttendanceStatus,
    val previousMethod: VerificationMethod,
    val previousRecordedAt: Instant,
    val previousNote: String?,
    val changedAt: Instant,
    val changeReason: String?,
)

data class SessionWriteResult(
    val sessionId: UUID,
    val replacementSessionId: UUID? = null,
    val attendanceRecordId: UUID? = null,
    val appliedRevisionNumber: Long? = null,
)
