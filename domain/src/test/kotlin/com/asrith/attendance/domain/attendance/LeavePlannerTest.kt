package com.asrith.attendance.domain.attendance

import com.asrith.attendance.domain.model.*
import com.asrith.attendance.domain.repository.AttendanceForecastSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class LeavePlannerTest {
    private val today = LocalDate.of(2027, 1, 9)
    private val tomorrow = today.plusDays(1)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = today.atTime(10, 30).atZone(zone).toInstant()
    private val semester = Semester(UUID.randomUUID(), "Term", today, tomorrow.plusDays(2), tomorrow.plusDays(3), zone)
    private val subject = UUID.randomUUID()

    @Test fun wholeDayCanEndExactlyAtTargetAndRequiresCoverage() {
        val forecast = forecast(AttendanceProjection(6, 0), period(tomorrow, 9), period(tomorrow, 10))
        val safe = LeavePlanner.tomorrow(forecast, tomorrow)
        assertEquals(2, safe.eligiblePeriods)
        assertEquals(LeaveConfidence.SAFE, safe.wholeDay.confidence)
        assertEquals(AttendanceProjection(6, 2), safe.wholeDay.result?.projected)
        assertEquals(0L, safe.wholeDay.result?.conservativeAdditionalMisses)
        assertEquals(LeaveConfidence.CONDITIONAL, LeavePlanner.tomorrow(forecast, null).wholeDay.confidence)
        assertEquals(LeaveConfidence.CONDITIONAL, LeavePlanner.tomorrow(forecast, today).wholeDay.confidence)
        val uncertain = forecast.copy(unverified = 1)
        assertEquals(LeaveConfidence.CONDITIONAL, LeavePlanner.tomorrow(uncertain, tomorrow).wholeDay.confidence)
    }

    @Test fun findsSafeSubsetAndAChoiceCanBeReversedWithoutChangingConfirmedCounts() {
        val forecast = forecast(AttendanceProjection(3, 0), period(tomorrow, 9), period(tomorrow, 10))
        val options = LeavePlanner.tomorrow(forecast, tomorrow)
        assertEquals(LeaveConfidence.BELOW_TARGET, options.wholeDay.confidence)
        assertEquals(1, options.subset?.result?.missed)
        assertEquals(LeaveConfidence.SAFE, options.subset?.confidence)
        val draft = AttendanceScenario.forDate(forecast, tomorrow)
        val key = forecast.selectable.last().key
        val missed = draft.choose(key, PlannedAttendance.MISS)
        assertEquals(AttendanceProjection(4, 1), LeavePlanner.day(forecast, missed, tomorrow).result?.projected)
        assertEquals(AttendanceProjection(5, 0), LeavePlanner.day(forecast, missed.choose(key, null), tomorrow).result?.projected)
        assertEquals(AttendanceProjection(3, 0), forecast.current)
    }

    @Test fun earlyDropIsConditionalEvenWhenTheFinalProjectionRecovers() {
        val forecast = forecast(AttendanceProjection(3, 1), *(8..11).map { period(tomorrow, it) }.toTypedArray())
        val first = forecast.selectable.first()
        val draft = AttendanceScenario.forDate(forecast, tomorrow).choose(first.key, PlannedAttendance.MISS)
        val result = LeavePlanner.day(forecast, draft, tomorrow)
        assertEquals(AttendanceProjection(6, 2), result.result?.projected)
        assertEquals(first.endsAt, result.result?.selectedTimeline?.firstDropBelowTarget)
        assertEquals(LeaveConfidence.CONDITIONAL, result.confidence)
        assertEquals(1, LeavePlanner.tomorrow(forecast, tomorrow).subset?.result?.missed)
    }

    @Test fun wholeDayExcludesCancelledCompletedInProgressAndPremarkedSessions() {
        val ended = period(today, 8)
        val ongoing = period(today, 10)
        val saved = period(today, 13)
        val cancelled = period(today, 14)
        val eligible = period(today, 15)
        val forecast = forecast(AttendanceProjection(3, 0), ended, ongoing, saved, cancelled, eligible,
            records = listOf(record(saved, AttendanceStatus.ABSENT), record(cancelled, AttendanceStatus.CANCELLED)))
        val plan = AttendanceScenario.forDate(forecast, today).chooseDay(today, PlannedAttendance.MISS)
        assertEquals(setOf(eligible.id), plan.choices.keys.map { it.oneOffId }.toSet())
        val result = requireNotNull(LeavePlanner.day(forecast, plan, today).result)
        assertEquals(1, result.missed)
        assertEquals(1, result.savedAbsent)
        assertEquals(1, result.undecided)
        assertEquals(AttendanceProjection(3, 2), result.projected)
        assertEquals(1, forecast.savedUnmarked)
        assertEquals(AttendanceProjection(3, 4), result.conservative)
        assertEquals(LeaveConfidence.INSUFFICIENT_DATA, LeavePlanner.tomorrow(forecast, tomorrow).wholeDay.confidence)
        val empty = forecast.copy(current = AttendanceProjection(0, 0))
        assertEquals(LeaveConfidence.INSUFFICIENT_DATA, LeavePlanner.day(empty, plan, today).confidence)
    }

    @Test fun termOutlookKeepsSavedResultsAndDetectsReachableAndUnreachableRecovery() {
        val saved = period(tomorrow, 8)
        val periods = (9..14).map { period(tomorrow, it) }
        val forecast = forecast(AttendanceProjection(3, 2), saved, *periods.toTypedArray(),
            records = listOf(record(saved, AttendanceStatus.ABSENT))).copy(unverified = 1)
        val draft = AttendanceScenario.forDate(forecast, tomorrow).choose(forecast.selectable.last().key, PlannedAttendance.MISS)
        val outlook = LeavePlanner.semester(forecast, draft, semester.lastInstructionalDate)
        assertEquals(AttendanceProjection(9, 3), outlook.bestCase)
        assertEquals(AttendanceProjection(8, 4), outlook.plannedCase?.projected)
        assertEquals(AttendanceProjection(8, 5), outlook.plannedCase?.conservative)
        assertEquals(3L, outlook.consecutiveAttendanceNeeded)
        assertEquals(true, outlook.recoveryPossible)
        assertEquals(false, outlook.recoveryWithPlan)
        assertEquals(true, outlook.bestCase.meetsTarget)
        assertEquals(false, outlook.conservativeBestCase.meetsTarget)
        assertEquals(false, outlook.plannedCase?.projected?.meetsTarget)
    }

    @Test fun staleDraftCannotSupplyARecommendationOrASemesterPlan() {
        val forecast = forecast(AttendanceProjection(6, 0), period(tomorrow, 9))
        val plan = AttendanceScenario.forDate(forecast, tomorrow).chooseDay(tomorrow, PlannedAttendance.MISS)
        assertEquals(LeaveConfidence.SAFE, LeavePlanner.day(forecast, plan, tomorrow).confidence)
        val changed = forecast.copy(days = forecast.days.map { if (it.date == tomorrow) it.copy(scheduleRevision = 1) else it })
        assertEquals(LeaveConfidence.CONDITIONAL, LeavePlanner.day(changed, plan, tomorrow).confidence)
        assertNull(LeavePlanner.day(changed, plan, tomorrow).result)
        assertNull(LeavePlanner.semester(changed, plan, null).plannedCase)
        assertEquals(LeaveConfidence.CONDITIONAL, LeavePlanner.tomorrow(changed, today).wholeDay.confidence)
    }

    @Test fun semesterBudgetIsTheAdditionalCapacityAfterSelectedMisses() {
        val forecast = forecast(AttendanceProjection(3, 0), *(8..12).map { period(tomorrow, it) }.toTypedArray())
        val horizon = semester.lastInstructionalDate
        assertEquals(2, LeavePlanner.semester(forecast, null, horizon).additionalAbsences)
        val draft = AttendanceScenario.forDate(forecast, tomorrow).choose(forecast.selectable.last().key, PlannedAttendance.MISS)
        val reviewed = LeavePlanner.semester(forecast, draft, horizon)
        assertEquals(1, reviewed.additionalAbsences)
        assertEquals(LeaveConfidence.SAFE, reviewed.budgetConfidence)
        assertEquals(LeaveConfidence.CONDITIONAL, LeavePlanner.semester(forecast, draft, tomorrow).budgetConfidence)
    }

    @Test fun premarkedPeriodPreventsWholeDaySafetyWhileEligibleSubsetCanBeSafe() {
        val saved = period(tomorrow, 8)
        val forecast = forecast(AttendanceProjection(6, 0), saved, period(tomorrow, 9),
            records = listOf(record(saved, AttendanceStatus.PRESENT)))
        val advice = LeavePlanner.tomorrow(forecast, tomorrow)
        assertEquals(1, advice.unavailablePeriods)
        assertEquals(LeaveConfidence.CONDITIONAL, advice.wholeDay.confidence)
        assertEquals(LeaveConfidence.SAFE, advice.subset?.confidence)
        assertEquals(AttendanceProjection(7, 1), advice.subset?.result?.projected)
    }

    @Test fun savedPresenceOverlappingPlannedAttendancePreventsSafeAdvice() {
        val saved = period(tomorrow, 9)
        val simultaneous = period(tomorrow, 9)
        val forecast = forecast(AttendanceProjection(6, 0), saved, simultaneous,
            records = listOf(record(saved, AttendanceStatus.PRESENT)))
        val draft = AttendanceScenario.forDate(forecast, tomorrow)
        val advice = LeavePlanner.day(forecast, draft, tomorrow)
        assertEquals(LeaveConfidence.CONDITIONAL, advice.confidence)
        val projection = requireNotNull(advice.result)
        assertTrue(ForecastUncertainty.OVERLAPPING_ATTENDANCE in projection.uncertainty)
        assertEquals(1, projection.attending)
        assertEquals(1, projection.savedPresent)
        assertEquals(AttendanceProjection(8, 0), projection.projected)

        val alternative = draft.chooseDay(tomorrow, PlannedAttendance.MISS)
        assertEquals(LeaveConfidence.SAFE, LeavePlanner.day(forecast, alternative, tomorrow).confidence)
    }

    private fun forecast(current: AttendanceProjection, vararg periods: ClassSession, records: List<AttendanceRecord> = emptyList()) =
        AttendanceForecast.resolve(AttendanceForecastSnapshot(semester, emptyList(), emptyList(), periods.toList(), records), now)
            .copy(current = current)

    private fun period(date: LocalDate, hour: Int) = ClassSession(UUID.randomUUID(), semester.id, subject, null, date,
        LocalTime.of(hour, 0), LocalTime.of(hour + 1, 0), null)

    private fun record(session: ClassSession, status: AttendanceStatus) =
        AttendanceRecord(UUID.randomUUID(), session.id, status, VerificationMethod.MANUAL, now, now, 1, null)
}
