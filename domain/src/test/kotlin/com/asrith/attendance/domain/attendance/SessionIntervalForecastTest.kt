package com.asrith.attendance.domain.attendance

import com.asrith.attendance.domain.model.*
import com.asrith.attendance.domain.repository.AttendanceForecastSnapshot
import com.asrith.attendance.domain.scheduling.SessionInterval
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class SessionIntervalForecastTest {
    private val newYork = ZoneId.of("America/New_York")

    @Test fun springForwardGapIsFlaggedAndNeverCountsAsACompletedAbsence() {
        val date = LocalDate.of(2027, 3, 14)
        val snapshot = fixture(date, LocalTime.of(2, 45), LocalTime.of(3, 0))
        val session = snapshot.sessions.single()
        val cutoff = Instant.parse("2027-03-14T07:05:00Z")
        val forecast = AttendanceForecast.resolve(snapshot, cutoff)
        assertEquals(0L, forecast.current.conducted)
        assertEquals(date, forecast.invalidIntervals.single().key.date)
        assertTrue(forecast.remaining.isEmpty())
        val result = requireNotNull(AttendanceScenario.forDate(forecast, date).evaluate(forecast, date))
        assertTrue(ForecastUncertainty.INVALID_INTERVALS in result.uncertainty)
        val summary = AttendanceCalculator.calculate(AttendanceSummaryScope(snapshot.semester.id, newYork, date, date, cutoff), listOf(
            SavedSessionAttendance(session.id, session.semesterId, session.subjectId, date, session.startTime, session.endTime, AttendanceStatus.ABSENT),
        ))
        assertEquals(setOf(session.id), summary.invalidIntervals)
        assertEquals(0L, summary.overall.confirmedPeriods)
    }

    @Test fun normalAndOverlapIntervalsHaveOneConsistentEndCutoff() {
        val overlap = LocalDate.of(2027, 11, 7)
        val ordinary = overlap.plusDays(1)
        for (date in listOf(overlap, ordinary)) {
            val start = LocalTime.of(1, 15)
            val end = LocalTime.of(1, 45)
            val expectedEnd = Instant.parse("${date}T06:45:00Z")
            val interval = requireNotNull(SessionInterval.resolve(date, start, end, newYork))
            assertEquals(Instant.parse("${date}T06:15:00Z"), interval.start)
            assertEquals(expectedEnd, interval.end)
            val snapshot = fixture(date, start, end)
            assertEquals(0L, AttendanceForecast.resolve(snapshot, expectedEnd.minusNanos(1)).current.conducted)
            assertEquals(AttendanceProjection(0, 1), AttendanceForecast.resolve(snapshot, expectedEnd).current)
        }
        val spring = LocalDate.of(2027, 3, 14)
        assertNotNull(SessionInterval.resolve(spring, LocalTime.of(1, 45), LocalTime.of(3, 15), newYork))
        assertNull(SessionInterval.resolve(spring, LocalTime.NOON, LocalTime.NOON, newYork))
    }

    private fun fixture(date: LocalDate, start: LocalTime, end: LocalTime): AttendanceForecastSnapshot {
        val term = Semester(UUID.randomUUID(), "Term", date, date, date, newYork)
        val session = ClassSession(UUID.randomUUID(), term.id, UUID.randomUUID(), null, date, start, end, null)
        val record = AttendanceRecord(UUID.randomUUID(), session.id, AttendanceStatus.ABSENT, VerificationMethod.MANUAL,
            Instant.EPOCH, Instant.EPOCH, 1, null)
        return AttendanceForecastSnapshot(term, emptyList(), emptyList(), listOf(session), listOf(record))
    }
}
