package com.asrith.attendance.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.repository.RoomAttendanceSummaryRepository
import com.asrith.attendance.domain.model.AttendanceStatus.*
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import com.asrith.attendance.domain.repository.PersistenceConflict
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatedSessionChangesTest : PersistenceFixture() {
    @Test fun datedEditCarriesAttendanceOnceAndPreservesTheTemplateAndAudit() = runBlocking<Unit> {
        seedSchedule()
        val original = recurringSession()
        val present = sessions.saveManualAttendance(UUID.randomUUID(), original, null, PRESENT)
        val replacement = original.copy(
            id = UUID.randomUUID(), periodId = null, startTime = LocalTime.of(10, 0), endTime = LocalTime.of(11, 0),
        )
        val command = UUID.randomUUID()
        val first = sessions.editDatedSession(command, original, 1, replacement)
        assertEquals(first, sessions.editDatedSession(command, original, 1, replacement))
        assertEquals(original, sessions.session(original.id))
        assertEquals(replacement, sessions.session(replacement.id))
        assertEquals(PRESENT, sessions.attendance(replacement.id)?.status)
        assertEquals(CANCELLED, sessions.attendance(original.id)?.status)
        assertEquals(PRESENT, sessions.history(requireNotNull(present.attendanceRecordId)).single().previousStatus)
        assertEquals(listOf(revision), timetable.scheduledRevisions(semester.id, date.plusWeeks(1)))
        dbRejects<PersistenceConflict> {
            sessions.saveManualAttendance(UUID.randomUUID(), original, 2, PRESENT, restoreCancelled = true)
        }
        val summary = RoomAttendanceSummaryRepository(db.sessions())
            .observeSummary(AttendanceSummaryScope(semester.id, semester.zoneId, date, date, now)).first()
        assertEquals(1L, summary.overall.confirmedPeriods)
        assertEquals(1, summary.overall.cancelled)
    }

    @Test fun anUnmarkedTemplateCanBeEditedOrCancelledWithoutChangingOthers() = runBlocking<Unit> {
        seedSchedule()
        val original = recurringSession()
        val replacement = original.copy(id = UUID.randomUUID(), periodId = null, roomNumber = "New room")
        sessions.editDatedSession(UUID.randomUUID(), original, null, replacement)
        assertNull(sessions.attendance(replacement.id))
        assertEquals(CANCELLED, sessions.attendance(original.id)?.status)

        val other = recurringSession(date.plusWeeks(1))
        val result = sessions.saveManualAttendance(UUID.randomUUID(), other, null, CANCELLED, reason = "Removed from this date")
        assertEquals(other.id, result.sessionId)
        assertEquals("Removed from this date", sessions.attendance(other.id)?.note)
        assertEquals(listOf(revision), timetable.scheduledRevisions(semester.id, other.date))
    }

    @Test fun aCancelledAttendanceCanBeExplicitlyCorrectedWhileUnverifiedStaysDistinct() = runBlocking<Unit> {
        seedSchedule()
        val original = recurringSession()
        val first = sessions.saveManualAttendance(UUID.randomUUID(), original, null, UNVERIFIED)
        sessions.saveManualAttendance(UUID.randomUUID(), original, 1, CANCELLED, reason = "Cancelled manually")
        sessions.saveManualAttendance(UUID.randomUUID(), original, 2, UNVERIFIED, restoreCancelled = true)
        assertEquals(UNVERIFIED, sessions.attendance(original.id)?.status)
        assertEquals(listOf(UNVERIFIED, CANCELLED), sessions.history(requireNotNull(first.attendanceRecordId)).map { it.previousStatus })
        val summary = RoomAttendanceSummaryRepository(db.sessions())
            .observeSummary(AttendanceSummaryScope(semester.id, semester.zoneId, date, date, now)).first()
        assertNull(summary.overall.confirmedRatio)
        assertEquals(1, summary.overall.unverified)
    }
}
