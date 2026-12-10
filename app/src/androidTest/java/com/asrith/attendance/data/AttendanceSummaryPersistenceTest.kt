package com.asrith.attendance.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.repository.RoomAttendanceSummaryRepository
import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.AttendanceStatus.*
import com.asrith.attendance.domain.model.AttendanceSummary
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import com.asrith.attendance.domain.model.ConfirmedAttendanceRatio
import com.asrith.attendance.domain.model.VerificationMethod.MANUAL
import com.asrith.attendance.domain.repository.AttendanceDecision
import com.asrith.attendance.domain.repository.AttendanceSummaryRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AttendanceSummaryPersistenceTest : PersistenceFixture() {
    private val summaries: AttendanceSummaryRepository by lazy { RoomAttendanceSummaryRepository(db.sessions()) }

    @Test fun leftJoinIncludesUnmarkedSessionsAndInactiveSubjectHistory() = runBlocking<Unit> {
        seedSchedule()
        val unmarked = recurringSession()
        val unverified = unmarked.copy(
            id = UUID.randomUUID(), periodId = null, startTime = LocalTime.of(10, 0), endTime = LocalTime.of(11, 0),
        )
        sessions.createSession(UUID.randomUUID(), unmarked)
        sessions.createSession(UUID.randomUUID(), unverified)
        sessions.recordAttendance(UUID.randomUUID(), unverified.id, AttendanceDecision(UNVERIFIED, MANUAL))
        subjects.deactivateSubject(subject.id)

        val result = summaries.observeSummary(scope()).first()
        val expected = AttendanceCounts(unmarked = 1, unverified = 1)
        assertEquals(expected, result.overall)
        assertEquals(mapOf(subject.id to expected), result.bySubject)
        assertNull(result.overall.confirmedRatio)
        assertNull(result.meetsOverallTarget)
    }

    @Test fun aLiveSummaryUsesCurrentCorrectionsEvenWhenRecordedAfterTheClassCutoff() = runBlocking<Unit> {
        seedSchedule()
        val absent = recurringSession()
        val unresolved = absent.copy(
            id = UUID.randomUUID(), periodId = null, startTime = LocalTime.of(10, 0), endTime = LocalTime.of(11, 0),
        )
        sessions.createSession(UUID.randomUUID(), absent)
        sessions.createSession(UUID.randomUUID(), unresolved)
        val original = sessions.recordAttendance(UUID.randomUUID(), absent.id, AttendanceDecision(ABSENT, MANUAL))
        sessions.recordAttendance(UUID.randomUUID(), unresolved.id, AttendanceDecision(UNVERIFIED, MANUAL))

        observeUpdates(scope(asOf = Instant.parse("2027-01-04T06:00:00Z"))) {
            val initial = receive()
            assertEquals(AttendanceCounts(absent = 1, unverified = 1), initial.overall)
            assertEquals(ConfirmedAttendanceRatio(0, 1), initial.overall.confirmedRatio)

            sessions.correctAttendance(UUID.randomUUID(), absent.id, 1, AttendanceDecision(PRESENT, MANUAL))
            val corrected = receive()
            assertEquals(AttendanceCounts(present = 1, unverified = 1), corrected.overall)
            assertEquals(ConfirmedAttendanceRatio(1, 1), corrected.overall.confirmedRatio)
            assertEquals(ABSENT, sessions.history(requireNotNull(original.attendanceRecordId)).single().previousStatus)

            sessions.correctAttendance(UUID.randomUUID(), unresolved.id, 1, AttendanceDecision(ABSENT, MANUAL))
            val verified = receive()
            assertEquals(AttendanceCounts(present = 1, absent = 1), verified.overall)
            assertEquals(ConfirmedAttendanceRatio(1, 2), verified.overall.confirmedRatio)
        }
    }

    @Test fun cancellingAConfirmedClassRemovesItAndReinstatementCanBeUnverified() = runBlocking<Unit> {
        seedSchedule()
        val saved = recurringSession()
        sessions.createSession(UUID.randomUUID(), saved)
        sessions.recordAttendance(UUID.randomUUID(), saved.id, AttendanceDecision(PRESENT, MANUAL))

        observeUpdates(scope()) {
            assertEquals(AttendanceCounts(present = 1), receive().overall)
            sessions.cancelSession(UUID.randomUUID(), saved.id, expectedRevision = 1)
            val cancelled = receive()
            assertEquals(AttendanceCounts(cancelled = 1), cancelled.overall)
            assertNull(cancelled.overall.confirmedRatio)
            assertNull(cancelled.meetsOverallTarget)

            sessions.correctAttendance(UUID.randomUUID(), saved.id, 2, AttendanceDecision(UNVERIFIED, MANUAL))
            assertEquals(AttendanceCounts(unverified = 1), receive().overall)
        }
    }

    @Test fun reschedulingEmitsACancelledOriginalAndAnUnmarkedReplacementTogether() = runBlocking<Unit> {
        seedSchedule()
        val original = recurringSession()
        val replacement = original.copy(
            id = UUID.randomUUID(), periodId = null, startTime = LocalTime.of(11, 0), endTime = LocalTime.of(12, 0),
        )
        sessions.createSession(UUID.randomUUID(), original)
        sessions.recordAttendance(UUID.randomUUID(), original.id, AttendanceDecision(PRESENT, MANUAL))

        observeUpdates(scope()) {
            assertEquals(AttendanceCounts(present = 1), receive().overall)
            sessions.rescheduleSession(UUID.randomUUID(), original.id, 1, replacement)
            assertEquals(AttendanceCounts(unmarked = 1, cancelled = 1), receive().overall)

            sessions.recordAttendance(UUID.randomUUID(), replacement.id, AttendanceDecision(ABSENT, MANUAL))
            val result = receive()
            assertEquals(AttendanceCounts(absent = 1, cancelled = 1), result.overall)
            assertEquals(ConfirmedAttendanceRatio(0, 1), result.overall.confirmedRatio)
        }
    }

    @Test fun summaryUsesSavedSessionsInTheRequestedSemesterAndDateRange() = runBlocking<Unit> {
        seedSchedule()
        val first = recurringSession()
        val unmaterializedDate = date.plusWeeks(1)
        val later = first.copy(id = UUID.randomUUID(), periodId = null, date = date.plusDays(2))
        val otherSemester = semester.copy(
            id = UUID.randomUUID(),
            startDate = semester.startDate.plusWeeks(6),
            lastInstructionalDate = semester.lastInstructionalDate.plusWeeks(6),
            endDate = semester.endDate.plusWeeks(6),
        )
        calendars.saveSemester(otherSemester)
        val other = later.copy(id = UUID.randomUUID(), semesterId = otherSemester.id, date = otherSemester.startDate)
        sessions.createSession(UUID.randomUUID(), first)
        sessions.createSession(UUID.randomUUID(), later)
        sessions.createSession(UUID.randomUUID(), other)
        assertTrue(timetable.scheduledRevisions(semester.id, unmaterializedDate).isNotEmpty())

        val cutoff = Instant.parse("2027-04-01T00:00:00Z")
        val narrow = summaries.observeSummary(scope(asOf = cutoff)).first()
        assertEquals(AttendanceCounts(unmarked = 1), narrow.overall)
        val wide = summaries.observeSummary(scope(through = other.date, asOf = cutoff)).first()
        assertEquals(AttendanceCounts(unmarked = 2), wide.overall)
    }

    private fun scope(through: LocalDate = date, asOf: Instant = now) =
        AttendanceSummaryScope(semester.id, semester.zoneId, date, through, asOf)

    private suspend fun observeUpdates(
        scope: AttendanceSummaryScope,
        assertUpdates: suspend ReceiveChannel<AttendanceSummary>.() -> Unit,
    ) = coroutineScope {
        val updates = Channel<AttendanceSummary>(Channel.UNLIMITED)
        val collector = launch { summaries.observeSummary(scope).collect { updates.send(it) } }
        try {
            withTimeout(10_000) { updates.assertUpdates() }
        } finally {
            collector.cancelAndJoin()
            updates.cancel()
        }
    }
}
