package com.asrith.attendance.domain.repository

import com.asrith.attendance.domain.model.*
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow

const val DATED_EDIT_REASON = "Replaced by a dated edit"
const val DATED_REMOVAL_REASON = "Removed from this date"

data class AttendanceDecision(
    val status: AttendanceStatus,
    val method: VerificationMethod,
    val note: String? = null,
)

interface SessionRepository {
    suspend fun session(id: UUID): ClassSession?
    fun observeSessions(semesterId: UUID, from: LocalDate, through: LocalDate): Flow<List<ClassSession>>
    suspend fun sameTimeSessions(candidate: ClassSession): List<ClassSession>
    suspend fun createSession(
        operationId: UUID,
        session: ClassSession,
        confirmDistinct: Boolean = false,
    ): SessionWriteResult

    /** A null expected revision means the session has no attendance result yet. */
    suspend fun cancelSession(
        operationId: UUID,
        sessionId: UUID,
        expectedRevision: Long?,
        reason: String? = null,
    ): SessionWriteResult

    /** Cancel the original and add a one-off replacement in one transaction. */
    suspend fun rescheduleSession(
        operationId: UUID,
        sessionId: UUID,
        expectedRevision: Long?,
        replacement: ClassSession,
        reason: String? = null,
        confirmDistinct: Boolean = false,
    ): SessionWriteResult

    /** Replace one dated occurrence and carry its current result forward, without changing the weekly template. */
    suspend fun editDatedSession(
        operationId: UUID,
        original: ClassSession,
        expectedRevision: Long?,
        replacement: ClassSession,
        confirmDistinct: Boolean = false,
    ): SessionWriteResult
}

interface AttendanceRepository {
    suspend fun attendance(sessionId: UUID): AttendanceRecord?
    fun observeAttendance(semesterId: UUID, from: LocalDate, through: LocalDate): Flow<List<AttendanceRecord>>
    suspend fun history(recordId: UUID): List<AttendanceRevision>
    suspend fun recordAttendance(operationId: UUID, sessionId: UUID, decision: AttendanceDecision): SessionWriteResult

    /** Save one reviewed manual result, materializing a scheduled session in the same transaction if needed. */
    suspend fun saveManualAttendance(
        operationId: UUID,
        session: ClassSession,
        expectedRevision: Long?,
        status: AttendanceStatus,
        confirmDistinct: Boolean = false,
        restoreCancelled: Boolean = false,
        reason: String? = null,
    ): SessionWriteResult

    /** An explicit correction can also reinstate a cancelled class. */
    suspend fun correctAttendance(
        operationId: UUID,
        sessionId: UUID,
        expectedRevision: Long,
        decision: AttendanceDecision,
        reason: String? = null,
    ): SessionWriteResult
}
