package com.asrith.attendance.domain.attendance

import com.asrith.attendance.domain.model.*
import com.asrith.attendance.domain.repository.AttendanceForecastSnapshot
import com.asrith.attendance.domain.scheduling.PeriodPlan
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class AttendanceForecastTest {
    private val monday = LocalDate.of(2027, 1, 4)
    private val tuesday = monday.plusDays(1)
    private val wednesday = monday.plusDays(2)
    private val saturday = monday.plusDays(5)
    private val zone = ZoneId.of("Asia/Kolkata")
    private val semester = Semester(UUID.randomUUID(), "Term", monday, monday.plusDays(14), monday.plusDays(20), zone)
    private val subject = UUID.randomUUID()
    private val now = tuesday.atTime(10, 30).atZone(zone).toInstant()

    @Test fun separatesConfirmedAndThreeKindsOfUnresolvedPastFromFutureAndPendingPeriods() {
        val pastPreview = plan(DayOfWeek.MONDAY, 9)
        val ended = listOf(oneOff(monday, 11), oneOff(monday, 12), oneOff(monday, 13), oneOff(monday, 14))
        val futureMarked = oneOff(tuesday, 13)
        val ongoing = oneOff(tuesday, 10)
        val snapshot = data(listOf(pastPreview, plan(DayOfWeek.WEDNESDAY, 9)), ended + futureMarked + ongoing,
            listOf(record(ended[0], AttendanceStatus.PRESENT), record(ended[1], AttendanceStatus.ABSENT),
                record(ended[2], AttendanceStatus.UNVERIFIED), record(futureMarked, AttendanceStatus.PRESENT)))
        val forecast = AttendanceForecast.resolve(snapshot, now)
        assertEquals(AttendanceProjection(1, 1), forecast.current)
        assertEquals(1, forecast.unverified)
        assertEquals(1, forecast.savedUnmarked)
        assertEquals(1, forecast.expectedPast)
        assertEquals(3, forecast.unresolvedPast)
        assertEquals(monday, forecast.firstUnresolvedDate)
        val futureOnly = data(emptyList(), listOf(ongoing, futureMarked))
        assertNull(AttendanceForecast.resolve(futureOnly, now).firstUnresolvedDate)
        assertEquals(6, forecast.remaining.size) // Two pending today, two Wednesdays and two Mondays.
        assertEquals(4, forecast.remaining.count { it.canPlan(now) })
        assertEquals(AttendanceProjection(6, 5), forecast.conservativeFinalBest)
    }

    @Test fun usesRevisionsHolidaysExamsSpecialWorkingDaysAndReplacementSnapshots() {
        val regular = plan(DayOfWeek.MONDAY, 9)
        val newRevision = regular.revisions.single().copy(effectiveFrom = monday.plusWeeks(1),
            startTime = LocalTime.of(12, 0), endTime = LocalTime.of(13, 0))
        val revised = regular.copy(revisions = listOf(regular.revisions.single().copy(effectiveUntilExclusive = newRevision.effectiveFrom), newRevision))
        val old = oneOff(saturday, 9).copy(periodId = regular.period.id)
        val replacement = oneOff(saturday, 14)
        val examOneOff = oneOff(tuesday, 15)
        val forecast = AttendanceForecast.resolve(data(listOf(revised, plan(DayOfWeek.TUESDAY, 10), plan(DayOfWeek.WEDNESDAY, 10)),
            listOf(old, replacement, examOneOff), listOf(record(old, AttendanceStatus.CANCELLED)),
            listOf(SemesterDayOverride(semester.id, saturday, SemesterDayKind.SPECIAL_WORKING, DayOfWeek.MONDAY, null),
                SemesterDayOverride(semester.id, wednesday, SemesterDayKind.HOLIDAY, null, null),
                SemesterDayOverride(semester.id, tuesday, SemesterDayKind.EXAM, null, null))), now)
        assertEquals(listOf(examOneOff.id), forecast.days.single { it.date == tuesday }.periods.map { it.key.oneOffId })
        assertTrue(forecast.days.single { it.date == wednesday }.periods.isEmpty())
        assertEquals(listOf(replacement.id), forecast.days.single { it.date == saturday }.periods.map { it.key.oneOffId })
        assertEquals(LocalTime.of(12, 0), forecast.days.single { it.date == monday.plusWeeks(1) }.periods.single().startTime)
        assertEquals(semester.lastInstructionalDate, forecast.days.last().date)
    }

    @Test fun coverageKeepsOnlyUnchangedDatesAndUsesTheCurrentScheduleAfterMidnight() {
        val recurring = plan(DayOfWeek.WEDNESDAY, 9)
        val snapshot = data(listOf(recurring))
        val forecast = AttendanceForecast.resolve(snapshot, now)
        val reviewed = TimetableCoverage.confirm(forecast, saturday)
        assertNull(TimetableCoverage().confirmedThrough(forecast))
        assertEquals(saturday, reviewed.confirmedThrough(forecast))
        val saved = oneOff(wednesday, 9).copy(periodId = recurring.period.id)
        val materialized = AttendanceForecast.resolve(snapshot.copy(sessions = listOf(saved)), now)
        assertEquals(reviewed, reviewed.reconcile(materialized))
        val cancelled = AttendanceForecast.resolve(snapshot.copy(sessions = listOf(saved),
            attendance = listOf(record(saved, AttendanceStatus.CANCELLED))), now)
        val updated = reviewed.reconcile(cancelled)
        assertEquals(wednesday, updated.invalidatedOn)
        assertEquals(tuesday, updated.confirmedThrough(cancelled))
        assertTrue(saturday in updated.reviewedDays)
        assertEquals(tuesday, updated.confirmedThrough(forecast)) // A reverted cancellation needs fresh review.
        val later = AttendanceForecast.resolve(snapshot, wednesday.plusDays(1).atStartOfDay(zone).toInstant())
        assertEquals(saturday, updated.confirmedThrough(later))
    }

    @Test fun mixedScenariosDistinguishProjectionsFromStressAndDetectAnInterimDrop() {
        val missed = oneOff(wednesday, 8)
        val attended = oneOff(wednesday, 9)
        val next = oneOff(wednesday, 10)
        val last = oneOff(wednesday, 11)
        val forecast = AttendanceForecast.resolve(data(emptyList(), listOf(missed, attended, next, last)), now).copy(
            current = AttendanceProjection(3, 1),
        )
        val choices = AttendanceScenario.forDate(forecast, wednesday).chooseDay(wednesday, PlannedAttendance.ATTEND)
            .choose(forecast.remaining.first().key, PlannedAttendance.MISS)
        val result = requireNotNull(choices.evaluate(forecast, wednesday))
        assertEquals(AttendanceProjection(6, 2), result.projected)
        assertTrue(requireNotNull(result.conservative.meetsTarget))
        assertEquals(forecast.remaining.first().endsAt, result.selectedTimeline.firstDropBelowTarget)
        assertEquals(ScenarioRecommendation.INTERIM_DROP, result.recommendation)
        val uncertain = forecast.copy(unverified = 1, savedUnmarked = 1)
        val unassigned = choices.choose(forecast.remaining[1].key, null)
        val stress = requireNotNull(unassigned.evaluate(uncertain, null))
        assertEquals(AttendanceProjection(5, 2), stress.projected)
        assertEquals(AttendanceProjection(5, 5), stress.conservative)
        assertEquals(1, stress.undecided)
        assertTrue(ForecastUncertainty.UNCOVERED_SCHEDULE in stress.uncertainty)
        assertEquals(ScenarioRecommendation.CONDITIONAL, stress.recommendation)
        assertTrue(ForecastUncertainty.UNRESOLVED_PAST in stress.uncertainty)
    }

    @Test fun selectedDropRemainsVisibleWhenConservativeBaselineStartsBelowTarget() {
        val snapshot = data(emptyList(), (8..14).map { oneOff(wednesday, it) })
        val forecast = AttendanceForecast.resolve(snapshot, now).copy(current = AttendanceProjection(3, 1), unverified = 1)
        val first = forecast.remaining.first()
        val plan = AttendanceScenario.forDate(forecast, wednesday).chooseDay(wednesday, PlannedAttendance.ATTEND)
            .choose(first.key, PlannedAttendance.MISS)
        val result = requireNotNull(plan.evaluate(forecast, wednesday))
        assertEquals(AttendanceProjection(3, 2), forecast.current.after(0, 1))
        assertEquals(AttendanceProjection(9, 2), result.projected)
        assertEquals(AttendanceProjection(9, 3), result.conservative)
        assertEquals(first.endsAt, result.selectedTimeline.firstDropBelowTarget)
        assertTrue(result.conservativeTimeline.baselineBelowTarget)
        assertNull(result.conservativeTimeline.firstDropBelowTarget)
    }

    @Test fun unfinishedSavedAbsenceCannotBeSelectedOrReversedBySemesterProjection() {
        val present = (8..10).map { oneOff(monday, it) }
        val absent = oneOff(monday, 11)
        val premarked = oneOff(tuesday, 13)
        val snapshot = data(emptyList(), present + absent + premarked,
            present.map { record(it, AttendanceStatus.PRESENT) } +
                listOf(record(absent, AttendanceStatus.ABSENT), record(premarked, AttendanceStatus.ABSENT)))
        val forecast = AttendanceForecast.resolve(snapshot, now)
        assertEquals(AttendanceProjection(3, 1), forecast.current)
        assertFalse(forecast.remaining.single().canPlan(now))
        assertEquals(AttendanceProjection(3, 2), forecast.allRemainingAttended)
        assertEquals(AttendanceProjection(3, 2), forecast.allRemainingMissed)
        assertNull(forecast.maximumSemesterMisses)
        val end = forecast.remaining.single().endsAt
        val completed = AttendanceForecast.resolve(snapshot, end)
        assertEquals(AttendanceProjection(3, 2), completed.current)
        assertTrue(completed.remaining.isEmpty())
    }

    @Test fun conservativeTimelineCanDropWhileSelectedTimelineStaysOnTarget() {
        val snapshot = data(emptyList(), (8..11).map { oneOff(wednesday, it) })
        val forecast = AttendanceForecast.resolve(snapshot, now).copy(current = AttendanceProjection(3, 1))
        val first = forecast.remaining.first()
        val plan = AttendanceScenario.forDate(forecast, wednesday).chooseDay(wednesday, PlannedAttendance.ATTEND)
            .choose(first.key, null)
        val result = requireNotNull(plan.evaluate(forecast, wednesday))
        assertNull(result.selectedTimeline.firstDropBelowTarget)
        assertEquals(first.endsAt, result.conservativeTimeline.firstDropBelowTarget)
        assertEquals(listOf(false, true), result.conservativeTimeline.crossings.map(TargetCrossing::meetsTarget))
        assertEquals(AttendanceProjection(6, 2), result.conservative)
    }

    @Test fun aReplacedOrStartedOccurrenceInvalidatesTheScenarioWithoutMovingItsChoice() {
        val original = oneOff(wednesday, 9)
        val other = oneOff(wednesday, 10)
        val snapshot = data(emptyList(), listOf(original, other))
        val before = AttendanceForecast.resolve(snapshot, now)
        val plan = AttendanceScenario.forDate(before, wednesday).chooseDay(wednesday, PlannedAttendance.MISS)
        val replacement = oneOff(wednesday, 9)
        val updated = AttendanceForecast.resolve(snapshot.copy(sessions = listOf(original, replacement, other),
            attendance = listOf(record(original, AttendanceStatus.CANCELLED))), now)
        assertTrue(plan.isStale(updated))
        assertNull(plan.evaluate(updated, wednesday))
        val reviewed = plan.rebase(updated)
        assertEquals(setOf(other.id), reviewed.choices.keys.map { it.oneOffId }.toSet())
        val start = wednesday.atTime(10, 0).atZone(zone).toInstant()
        val started = AttendanceForecast.resolve(snapshot, start)
        assertTrue(plan.isStale(started))
        assertTrue(plan.rebase(started).choices.isEmpty())
    }

    @Test fun overlappingAttendanceIsFlaggedAndMissingACancelledClassNeverCostsCapacity() {
        val cases = listOf(oneOff(wednesday, 9), oneOff(wednesday, 9))
        val snapshot = data(emptyList(), cases)
        val forecast = AttendanceForecast.resolve(snapshot, now)
        val plan = AttendanceScenario.forDate(forecast, wednesday).chooseDay(wednesday, PlannedAttendance.ATTEND)
        assertTrue(ForecastUncertainty.OVERLAPPING_ATTENDANCE in requireNotNull(plan.evaluate(forecast, null)).uncertainty)
        val cancelled = AttendanceForecast.resolve(snapshot.copy(attendance = listOf(record(cases[0], AttendanceStatus.CANCELLED))), now)
        assertEquals(1, cancelled.remaining.size)
        assertFalse(cancelled.anyOverlappingPeriods)
        assertEquals(AttendanceProjection(0, 1), cancelled.allRemainingMissed)
    }

    @Test fun extensionRequiresReviewAndAddsNewClassesToASemesterPlan() {
        val original = oneOff(wednesday, 9)
        val snapshot = data(emptyList(), listOf(original))
        val before = AttendanceForecast.resolve(snapshot, now)
        val full = AttendanceScenario.forDate(before, semester.lastInstructionalDate)
            .chooseDay(wednesday, PlannedAttendance.MISS)
        val next = semester.lastInstructionalDate.plusDays(1)
        val added = oneOff(next, 10)
        val extended = AttendanceForecast.resolve(snapshot.copy(
            semester = semester.copy(lastInstructionalDate = next),
            sessions = listOf(original, added),
        ), now)

        assertTrue(full.isStale(extended))
        assertNull(full.evaluate(extended, next))
        val reviewed = full.rebase(extended)
        assertEquals(next, reviewed.through)
        assertEquals(full.choices, reviewed.choices)
        val modified = reviewed.choose(extended.selectable.last().key, PlannedAttendance.ATTEND)
        assertEquals(AttendanceProjection(1, 1), modified.evaluate(extended, next)?.projected)
        assertFalse(AttendanceScenario.forDate(before, wednesday).isStale(extended))
    }

    @Test fun shorteningSemesterDropsRemovedDatesAndTheirChoicesOnReview() {
        val later = oneOff(saturday, 9)
        val before = AttendanceForecast.resolve(data(emptyList(), listOf(later)), now)
        val draft = AttendanceScenario.forDate(before, semester.lastInstructionalDate)
            .chooseDay(saturday, PlannedAttendance.MISS)
        val shortened = AttendanceForecast.resolve(data(emptyList()).copy(
            semester = semester.copy(lastInstructionalDate = wednesday),
        ), now)
        assertTrue(draft.isStale(shortened))
        val reviewed = draft.rebase(shortened)
        assertEquals(wednesday, reviewed.through)
        assertTrue(reviewed.choices.isEmpty())
        assertFalse(reviewed.isStale(shortened))
    }

    private fun data(plans: List<PeriodPlan>, saved: List<ClassSession> = emptyList(), results: List<AttendanceRecord> = emptyList(),
                     overrides: List<SemesterDayOverride> = emptyList()) =
        AttendanceForecastSnapshot(semester, plans, overrides, saved, results)

    private fun plan(day: DayOfWeek, hour: Int): PeriodPlan {
        val period = TimetablePeriod(UUID.randomUUID(), semester.id, subject)
        return PeriodPlan(period, listOf(TimetablePeriodRevision(period.id, monday, semester.lastInstructionalDate.plusDays(1),
            day, LocalTime.of(hour, 0), LocalTime.of(hour + 1, 0), null)))
    }

    private fun oneOff(date: LocalDate, hour: Int) = ClassSession(UUID.randomUUID(), semester.id, subject, null, date,
        LocalTime.of(hour, 0), LocalTime.of(hour + 1, 0), null)

    private fun record(session: ClassSession, status: AttendanceStatus) =
        AttendanceRecord(UUID.randomUUID(), session.id, status, VerificationMethod.MANUAL, Instant.EPOCH, Instant.EPOCH, 1, null)
}
