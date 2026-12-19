package com.asrith.attendance.domain.attendance

import com.asrith.attendance.domain.model.AttendanceRecord
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.SemesterDayOverride
import com.asrith.attendance.domain.model.SavedSessionAttendance
import com.asrith.attendance.domain.repository.AttendanceForecastSnapshot
import com.asrith.attendance.domain.scheduling.DatedSchedule
import com.asrith.attendance.domain.scheduling.SessionInterval
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** Recurring occurrences keep this key when their preview becomes a saved session. */
data class ForecastPeriodKey(val date: LocalDate, val periodId: UUID?, val oneOffId: UUID?)

data class ForecastPeriod(
    val key: ForecastPeriodKey,
    val subjectId: UUID,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val room: String?,
    val startsAt: Instant,
    val endsAt: Instant,
    val recordedStatus: AttendanceStatus?,
) {
    fun stateAt(asOf: Instant): ForecastPeriodState = when {
        endsAt <= asOf -> ForecastPeriodState.COMPLETED
        recordedStatus != null -> ForecastPeriodState.PREMARKED
        startsAt <= asOf -> ForecastPeriodState.IN_PROGRESS
        else -> ForecastPeriodState.SELECTABLE
    }

    fun canPlan(asOf: Instant) = stateAt(asOf) == ForecastPeriodState.SELECTABLE
}

enum class ForecastPeriodState { SELECTABLE, IN_PROGRESS, PREMARKED, COMPLETED }

data class InvalidForecastPeriod(
    val key: ForecastPeriodKey,
    val subjectId: UUID,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val room: String?,
)

data class ForecastDay(
    val date: LocalDate,
    val override: SemesterDayOverride?,
    val periods: List<ForecastPeriod>,
    val invalidPeriods: List<InvalidForecastPeriod> = emptyList(),
    val scheduleRevision: Long = 0,
    val cancelledCount: Int = 0,
)

data class AttendanceForecast(
    val semester: Semester,
    val asOf: Instant,
    val current: AttendanceProjection,
    val unverified: Int,
    val savedUnmarked: Int,
    val expectedPast: Int,
    val days: List<ForecastDay>,
    val invalidIntervals: List<InvalidForecastPeriod> = emptyList(),
    val firstUnresolvedDate: LocalDate? = null,
) {
    val today = asOf.atZone(semester.zoneId).toLocalDate()
    val planningStart = maxOf(today, semester.startDate)
    val unresolvedPast = unverified + savedUnmarked + expectedPast
    val remaining = days.flatMap { day -> day.periods.filter { it.stateAt(asOf) != ForecastPeriodState.COMPLETED } }
    val selectable = remaining.filter { it.canPlan(asOf) }
    val inProgress = remaining.count { it.stateAt(asOf) == ForecastPeriodState.IN_PROGRESS }
    val premarked = remaining.count { it.stateAt(asOf) == ForecastPeriodState.PREMARKED }
    val expectedFuture = remaining.count { it.startsAt > asOf }
    val actionableMisses = current.additionalMisses?.let { minOf(it, selectable.size.toLong()) }
    private val pendingPresent = remaining.count { it.recordedStatus == AttendanceStatus.PRESENT }
    private val pendingAbsent = remaining.count { it.recordedStatus == AttendanceStatus.ABSENT }
    val unresolvedPending = remaining.size - selectable.size - pendingPresent - pendingAbsent
    private val semesterBase = current.after(pendingPresent, pendingAbsent)
    val allRemainingAttended = semesterBase.after(selectable.size, 0)
    val allRemainingMissed = semesterBase.after(0, selectable.size)
    val conservativeFinalBest = allRemainingAttended.after(0, unresolvedPast + unresolvedPending)
    val maximumSemesterMisses = semesterBase.after(0, unresolvedPast + unresolvedPending).maximumMissesWithRemaining(selectable.size)
    val anyOverlappingPeriods = overlapping(remaining)

    fun through(date: LocalDate) = remaining.filter { it.key.date <= date }

    companion object {
        fun resolve(snapshot: AttendanceForecastSnapshot, asOf: Instant): AttendanceForecast {
            val semester = snapshot.semester
            val today = asOf.atZone(semester.zoneId).toLocalDate()
            val current = snapshot.attendance.associateBy { it.sessionId }
            val counts = AttendanceCalculator.calculate(
                AttendanceSummaryScope(semester.id, semester.zoneId, semester.startDate, semester.lastInstructionalDate, asOf),
                snapshot.savedAttendance(current),
            ).overall
            val savedByDay = snapshot.sessions.groupBy { it.date }
            val overrides = snapshot.overrides.associateBy { it.date }
            var expectedPast = 0
            var firstUnresolvedDate: LocalDate? = null
            val invalidIntervals = mutableListOf<InvalidForecastPeriod>()
            val days = buildList {
                var date = semester.startDate
                while (date <= semester.lastInstructionalDate) {
                    val saved = savedByDay[date].orEmpty()
                    val override = overrides[date]
                    val resolved = DatedSchedule.resolve(semester, date, override, snapshot.plans, saved, saved.mapNotNull { current[it.id] })
                    val invalidToday = mutableListOf<InvalidForecastPeriod>()
                    val periods = resolved.filter { it.attendance?.status != AttendanceStatus.CANCELLED }.mapNotNull { row ->
                        val session = row.session
                        val key = ForecastPeriodKey(date, session.periodId, session.id.takeIf { session.periodId == null })
                        val interval = SessionInterval.resolve(date, session.startTime, session.endTime, semester.zoneId)
                        if (interval == null) {
                            invalidToday.add(InvalidForecastPeriod(key, session.subjectId, session.startTime, session.endTime, session.roomNumber))
                            return@mapNotNull null
                        }
                        if (interval.end <= asOf) {
                            if (!row.persisted) expectedPast++
                            if (firstUnresolvedDate == null &&
                                (row.attendance == null || row.attendance?.status == AttendanceStatus.UNVERIFIED)
                            ) firstUnresolvedDate = date
                        }
                        ForecastPeriod(
                            key, session.subjectId, session.startTime, session.endTime, session.roomNumber,
                            interval.start, interval.end, row.attendance?.status,
                        )
                    }
                    invalidIntervals.addAll(invalidToday)
                    if (date >= today) add(ForecastDay(date, override, periods, invalidToday, snapshot.scheduleRevisions[date] ?: 0,
                        resolved.count { it.attendance?.status == AttendanceStatus.CANCELLED }))
                    if (date == semester.lastInstructionalDate) break
                    date = date.plusDays(1)
                }
            }
            return AttendanceForecast(semester, asOf, AttendanceProjection(counts.present.toLong(), counts.absent.toLong()),
                counts.unverified, counts.unmarked, expectedPast, days, invalidIntervals, firstUnresolvedDate)
        }
    }
}

internal fun AttendanceForecastSnapshot.savedAttendance(
    current: Map<UUID, AttendanceRecord> = attendance.associateBy { it.sessionId },
) = sessions.map {
    SavedSessionAttendance(it.id, it.semesterId, it.subjectId, it.date, it.startTime, it.endTime, current[it.id]?.status)
}

enum class PlannedAttendance { ATTEND, MISS }

data class ScenarioPeriod(val period: ForecastPeriod, val selectable: Boolean)

data class AttendanceScenario(
    val through: LocalDate,
    val reviewed: Map<ForecastPeriodKey, ScenarioPeriod>,
    val choices: Map<ForecastPeriodKey, PlannedAttendance> = emptyMap(),
    val scheduleRevisions: Map<LocalDate, Long> = emptyMap(),
    private val wholeSemester: Boolean = false,
) {
    init {
        require(choices.keys.all { reviewed[it]?.selectable == true })
    }

    fun choose(key: ForecastPeriodKey, decision: PlannedAttendance?): AttendanceScenario =
        copy(choices = if (decision == null) choices - key else choices + (key to decision))

    fun chooseDay(date: LocalDate, decision: PlannedAttendance): AttendanceScenario =
        copy(choices = choices + reviewed.filter { (key, period) -> key.date == date && period.selectable }
            .mapValues { decision })

    fun attendUnassignedOn(date: LocalDate) = copy(choices = choices + reviewed
        .filter { (key, period) -> key.date == date && period.selectable && key !in choices }
        .mapValues { PlannedAttendance.ATTEND })

    fun moveThrough(forecast: AttendanceForecast, date: LocalDate): AttendanceScenario {
        require(!isStale(forecast))
        return forDate(forecast, date).copy(choices = choices.filterKeys { it.date <= date })
    }

    fun isStale(forecast: AttendanceForecast) =
        through != currentHorizon(forecast) || reviewed != describe(forecast, through) ||
        scheduleRevisions.filterKeys { it >= forecast.planningStart } != revisionsThrough(forecast, through)

    private fun currentHorizon(forecast: AttendanceForecast): LocalDate {
        val last = forecast.semester.lastInstructionalDate
        return if (wholeSemester) last else minOf(through, last)
    }

    /** Match the occurrence and schedule details. A replacement or changed time needs a new choice. */
    fun rebase(forecast: AttendanceForecast): AttendanceScenario {
        val horizon = currentHorizon(forecast)
        val updated = describe(forecast, horizon)
        return forDate(forecast, horizon).copy(choices = choices.filterKeys { key ->
            updated[key]?.selectable == true && updated[key] == reviewed[key]
        })
    }

    fun evaluate(forecast: AttendanceForecast, confirmedThrough: LocalDate?): ScenarioResult? {
        if (isStale(forecast)) return null
        val periods = reviewed.values.map(ScenarioPeriod::period)
        val attending = periods.filter { choices[it.key] == PlannedAttendance.ATTEND }
        val missed = periods.count { choices[it.key] == PlannedAttendance.MISS }
        fun ForecastPeriod.outcome(): PlannedAttendance? = when (recordedStatus) {
            AttendanceStatus.PRESENT -> PlannedAttendance.ATTEND
            AttendanceStatus.ABSENT -> PlannedAttendance.MISS
            else -> choices[key]
        }
        val undecided = periods.count { it.outcome() == null }
        val savedPresent = periods.count { it.recordedStatus == AttendanceStatus.PRESENT }
        val savedAbsent = periods.count { it.recordedStatus == AttendanceStatus.ABSENT }
        val remainingAfter = forecast.remaining.count { it.key.date > through && it.canPlan(forecast.asOf) }
        val covered = confirmedThrough != null && through <= confirmedThrough
        val hasOverlap = overlapping(periods.filter { it.outcome() == PlannedAttendance.ATTEND })
        var selected = TimelineProjection(forecast.current, forecast.current.meetsTarget == false)
        val conservativeBase = forecast.current.after(0, forecast.unresolvedPast)
        var conservative = TimelineProjection(conservativeBase, conservativeBase.meetsTarget == false)
        for ((end, group) in periods.groupBy { it.endsAt }.toSortedMap()) {
            val attended = group.count { it.outcome() == PlannedAttendance.ATTEND }
            selected = selected.advance(end, attended, group.count { it.outcome() == PlannedAttendance.MISS })
            conservative = conservative.advance(end, attended, group.size - attended)
        }
        val uncertainty = buildSet {
            if (forecast.current.meetsTarget == null) add(ForecastUncertainty.NO_CONFIRMED_ATTENDANCE)
            if (!covered) add(ForecastUncertainty.UNCOVERED_SCHEDULE)
            if (forecast.unresolvedPast > 0) add(ForecastUncertainty.UNRESOLVED_PAST)
            if (undecided > 0) add(ForecastUncertainty.UNASSIGNED_PERIODS)
            if (hasOverlap) add(ForecastUncertainty.OVERLAPPING_ATTENDANCE)
            if (forecast.invalidIntervals.any { it.key.date <= through }) add(ForecastUncertainty.INVALID_INTERVALS)
        }
        val recommendation = when {
            uncertainty.isNotEmpty() -> ScenarioRecommendation.CONDITIONAL
            selected.totals.meetsTarget == false -> ScenarioRecommendation.BELOW_TARGET
            selected.firstDropBelowTarget != null || conservative.firstDropBelowTarget != null -> ScenarioRecommendation.INTERIM_DROP
            forecast.current.meetsTarget == false -> ScenarioRecommendation.REACHES_TARGET
            else -> ScenarioRecommendation.MAINTAINS_TARGET
        }
        return ScenarioResult(selected, conservative, attending.size, missed, undecided, savedPresent, savedAbsent,
            conservative.totals.additionalMisses?.let { minOf(it, remainingAfter.toLong()) }, uncertainty, recommendation)
    }

    companion object {
        fun forDate(forecast: AttendanceForecast, through: LocalDate) = AttendanceScenario(
            through, describe(forecast, through), scheduleRevisions = revisionsThrough(forecast, through),
            wholeSemester = through == forecast.semester.lastInstructionalDate,
        )

        private fun revisionsThrough(forecast: AttendanceForecast, through: LocalDate) =
            forecast.days.takeWhile { it.date <= through }.associate { it.date to it.scheduleRevision }

        private fun describe(forecast: AttendanceForecast, through: LocalDate) = forecast.through(through)
            .associate { it.key to ScenarioPeriod(it, it.canPlan(forecast.asOf)) }
    }
}

data class TimelineProjection(
    val totals: AttendanceProjection,
    val baselineBelowTarget: Boolean,
    val crossings: List<TargetCrossing> = emptyList(),
) {
    val firstDropBelowTarget get() = crossings.firstOrNull { !it.meetsTarget }?.at

    internal fun advance(end: Instant, attended: Int, missed: Int): TimelineProjection {
        val next = totals.after(attended, missed)
        val before = totals.meetsTarget
        val after = next.meetsTarget
        val updated = if (before != null && after != null && before != after) crossings + TargetCrossing(end, after) else crossings
        return copy(totals = next, crossings = updated)
    }
}

data class TargetCrossing(val at: Instant, val meetsTarget: Boolean)

data class ScenarioResult(
    val selectedTimeline: TimelineProjection,
    val conservativeTimeline: TimelineProjection,
    val attending: Int,
    val missed: Int,
    val undecided: Int,
    val savedPresent: Int,
    val savedAbsent: Int,
    val conservativeAdditionalMisses: Long?,
    val uncertainty: Set<ForecastUncertainty>,
    val recommendation: ScenarioRecommendation,
) {
    val projected get() = selectedTimeline.totals
    val conservative get() = conservativeTimeline.totals
}

enum class ForecastUncertainty {
    NO_CONFIRMED_ATTENDANCE, UNCOVERED_SCHEDULE, UNRESOLVED_PAST, UNASSIGNED_PERIODS, OVERLAPPING_ATTENDANCE, INVALID_INTERVALS,
}

enum class ScenarioRecommendation {
    CONDITIONAL, BELOW_TARGET, INTERIM_DROP, REACHES_TARGET, MAINTAINS_TARGET,
}

private fun overlapping(periods: List<ForecastPeriod>): Boolean {
    var latestEnd = Instant.MIN
    for (period in periods.sortedBy { it.startsAt }) {
        if (period.startsAt < latestEnd) return true
        latestEnd = maxOf(latestEnd, period.endsAt)
    }
    return false
}
