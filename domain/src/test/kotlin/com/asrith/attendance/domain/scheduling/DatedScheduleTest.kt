package com.asrith.attendance.domain.scheduling

import com.asrith.attendance.domain.model.*
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class DatedScheduleTest {
    private val date = LocalDate.of(2027, 1, 4)
    private val semester = Semester(UUID(0, 1), "Spring", date, date.plusWeeks(4), date.plusWeeks(5), ZoneId.of("Asia/Kolkata"))
    private val period = TimetablePeriod(UUID(0, 2), semester.id, UUID(0, 3))
    private val revision = TimetablePeriodRevision(
        period.id, date, date.plusWeeks(2), DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(10, 0), "A",
    )
    private val plan = PeriodPlan(period, listOf(revision))

    @Test fun previewsTheEffectiveScheduleWithStableIdentity() {
        val replacement = revision.copy(effectiveFrom = date.plusWeeks(2), effectiveUntilExclusive = date.plusWeeks(4), roomNumber = "B")
        val revised = plan.copy(revisions = listOf(revision, replacement))
        val first = DatedSchedule.resolve(semester, date, null, listOf(revised), emptyList(), emptyList()).single()
        val again = DatedSchedule.resolve(semester, date, null, listOf(revised), emptyList(), emptyList()).single()
        val later = DatedSchedule.resolve(semester, date.plusWeeks(2), null, listOf(revised), emptyList(), emptyList()).single()
        assertEquals(first.session.id, again.session.id)
        assertNotEquals(first.session.id, later.session.id)
        assertEquals("A", first.session.roomNumber)
        assertEquals("B", later.session.roomNumber)
        assertFalse(first.persisted)
        assertNull(first.attendance)
    }

    @Test fun savedCancellationSuppressesItsTemplateAndKeepsTheOneOffReplacement() {
        val scheduled = ClassSession(UUID(0, 4), semester.id, period.subjectId, period.id, date, revision.startTime, revision.endTime, "Original")
        val additional = scheduled.copy(id = UUID(0, 5), periodId = null, roomNumber = "Replacement")
        val auditTime = Instant.EPOCH
        val cancelled = AttendanceRecord(UUID(0, 6), scheduled.id, AttendanceStatus.CANCELLED, VerificationMethod.MANUAL, auditTime, auditTime, 1, null)
        val result = DatedSchedule.resolve(semester, date, null, listOf(plan), listOf(scheduled, additional), listOf(cancelled))
        assertEquals(2, result.size)
        assertEquals(cancelled, result.first { it.session.id == scheduled.id }.attendance)
        assertEquals("Original", result.first { it.session.id == scheduled.id }.session.roomNumber)
        assertTrue(result.first { it.session.id == additional.id }.persisted)
    }

    @Test fun overridesSuppressTemplatesOrSelectTheConfiguredWeekday() {
        val holiday = SemesterDayOverride(semester.id, date, SemesterDayKind.HOLIDAY, null, null)
        assertTrue(DatedSchedule.resolve(semester, date, holiday, listOf(plan), emptyList(), emptyList()).isEmpty())
        val saturday = date.plusDays(5)
        val special = holiday.copy(date = saturday, kind = SemesterDayKind.SPECIAL_WORKING, followWeekday = DayOfWeek.MONDAY)
        val row = DatedSchedule.resolve(semester, saturday, special, listOf(plan), emptyList(), emptyList()).single()
        assertEquals(saturday, row.session.date)
        assertTrue(DatedSchedule.resolve(semester, saturday, special.copy(followWeekday = null), listOf(plan), emptyList(), emptyList()).isEmpty())
    }
}
