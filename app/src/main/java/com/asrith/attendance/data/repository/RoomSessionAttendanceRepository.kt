package com.asrith.attendance.data.repository

import androidx.room.withTransaction
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.local.entity.AttendanceRecordEntity
import com.asrith.attendance.data.local.entity.AttendanceRevisionEntity
import com.asrith.attendance.data.local.entity.WriteReceiptEntity
import com.asrith.attendance.data.mapper.toDomain
import com.asrith.attendance.data.mapper.toEntity
import com.asrith.attendance.domain.attendance.GpsVerificationPolicy
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.SessionWriteResult
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.repository.AttendanceDecision
import com.asrith.attendance.domain.repository.AttendanceRepository
import com.asrith.attendance.domain.repository.DATED_EDIT_REASON
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.repository.SessionRepository
import com.asrith.attendance.domain.scheduling.ScheduleRules
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.map

internal class RoomSessionAttendanceRepository(
    private val db: AttendanceDatabase,
    private val clock: Clock = Clock.systemUTC(),
) : SessionRepository, AttendanceRepository {
    private val sessions = db.sessions()
    private val attendance = db.attendance()
    private val receipts = db.receipts()

    override suspend fun session(id: UUID) = sessions.get(id)?.toDomain()
    override fun observeSessions(semesterId: UUID, from: LocalDate, through: LocalDate) =
        sessions.observe(semesterId, from, through).map { rows -> rows.map { it.toDomain() } }
    override suspend fun sameTimeSessions(candidate: ClassSession) =
        sessions.sameTime(candidate.semesterId, candidate.date, candidate.subjectId, candidate.startTime)
            .map { it.toDomain() }
    override suspend fun attendance(sessionId: UUID) = attendance.get(sessionId)?.toDomain()
    override fun observeAttendance(semesterId: UUID, from: LocalDate, through: LocalDate) =
        attendance.observe(semesterId, from, through).map { rows -> rows.map { it.toDomain() } }
    override suspend fun history(recordId: UUID) = attendance.history(recordId).map { it.toDomain() }

    internal suspend fun bindGpsSession(candidate: ClassSession): UUID =
        saveSession(candidate, confirmDistinct = false)

    internal suspend fun applyGpsDecision(
        attemptId: UUID, sessionId: UUID, expectedRevision: Long?, status: AttendanceStatus,
    ): SessionWriteResult = write(
        attemptId, "GPS_VERIFY", fingerprint(listOf(sessionId.toString(), expectedRevision?.toString(), status.name)),
    ) {
        requireNotSuperseded(sessionId)
        applyDecision(sessionId, expectedRevision, AttendanceDecision(status, VerificationMethod.GPS), "GPS verification")
    }

    override suspend fun createSession(operationId: UUID, session: ClassSession, confirmDistinct: Boolean) =
        write(operationId, "CREATE_SESSION", fingerprint(session.fields() + confirmDistinct.toString())) {
            SessionWriteResult(saveSession(session, confirmDistinct))
        }

    override suspend fun recordAttendance(operationId: UUID, sessionId: UUID, decision: AttendanceDecision) =
        write(operationId, "RECORD_ATTENDANCE", fingerprint(listOf(sessionId.toString()) + decision.fields())) {
            require(decision.status != AttendanceStatus.CANCELLED) { "Use the cancellation command for cancelled classes" }
            applyDecision(sessionId, expectedRevision = null, decision, reason = null)
        }

    override suspend fun saveManualAttendance(
        operationId: UUID,
        session: ClassSession,
        expectedRevision: Long?,
        status: AttendanceStatus,
        confirmDistinct: Boolean,
        restoreCancelled: Boolean,
        reason: String?,
    ) = write(
        operationId, "SAVE_MANUAL_ATTENDANCE",
        fingerprint(session.fields() + listOf(expectedRevision?.toString(), status.name, confirmDistinct.toString()) +
            if (restoreCancelled || reason != null) listOf(restoreCancelled.toString(), reason) else emptyList()),
    ) {
        val semester = requireNotNull(db.semesters().get(session.semesterId)) { "Unknown semester" }
        require(status == AttendanceStatus.CANCELLED || session.date <= LocalDate.now(clock.withZone(semester.zoneId))) {
            "Choose today or an earlier date."
        }
        val sessionId = saveSession(session, confirmDistinct)
        val previous = attendance.get(sessionId)
        if (previous?.status == AttendanceStatus.CANCELLED && status != AttendanceStatus.CANCELLED) {
            if (!restoreCancelled) throw PersistenceConflict("This class is cancelled. Review restoring it before saving.")
            requireNotSuperseded(sessionId)
        }
        if (status == AttendanceStatus.CANCELLED) {
            cancel(sessionId, expectedRevision, reason)
        } else {
            val note = previous?.takeUnless { it.status == AttendanceStatus.CANCELLED }?.note
            applyDecision(sessionId, expectedRevision, AttendanceDecision(status, VerificationMethod.MANUAL, note), reason)
        }
    }

    override suspend fun correctAttendance(
        operationId: UUID,
        sessionId: UUID,
        expectedRevision: Long,
        decision: AttendanceDecision,
        reason: String?,
    ) = write(
        operationId, "CORRECT_ATTENDANCE",
        fingerprint(listOf(sessionId.toString(), expectedRevision.toString(), reason) + decision.fields()),
    ) {
        require(decision.status != AttendanceStatus.CANCELLED) { "Use the cancellation command for cancelled classes" }
        if (attendance.get(sessionId)?.status == AttendanceStatus.CANCELLED) requireNotSuperseded(sessionId)
        applyDecision(sessionId, expectedRevision, decision, reason)
    }

    override suspend fun editDatedSession(
        operationId: UUID,
        original: ClassSession,
        expectedRevision: Long?,
        replacement: ClassSession,
        confirmDistinct: Boolean,
    ) = write(
        operationId, "EDIT_DATED_SESSION",
        fingerprint(original.fields() + replacement.fields() + listOf(expectedRevision?.toString(), confirmDistinct.toString())),
    ) {
        require(replacement.id != original.id && replacement.periodId == null &&
            replacement.semesterId == original.semesterId && replacement.date == original.date) {
            "A dated edit must stay on the same date and semester."
        }
        require(replacement.copy(id = original.id, periodId = original.periodId) != original) { "Change the subject, time, or room." }
        if (replacement.subjectId != original.subjectId) {
            require(db.subjects().get(replacement.subjectId)?.isActive == true) { "Choose an active subject." }
        }
        val originalId = saveSession(original, confirmDistinct)
        val previous = attendance.get(originalId)
        if (previous?.status == AttendanceStatus.CANCELLED) throw PersistenceConflict("This period is already cancelled or replaced.")
        if (sessions.get(replacement.id) != null) throw PersistenceConflict("Replacement session ID is already in use")
        val cancelled = cancel(originalId, expectedRevision, DATED_EDIT_REASON)
        val replacementId = saveSession(replacement, confirmDistinct, ignoredMatch = originalId)
        if (previous != null) {
            applyDecision(replacementId, null, AttendanceDecision(previous.status, VerificationMethod.MANUAL, previous.note), null)
        }
        cancelled.copy(replacementSessionId = replacementId)
    }

    private suspend fun requireNotSuperseded(sessionId: UUID) {
        if (receipts.hasReplacement(sessionId)) throw PersistenceConflict("A dated edit replaced this period. Update the replacement instead.")
    }

    override suspend fun cancelSession(operationId: UUID, sessionId: UUID, expectedRevision: Long?, reason: String?) =
        write(operationId, "CANCEL_SESSION", fingerprint(listOf(sessionId.toString(), expectedRevision?.toString(), reason))) {
            cancel(sessionId, expectedRevision, reason)
        }

    override suspend fun rescheduleSession(
        operationId: UUID,
        sessionId: UUID,
        expectedRevision: Long?,
        replacement: ClassSession,
        reason: String?,
        confirmDistinct: Boolean,
    ) = write(
        operationId, "RESCHEDULE_SESSION", fingerprint(
            listOf(sessionId.toString(), expectedRevision?.toString(), reason, confirmDistinct.toString()) + replacement.fields(),
        ),
    ) {
        requireNotSuperseded(sessionId)
        val original = requireNotNull(session(sessionId)) { "Unknown class session" }
        require(replacement.id != sessionId && replacement.periodId == null &&
            replacement.semesterId == original.semesterId && replacement.subjectId == original.subjectId
        ) { "A reschedule requires a new one-off session with the same semester and subject" }
        require(replacement.copy(id = original.id, periodId = original.periodId) != original) {
            "A reschedule must change the session date, time, or room"
        }
        if (sessions.get(replacement.id) != null) throw PersistenceConflict("Replacement session ID is already in use")
        val result = cancel(sessionId, expectedRevision, reason)
        val replacementId = saveSession(replacement, confirmDistinct, ignoredMatch = sessionId)
        result.copy(replacementSessionId = replacementId)
    }

    private suspend fun saveSession(candidate: ClassSession, confirmDistinct: Boolean, ignoredMatch: UUID? = null): UUID {
        ScheduleRules.requireTimeRange(candidate.startTime, candidate.endTime)
        val semester = requireNotNull(db.semesters().get(candidate.semesterId)) { "Unknown semester" }
        require(candidate.date in semester.startDate..semester.lastInstructionalDate) {
            "Class session must be within instructional dates"
        }
        sessions.get(candidate.id)?.let { existing ->
            if (existing.toDomain() != candidate) throw PersistenceConflict("Session ID refers to a different snapshot")
            return existing.id
        }
        candidate.periodId?.let { periodId ->
            sessions.recurring(periodId, candidate.date)?.let { existing ->
                if (existing.toDomain() != candidate.copy(id = existing.id)) {
                    throw PersistenceConflict("Recurring occurrence already has a different saved snapshot")
                }
                return existing.id
            }
            requireRecurringSnapshot(candidate, periodId)
        }
        if (!confirmDistinct && sameTimeSessions(candidate).any { it.id != ignoredMatch }) {
            throw PersistenceConflict("Review the existing same-time session before adding a distinct class")
        }
        sessions.insert(candidate.toEntity())
        if (candidate.periodId == null) db.advanceScheduleDate(candidate.semesterId, candidate.date)
        return candidate.id
    }

    private suspend fun requireRecurringSnapshot(session: ClassSession, periodId: UUID) {
        val period = requireNotNull(db.timetable().period(periodId)) { "Unknown timetable period" }
        require(period.semesterId == session.semesterId && period.subjectId == session.subjectId) {
            "Class session must match the period's semester and subject"
        }
        val revision = requireNotNull(db.timetable().revisionOn(periodId, session.date)) { "No effective revision on this date" }
        val override = db.dayOverrides().get(session.semesterId, session.date)?.toDomain()
        require(revision.weekday == ScheduleRules.timetableWeekday(session.date, override) &&
            revision.startTime == session.startTime && revision.endTime == session.endTime && revision.roomNumber == session.roomNumber
        ) { "Class session must match its effective timetable and calendar" }
    }

    private suspend fun cancel(sessionId: UUID, expectedRevision: Long?, reason: String?): SessionWriteResult =
        applyDecision(sessionId, expectedRevision, AttendanceDecision(AttendanceStatus.CANCELLED, VerificationMethod.MANUAL, reason), reason)

    private suspend fun applyDecision(
        sessionId: UUID,
        expectedRevision: Long?,
        decision: AttendanceDecision,
        reason: String?,
    ): SessionWriteResult {
        val session = requireNotNull(sessions.get(sessionId)) { "Unknown class session" }
        val previous = attendance.get(sessionId)
        if (previous?.revisionNumber != expectedRevision) throw PersistenceConflict("Attendance changed since it was read")
        if (decision.method == VerificationMethod.GPS) {
            require(decision.status in setOf(AttendanceStatus.PRESENT, AttendanceStatus.UNVERIFIED)) {
                "GPS provenance requires PRESENT or UNVERIFIED"
            }
            if (GpsVerificationPolicy.isProtected(previous?.toDomain())) {
                throw PersistenceConflict("GPS cannot supersede the saved attendance decision")
            }
        }
        if (decision.status == AttendanceStatus.CANCELLED && previous?.status == AttendanceStatus.CANCELLED) {
            return SessionWriteResult(sessionId, attendanceRecordId = previous.id, appliedRevisionNumber = previous.revisionNumber)
        }
        if (decision.status == AttendanceStatus.CANCELLED || previous?.status == AttendanceStatus.CANCELLED) {
            db.advanceScheduleDate(session.semesterId, session.date)
        }

        val now = Instant.ofEpochMilli(clock.millis())
        if (previous == null) {
            val id = UUID.randomUUID()
            attendance.insert(AttendanceRecordEntity(id, sessionId, decision.status, decision.method, now, now, 1, decision.note))
            return SessionWriteResult(sessionId, attendanceRecordId = id, appliedRevisionNumber = 1)
        }
        attendance.archive(AttendanceRevisionEntity(
            previous.id, previous.revisionNumber, previous.status, previous.method,
            previous.recordedAt, previous.note, now, reason,
        ))
        if (attendance.advance(previous.id, previous.revisionNumber, decision.status, decision.method, now, decision.note) != 1) {
            throw PersistenceConflict("Attendance changed during correction")
        }
        return SessionWriteResult(sessionId, attendanceRecordId = previous.id, appliedRevisionNumber = previous.revisionNumber + 1)
    }

    private suspend fun write(
        operationId: UUID,
        command: String,
        fingerprint: String,
        action: suspend () -> SessionWriteResult,
    ): SessionWriteResult = db.withTransaction {
        val prior = receipts.get(operationId)
        if (prior != null) {
            if (prior.commandType != command || prior.requestFingerprint != fingerprint) {
                throw PersistenceConflict("Operation ID was already used for a different request")
            }
            return@withTransaction prior.toDomain()
        }
        val result = action()
        receipts.insert(WriteReceiptEntity(
            operationId, command, fingerprint, result.sessionId, result.replacementSessionId,
            result.attendanceRecordId, result.appliedRevisionNumber,
        ))
        result
    }
}


private fun ClassSession.fields() = listOf(
    id.toString(), semesterId.toString(), subjectId.toString(), periodId?.toString(),
    date.toString(), startTime.toString(), endTime.toString(), roomNumber,
)

private fun AttendanceDecision.fields() = listOf(status.name, method.name, note)

/** Length framing preserves nulls and prevents user-entered delimiters from changing field boundaries. */
private fun fingerprint(fields: List<String?>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (field in fields) {
        val bytes = field?.toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes?.size ?: -1).array())
        if (bytes != null) digest.update(bytes)
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
