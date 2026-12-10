package com.asrith.attendance.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.domain.attendance.LeaveConfidence
import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.repository.AttendanceDecision
import com.asrith.attendance.notifications.summaryText
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DailySummaryPersistenceTest : PersistenceFixture() {
    @Test fun countsUseSemesterLocalCutoffAndPreserveRecordsAndAudit() = runBlocking<Unit> {
        seedSchedule()
        val cutoff = date.atTime(20, 30).atZone(semester.zoneId).toInstant()
        val workspace = AttendanceWorkspace(db, clock(cutoff))
        // The Monday recurring period ends without a saved session.
        val present = add(date, 11, 12, AttendanceStatus.PRESENT)
        add(date, 12, 13, AttendanceStatus.ABSENT)
        add(date, 13, 14, AttendanceStatus.UNVERIFIED)
        add(date, 14, 15, null)
        add(date, 15, 16, AttendanceStatus.PRESENT)
        add(date, 19, 21, AttendanceStatus.ABSENT)
        add(date, 21, 22, AttendanceStatus.CANCELLED)
        val tomorrow = add(date.plusDays(1), 9, 10, null)
        sessions.correctAttendance(UUID.randomUUID(), present, 1,
            AttendanceDecision(AttendanceStatus.UNVERIFIED, VerificationMethod.MANUAL))
        val before = workspace.forecasts.read(semester.id)
        val recordId = requireNotNull(sessions.attendance(present)).id
        val audit = sessions.history(recordId)
        assertEquals(1, audit.size)

        val summary = requireNotNull(workspace.intelligence.dailySummary(semester.id, cutoff))
        assertEquals(date, summary.date)
        assertEquals(AttendanceCounts(present = 1, absent = 1, unverified = 2, unmarked = 1), summary.completed)
        assertEquals(1, summary.expectedUnmarked)
        assertEquals(1, summary.unfinished)
        assertEquals(1, summary.cancelled)
        assertEquals(2L, summary.overall.conducted)
        assertEquals(tomorrow, summary.tomorrow?.periods?.single()?.key?.oneOffId)
        assertTrue(summaryText(summary, mapOf(subject.id to subject.name)).contains("09:00–10:00 Algorithms"))
        assertEquals(before, workspace.forecasts.read(semester.id))
        assertEquals(audit, sessions.history(recordId))
        assertNull(sessions.attendance(tomorrow))
    }

    @Test fun morningPlansRequireCurrentCoverageAndUnknownAttendanceIsNotZeroPercent() = runBlocking<Unit> {
        seedSchedule()
        val cutoff = date.atTime(20, 30).atZone(semester.zoneId).toInstant()
        val workspace = AttendanceWorkspace(db, clock(cutoff))
        val engine = workspace.intelligence
        val today = recurringSession()
        sessions.createSession(UUID.randomUUID(), today)
        val tomorrow = date.plusDays(1)
        add(tomorrow, 9, 10, null)
        val unknown = requireNotNull(engine.dailySummary(semester.id, cutoff))
        assertNull(unknown.overall.percentage)
        assertNull(unknown.overall.additionalMisses)
        assertEquals(LeaveConfidence.INSUFFICIENT_DATA, unknown.recommendation.wholeDay.confidence)
        assertTrue(summaryText(unknown, emptyMap()).contains("Conditional"))

        sessions.recordAttendance(UUID.randomUUID(), today.id, AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL))
        for (hour in 10..12) add(date, hour, hour + 1, AttendanceStatus.PRESENT)
        val unconfirmed = requireNotNull(engine.dailySummary(semester.id, cutoff))
        assertEquals(LeaveConfidence.CONDITIONAL, unconfirmed.recommendation.wholeDay.confidence)
        val forecast = requireNotNull(engine.observe(semester.id, flowOf(cutoff)).first()).forecast
        engine.confirm(forecast, tomorrow)
        val safe = requireNotNull(engine.dailySummary(semester.id, cutoff))
        assertTrue(safe.tomorrowCovered)
        assertEquals(1L, safe.absenceBudget)
        assertEquals(LeaveConfidence.SAFE, safe.recommendation.wholeDay.confidence)
        assertTrue(summaryText(safe, emptyMap()).contains("Miss whole day · Safe"))
        // Load the same stored confirmation after a schedule edit with no intervening UI observer.
        add(tomorrow, 10, 11, null)
        val stale = requireNotNull(engine.dailySummary(semester.id, cutoff))
        assertFalse(stale.tomorrowCovered)
        val text = summaryText(stale, emptyMap())
        assertTrue(text.contains("Conditional"))
        assertFalse(text.contains("· Safe"))
    }

    private suspend fun add(day: LocalDate, from: Int, to: Int, status: AttendanceStatus?): UUID {
        val session = recurringSession(day).copy(periodId = null, startTime = LocalTime.of(from, 0), endTime = LocalTime.of(to, 0))
        sessions.createSession(UUID.randomUUID(), session)
        when (status) {
            AttendanceStatus.CANCELLED -> sessions.cancelSession(UUID.randomUUID(), session.id, null)
            null -> Unit
            else -> sessions.recordAttendance(UUID.randomUUID(), session.id, AttendanceDecision(status, VerificationMethod.MANUAL))
        }
        return session.id
    }
}
