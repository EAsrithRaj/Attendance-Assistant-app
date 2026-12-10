package com.asrith.attendance.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.domain.model.AttendanceStatus.*
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.scheduling.DatedSchedule
import com.asrith.attendance.domain.scheduling.PeriodPlan
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManualAttendanceCommandTest : PersistenceFixture() {
    @Test fun aPreviewWritesNothingUntilConfirmationAndAConfirmedRetryKeepsOneRecord() = runBlocking<Unit> {
        seedSchedule()
        val preview = DatedSchedule.resolve(
            semester, date, null, listOf(PeriodPlan(period, listOf(revision))), emptyList(), emptyList(),
        ).single()
        val draft = preview.session
        assertNull(sessions.session(draft.id))
        assertNull(sessions.attendance(draft.id))

        val operation = UUID.randomUUID()
        val result = sessions.saveManualAttendance(operation, draft, null, UNVERIFIED)
        assertEquals(draft, sessions.session(result.sessionId))
        assertEquals(UNVERIFIED, sessions.attendance(result.sessionId)?.status)
        assertEquals(result, sessions.saveManualAttendance(operation, draft, null, UNVERIFIED))
        dbRejects<PersistenceConflict> { sessions.saveManualAttendance(operation, draft, null, PRESENT) }
    }

    @Test fun aStaleReviewCannotOverwriteARoomResultAndAnExplicitCorrectionIsAudited() = runBlocking<Unit> {
        seedSchedule()
        val saved = recurringSession()
        val initial = sessions.saveManualAttendance(UUID.randomUUID(), saved, null, PRESENT)
        dbRejects<PersistenceConflict> { sessions.saveManualAttendance(UUID.randomUUID(), saved, null, ABSENT) }
        assertEquals(PRESENT, sessions.attendance(saved.id)?.status)

        val corrected = sessions.saveManualAttendance(UUID.randomUUID(), saved, expectedRevision = 1, status = ABSENT)
        assertEquals(initial.attendanceRecordId, corrected.attendanceRecordId)
        assertEquals(ABSENT, sessions.attendance(saved.id)?.status)
        assertEquals(PRESENT, sessions.history(requireNotNull(initial.attendanceRecordId)).single().previousStatus)
    }

    @Test fun failedConfirmationRollsBackTheNewSessionAndHasNoReceipt() = runBlocking<Unit> {
        seedSchedule()
        val candidate = recurringSession()
        val operation = UUID.randomUUID()
        dbRejects<PersistenceConflict> { sessions.saveManualAttendance(operation, candidate, expectedRevision = 7, status = ABSENT) }
        assertNull(sessions.session(candidate.id))
        assertNull(db.receipts().get(operation))
    }

    @Test fun aSameTimeClassRequiresAnExplicitDistinctConfirmation() = runBlocking<Unit> {
        seedSchedule()
        val recurring = recurringSession()
        val oneOff = recurring.copy(id = UUID.randomUUID(), periodId = null, roomNumber = "Other room")
        sessions.createSession(UUID.randomUUID(), oneOff)

        dbRejects<PersistenceConflict> { sessions.saveManualAttendance(UUID.randomUUID(), recurring, null, PRESENT) }
        assertNull(sessions.session(recurring.id))
        sessions.saveManualAttendance(UUID.randomUUID(), recurring, null, PRESENT, confirmDistinct = true)
        assertEquals(PRESENT, sessions.attendance(recurring.id)?.status)
        assertNull(sessions.attendance(oneOff.id))
    }

    @Test fun cancelledAndFutureClassesCannotBeMarkedByTheManualCommand() = runBlocking<Unit> {
        seedSchedule()
        val cancelled = recurringSession()
        sessions.createSession(UUID.randomUUID(), cancelled)
        sessions.cancelSession(UUID.randomUUID(), cancelled.id, expectedRevision = null)
        dbRejects<PersistenceConflict> {
            sessions.saveManualAttendance(UUID.randomUUID(), cancelled, expectedRevision = 1, status = PRESENT)
        }
        assertEquals(CANCELLED, sessions.attendance(cancelled.id)?.status)

        val future = recurringSession(date.plusWeeks(1))
        dbRejects<IllegalArgumentException> { sessions.saveManualAttendance(UUID.randomUUID(), future, null, PRESENT) }
        assertNull(sessions.session(future.id))
    }
}
