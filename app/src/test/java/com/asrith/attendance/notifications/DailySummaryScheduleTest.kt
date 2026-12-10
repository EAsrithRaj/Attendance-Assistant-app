package com.asrith.attendance.notifications

import com.asrith.attendance.domain.model.Semester
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DailySummaryScheduleTest {
    private val time = DailySummaryPreferences().time

    @Test fun defaultAndCustomTimesUseSemesterZone() {
        val semester = semester("Asia/Kolkata")
        val now = Instant.parse("2026-03-10T11:00:00Z")
        assertEquals(Instant.parse("2026-03-10T15:00:00Z"), next(semester, now).cutoff)
        assertEquals(
            Instant.parse("2026-03-10T12:45:00Z"),
            next(semester, now, LocalTime.of(18, 15)).cutoff,
        )
        val editedSemester = semester.copy(zoneId = ZoneId.of("Asia/Tokyo"))
        assertEquals(Instant.parse("2026-03-10T11:30:00Z"), next(editedSemester, now).cutoff)
    }

    @Test fun localDateAndSlotAreStableOnReconciliationAndLateRunsStayOnTheSameDay() {
        val semester = semester("Asia/Kolkata")
        val initial = next(semester, Instant.parse("2026-03-10T11:00:00Z"))
        val late = next(semester, Instant.parse("2026-03-10T17:00:00Z"))
        assertEquals(initial, late)
        assertEquals(initial.workName, late.workName)
        val handled = next(semester, Instant.parse("2026-03-10T17:00:00Z"), handled = setOf(initial.date))
        assertEquals(initial.date.plusDays(1), handled.date)
        val pastMidnight = next(semester, Instant.parse("2026-03-10T18:31:00Z"))
        assertEquals(handled, pastMidnight)
    }

    @Test fun daylightSavingTransitionKeepsLocalTargetAndHandlesGapAndOverlap() {
        val semester = semester("America/New_York")
        val before = next(semester, Instant.parse("2026-03-07T17:00:00Z"))
        val after = next(semester, Instant.parse("2026-03-08T17:00:00Z"))
        assertEquals(23 * 3600L, after.cutoff.epochSecond - before.cutoff.epochSecond)
        assertEquals(time, after.cutoff.atZone(semester.zoneId).toLocalTime())
        val gap = next(semester, Instant.parse("2026-03-08T05:00:00Z"), LocalTime.of(2, 30))
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"), gap.cutoff)
        val overlap = next(semester, Instant.parse("2026-11-01T04:00:00Z"), LocalTime.of(1, 30))
        assertEquals(Instant.parse("2026-11-01T06:30:00Z"), overlap.cutoff)
    }

    @Test fun noWorkAfterSemesterOrWhileDisabledAndStartsWithNextSemester() {
        val semester = semester("Asia/Kolkata").copy(
            startDate = LocalDate.parse("2026-04-01"),
            endDate = LocalDate.parse("2026-08-31"),
            lastInstructionalDate = LocalDate.parse("2026-08-25"),
        )
        assertEquals(semester.startDate, next(semester, Instant.parse("2026-03-10T10:00:00Z")).date)
        assertNull(nextDailySummary(listOf(semester), Instant.parse("2026-09-01T10:00:00Z"), DailySummaryPreferences(true)) { false })
        assertNull(nextDailySummary(listOf(semester), Instant.parse("2026-08-30T10:00:00Z"), DailySummaryPreferences()) { false })
    }

    private fun next(
        semester: Semester,
        now: Instant,
        time: LocalTime = this.time,
        handled: Set<LocalDate> = emptySet(),
    ) = requireNotNull(nextDailySummary(listOf(semester), now, DailySummaryPreferences(true, time)) { it in handled })

    private fun semester(zone: String) = Semester(
        UUID.randomUUID(), "College", LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-20"),
        LocalDate.parse("2026-12-31"), ZoneId.of(zone),
    )
}
