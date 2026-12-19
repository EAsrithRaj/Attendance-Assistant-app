package com.asrith.attendance.data

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.local.entity.AttendanceRecordEntity
import com.asrith.attendance.data.mapper.toEntity
import com.asrith.attendance.data.repository.RoomSessionAttendanceRepository
import com.asrith.attendance.domain.model.AttendanceStatus.*
import com.asrith.attendance.domain.model.VerificationMethod.GPS
import com.asrith.attendance.domain.model.VerificationMethod.MANUAL
import com.asrith.attendance.domain.repository.AttendanceDecision
import com.asrith.attendance.domain.repository.PersistenceConflict
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AttendancePersistenceTest : PersistenceFixture() {
    @Test fun sqliteEnforcesSessionForeignKeysAndRecurringAndAttendanceUniqueness() = runBlocking<Unit> {
        seedSchedule()
        val session = recurringSession()
        dbRejects<SQLiteConstraintException> { db.sessions().insert(session.copy(subjectId = UUID.randomUUID()).toEntity()) }
        val other = subject.copy(id = UUID.randomUUID(), name = "Databases")
        subjects.saveSubject(other)
        dbRejects<SQLiteConstraintException> { db.sessions().insert(session.copy(subjectId = other.id).toEntity()) }
        dbRejects<SQLiteConstraintException> { db.sessions().insert(session.copy(endTime = session.startTime).toEntity()) }
        sessions.createSession(UUID.randomUUID(), session)
        dbRejects<SQLiteConstraintException> { db.sessions().insert(session.copy(id = UUID.randomUUID()).toEntity()) }
        dbRejects<SQLiteConstraintException> {
            db.attendance().insert(AttendanceRecordEntity(UUID.randomUUID(), UUID.randomUUID(), PRESENT, MANUAL, now, now, 1, null))
        }
        sessions.recordAttendance(UUID.randomUUID(), session.id, AttendanceDecision(PRESENT, MANUAL))
        dbRejects<SQLiteConstraintException> {
            db.attendance().insert(AttendanceRecordEntity(UUID.randomUUID(), session.id, ABSENT, MANUAL, now, now, 1, null))
        }
        assertEquals(PRESENT, sessions.attendance(session.id)?.status)
    }

    @Test fun sameTimeClassesAllowExplicitDistinctOneOffsAndResolveRecurringRetries() = runBlocking<Unit> {
        seedSchedule()
        val scheduled = recurringSession()
        sessions.createSession(UUID.randomUUID(), scheduled)
        val retry = sessions.createSession(UUID.randomUUID(), scheduled.copy(id = UUID.randomUUID()))
        assertEquals(scheduled.id, retry.sessionId)

        val separate = scheduled.copy(id = UUID.randomUUID(), periodId = null, roomNumber = "Lab B")
        dbRejects<PersistenceConflict> { sessions.createSession(UUID.randomUUID(), separate) }
        assertEquals(listOf(scheduled), sessions.sameTimeSessions(separate))
        sessions.createSession(UUID.randomUUID(), separate, confirmDistinct = true)
        assertEquals(setOf(scheduled, separate), sessions.observeSessions(semester.id, date, date).first().toSet())
    }

    @Test fun correctionsAndCancellationPreserveOriginalTimestampAndAppendHistory() = runBlocking<Unit> {
        seedSchedule()
        val session = recurringSession()
        sessions.createSession(UUID.randomUUID(), session)
        val first = sessions.recordAttendance(UUID.randomUUID(), session.id, AttendanceDecision(UNVERIFIED, GPS, "Needs review"))
        val correctionTime = now.plusSeconds(12)
        val corrected = RoomSessionAttendanceRepository(db, clock(correctionTime))
        corrected.correctAttendance(UUID.randomUUID(), session.id, 1, AttendanceDecision(PRESENT, MANUAL), "Confirmed in person")
        val cancelledAt = correctionTime.plusSeconds(15)
        val cancelled = RoomSessionAttendanceRepository(db, clock(cancelledAt))
        cancelled.cancelSession(UUID.randomUUID(), session.id, 2, "Class cancelled")

        val current = requireNotNull(sessions.attendance(session.id))
        assertEquals(first.attendanceRecordId, current.id)
        assertEquals(now, current.createdAt)
        assertEquals(cancelledAt, current.recordedAt)
        assertEquals(CANCELLED, current.status)
        assertEquals(3L, current.revisionNumber)
        val history = sessions.history(current.id)
        assertEquals(listOf(UNVERIFIED, PRESENT), history.map { it.previousStatus })
        assertEquals(listOf(GPS, MANUAL), history.map { it.previousMethod })
        assertEquals(listOf(now, correctionTime), history.map { it.previousRecordedAt })
        assertEquals(listOf(correctionTime, cancelledAt), history.map { it.changedAt })
        assertEquals(listOf("Confirmed in person", "Class cancelled"), history.map { it.changeReason })
        assertEquals("Needs review", history.first().previousNote)
    }

    @Test fun sqlCannotRewriteOrDeleteHistoryOrBypassTheAudit() = runBlocking<Unit> {
        seedSchedule()
        val session = recurringSession()
        sessions.createSession(UUID.randomUUID(), session)
        sessions.recordAttendance(UUID.randomUUID(), session.id, AttendanceDecision(PRESENT, MANUAL))
        sessions.correctAttendance(UUID.randomUUID(), session.id, 1, AttendanceDecision(ABSENT, MANUAL))
        val sql = db.openHelper.writableDatabase
        dbRejects<SQLiteConstraintException> { sql.execSQL("UPDATE attendance_records SET status = 'UNVERIFIED'") }
        dbRejects<SQLiteConstraintException> { sql.execSQL("UPDATE attendance_revisions SET previousStatus = 'ABSENT'") }
        dbRejects<SQLiteConstraintException> { sql.execSQL("DELETE FROM attendance_revisions") }
        dbRejects<SQLiteConstraintException> { sql.execSQL("INSERT OR REPLACE INTO attendance_revisions SELECT * FROM attendance_revisions") }
        dbRejects<SQLiteConstraintException> { sql.execSQL("DELETE FROM attendance_records") }
        dbRejects<SQLiteConstraintException> { sql.execSQL("UPDATE class_sessions SET roomNumber = 'New room'") }
        dbRejects<SQLiteConstraintException> { sql.execSQL("DELETE FROM subjects") }
        assertEquals(PRESENT, sessions.history(requireNotNull(sessions.attendance(session.id)).id).single().previousStatus)
    }

    @Test fun replayAfterLaterCorrectionReturnsOriginalReceiptAndDetectsPayloadConflict() = runBlocking<Unit> {
        seedSchedule()
        val session = recurringSession()
        sessions.createSession(UUID.randomUUID(), session)
        val initial = AttendanceDecision(PRESENT, MANUAL)
        val operation = UUID.randomUUID()
        val original = sessions.recordAttendance(operation, session.id, initial)
        sessions.correctAttendance(UUID.randomUUID(), session.id, 1, AttendanceDecision(ABSENT, MANUAL))
        assertEquals(original, sessions.recordAttendance(operation, session.id, initial))
        dbRejects<PersistenceConflict> { sessions.recordAttendance(operation, session.id, initial.copy(note = "Changed request")) }
        dbRejects<PersistenceConflict> { sessions.correctAttendance(UUID.randomUUID(), session.id, 1, initial) }
        assertEquals(ABSENT, sessions.attendance(session.id)?.status)
        assertEquals(1, sessions.history(requireNotNull(original.attendanceRecordId)).size)
    }

    @Test fun concurrentRetriesCommitOneDecision() = runBlocking<Unit> {
        seedSchedule()
        val session = recurringSession()
        sessions.createSession(UUID.randomUUID(), session)
        val operation = UUID.randomUUID()
        val writes = List(5) { async { sessions.recordAttendance(operation, session.id, AttendanceDecision(PRESENT, MANUAL)) } }
        assertEquals(1, writes.awaitAll().distinct().size)
        assertEquals(1, sessions.observeAttendance(semester.id, date, date).first().size)
    }

    @Test fun aSupersededSessionCannotForkIntoAnotherReplacement() = runBlocking<Unit> {
        seedSchedule()
        val original = recurringSession()
        sessions.createSession(UUID.randomUUID(), original)
        val first = original.copy(id = UUID.randomUUID(), periodId = null, date = date.plusDays(1))
        sessions.rescheduleSession(UUID.randomUUID(), original.id, null, first)
        val fork = first.copy(id = UUID.randomUUID(), date = date.plusDays(2))
        dbRejects<PersistenceConflict> {
            sessions.rescheduleSession(UUID.randomUUID(), original.id, 1, fork)
        }
        assertNull(sessions.session(fork.id))
        assertEquals(first, sessions.session(first.id))
    }

    @Test fun invalidReplacementRollsBackCancellationAndAValidRetryPreservesHistory() = runBlocking<Unit> {
        seedSchedule()
        val original = recurringSession()
        sessions.createSession(UUID.randomUUID(), original)
        val recorded = sessions.recordAttendance(UUID.randomUUID(), original.id, AttendanceDecision(PRESENT, MANUAL))
        val operation = UUID.randomUUID()
        val badReplacement = original.copy(id = UUID.randomUUID(), periodId = null, date = semester.endDate)
        dbRejects<IllegalArgumentException> {
            sessions.rescheduleSession(operation, original.id, 1, badReplacement)
        }
        val attendanceId = requireNotNull(recorded.attendanceRecordId)
        assertEquals(PRESENT, sessions.attendance(original.id)?.status)
        assertTrue(sessions.history(attendanceId).isEmpty())
        assertNull(db.receipts().get(operation))
        assertNull(sessions.session(badReplacement.id))

        val goodReplacement = badReplacement.copy(date = original.date.plusDays(1), startTime = LocalTime.of(9, 30))
        val outcome = sessions.rescheduleSession(operation, original.id, 1, goodReplacement)
        assertEquals(outcome, sessions.rescheduleSession(operation, original.id, 1, goodReplacement))
        assertEquals(original, sessions.session(original.id))
        assertEquals(goodReplacement, sessions.session(requireNotNull(outcome.replacementSessionId)))
        assertNull(sessions.attendance(goodReplacement.id))
        assertEquals(CANCELLED, sessions.attendance(original.id)?.status)
        assertEquals(PRESENT, sessions.history(attendanceId).single().previousStatus)
    }

    @Test fun unverifiedStaysDistinctAndSubjectDeactivationPreservesHistory() = runBlocking<Unit> {
        seedSchedule()
        val session = recurringSession()
        sessions.createSession(UUID.randomUUID(), session)
        dbRejects<IllegalArgumentException> {
            sessions.recordAttendance(UUID.randomUUID(), session.id, AttendanceDecision(ABSENT, GPS))
        }
        sessions.recordAttendance(UUID.randomUUID(), session.id, AttendanceDecision(UNVERIFIED, GPS))
        subjects.deactivateSubject(subject.id)
        assertTrue(subjects.observeSubjects(activeOnly = true).first().isEmpty())
        assertEquals(false, subjects.subject(subject.id)?.isActive)
        assertEquals(session, sessions.session(session.id))
        assertEquals(UNVERIFIED, sessions.attendance(session.id)?.status)
        assertEquals(listOf(revision), timetable.scheduledRevisions(semester.id, date))
    }
}
