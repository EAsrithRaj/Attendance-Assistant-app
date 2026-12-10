package com.asrith.attendance.domain.attendance

import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.AttendanceStatus.*
import com.asrith.attendance.domain.model.AttendanceSummary
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import com.asrith.attendance.domain.model.ConfirmedAttendanceRatio
import com.asrith.attendance.domain.model.SavedSessionAttendance
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class AttendanceCalculatorTest {
    private val day = LocalDate.of(2027, 1, 4)
    private val semester = UUID(0, 1)
    private val firstSubject = UUID(0, 2)
    private val secondSubject = UUID(0, 3)
    private val scope = AttendanceSummaryScope(
        semester, ZoneId.of("Asia/Kolkata"), day, day.plusDays(1), Instant.parse("2027-01-06T00:00:00Z"),
    )

    @Test fun separatesAllStatusesAndExcludesUnresolvedAndCancelledFromTheRatio() {
        val result = AttendanceCalculator.calculate(scope, listOf(
            row(1, PRESENT), row(2, ABSENT), row(3, UNVERIFIED), row(4, null), row(5, CANCELLED),
        ))

        assertEquals(AttendanceCounts(1, 1, 1, 1, 1), result.overall)
        assertEquals(mapOf(firstSubject to result.overall), result.bySubject)
        assertEquals(ConfirmedAttendanceRatio(1, 2), result.overall.confirmedRatio)
        assertEquals(50.0, requireNotNull(result.overall.confirmedRatio).percentage, 0.0)
        assertEquals(false, result.meetsOverallTarget)
    }

    @Test fun reportsUnavailableForAnEmptyRange() {
        val result = AttendanceCalculator.calculate(scope, emptyList())
        assertEquals(AttendanceCounts(), result.overall)
        assertTrue(result.bySubject.isEmpty())
        assertNull(result.overall.confirmedRatio)
        assertNull(result.meetsOverallTarget)
    }

    @Test fun reportsUnavailableForUnresolvedOnlyAndCancelledOnlyRanges() {
        val unresolved = AttendanceCalculator.calculate(scope, listOf(row(1, UNVERIFIED), row(2, null)))
        val cancelled = AttendanceCalculator.calculate(scope, listOf(row(3, CANCELLED)))
        assertEquals(AttendanceCounts(unverified = 1, unmarked = 1), unresolved.overall)
        assertEquals(AttendanceCounts(cancelled = 1), cancelled.overall)
        assertNull(unresolved.overall.confirmedRatio)
        assertNull(cancelled.overall.confirmedRatio)
        assertNull(unresolved.meetsOverallTarget)
        assertNull(cancelled.meetsOverallTarget)
    }

    @Test fun allAbsentIsAKnownZeroPercentResult() {
        val result = AttendanceCalculator.calculate(scope, listOf(row(1, ABSENT)))
        assertEquals(ConfirmedAttendanceRatio(0, 1), result.overall.confirmedRatio)
        assertEquals(false, result.meetsOverallTarget)
    }

    @Test fun exactTargetIsMetWithUnresolvedPeriodsStillVisible() {
        val result = AttendanceCalculator.calculate(scope, listOf(
            row(1, PRESENT), row(2, PRESENT), row(3, PRESENT), row(4, ABSENT), row(5, UNVERIFIED), row(6, null),
        ))
        assertEquals(ConfirmedAttendanceRatio(3, 4), result.overall.confirmedRatio)
        assertEquals(true, result.meetsOverallTarget)
        assertEquals(1, result.overall.unverified)
        assertEquals(1, result.overall.unmarked)
    }

    @Test fun displayRoundingCannotTurnABelowTargetRatioIntoAMetTarget() {
        val rows = (1L..199L).map { row(it, if (it <= 149) PRESENT else ABSENT) }
        val result = AttendanceCalculator.calculate(scope, rows)
        assertEquals(75, requireNotNull(result.overall.confirmedRatio).percentage.roundToInt())
        assertEquals(false, result.meetsOverallTarget)
    }

    @Test fun targetArithmeticWidensCountsBeforeMultiplicationAndAddition() {
        val exact = AttendanceSummary(AttendanceCounts(present = 1_500_000_000, absent = 500_000_000), emptyMap())
        val below = AttendanceSummary(AttendanceCounts(present = Int.MAX_VALUE, absent = Int.MAX_VALUE), emptyMap())
        assertEquals(true, exact.meetsOverallTarget)
        assertEquals(4_294_967_294L, below.overall.confirmedPeriods)
        assertEquals(false, below.meetsOverallTarget)
    }

    @Test fun overallRatioWeightsByPeriodsAndCountsDistinctSessionsAtTheSameTime() {
        val result = AttendanceCalculator.calculate(scope, listOf(
            row(1, PRESENT),
            row(2, PRESENT, secondSubject), row(3, PRESENT, secondSubject),
            row(4, ABSENT, secondSubject), row(5, ABSENT, secondSubject),
        ))
        assertEquals(ConfirmedAttendanceRatio(1, 1), result.bySubject[firstSubject]?.confirmedRatio)
        assertEquals(ConfirmedAttendanceRatio(2, 4), result.bySubject[secondSubject]?.confirmedRatio)
        assertEquals(ConfirmedAttendanceRatio(3, 5), result.overall.confirmedRatio)
        assertEquals(false, result.meetsOverallTarget)
    }

    @Test fun scopesBySemesterAndInclusiveLocalClassDates() {
        val result = AttendanceCalculator.calculate(scope, listOf(
            row(1, PRESENT), row(2, ABSENT).copy(date = scope.through),
            row(3, ABSENT).copy(date = scope.from.minusDays(1)),
            row(4, ABSENT).copy(date = scope.through.plusDays(1)),
            row(5, PRESENT).copy(semesterId = UUID(0, 10)),
        ))
        assertEquals(AttendanceCounts(present = 1, absent = 1), result.overall)
    }

    @Test fun usesTheSemesterZoneAndIncludesTheClassEndingExactlyAtCutoff() {
        val cutoff = scope.copy(asOf = Instant.parse("2027-01-04T04:30:00Z"))
        val result = AttendanceCalculator.calculate(cutoff, listOf(
            row(1, ABSENT).copy(endTime = LocalTime.of(9, 59)),
            row(2, PRESENT),
            row(3, PRESENT).copy(endTime = LocalTime.of(10, 1)),
            row(4, UNVERIFIED).copy(date = day.plusDays(1)),
        ))
        assertEquals(AttendanceCounts(present = 1, absent = 1), result.overall)
    }

    @Test fun usesTheLaterInstantForAnAmbiguousLocalClassEnd() {
        val overlap = LocalDate.of(2026, 11, 1)
        val cutoff = scope.copy(
            from = overlap, through = overlap, zoneId = ZoneId.of("America/New_York"),
            asOf = Instant.parse("2026-11-01T05:45:00Z"),
        )
        val classSession = row(1, PRESENT).copy(date = overlap, endTime = LocalTime.of(1, 30))
        assertEquals(0, AttendanceCalculator.calculate(cutoff, listOf(classSession)).overall.present)
        val laterCutoff = cutoff.copy(asOf = Instant.parse("2026-11-01T06:30:00Z"))
        assertEquals(1, AttendanceCalculator.calculate(laterCutoff, listOf(classSession)).overall.present)
    }

    @Test fun rejectsDuplicateSessionIdsAndInvertedRanges() {
        val saved = row(1, PRESENT)
        assertThrows(IllegalArgumentException::class.java) {
            AttendanceCalculator.calculate(scope, listOf(saved, saved.copy(status = ABSENT)))
        }
        assertThrows(IllegalArgumentException::class.java) { scope.copy(from = scope.through.plusDays(1)) }
    }

    private fun row(id: Long, status: AttendanceStatus?, subject: UUID = firstSubject) =
        SavedSessionAttendance(UUID(1, id), semester, subject, day, LocalTime.MIDNIGHT, LocalTime.of(10, 0), status)
}
