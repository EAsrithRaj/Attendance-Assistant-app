package com.asrith.attendance.domain.attendance

import java.time.LocalDate

enum class LeaveConfidence { SAFE, CONDITIONAL, BELOW_TARGET, INSUFFICIENT_DATA }

data class LeaveRecommendation(
    val confidence: LeaveConfidence,
    val result: ScenarioResult?,
    val hypotheticalAbsences: List<ForecastPeriod> = emptyList(),
)

data class TomorrowLeave(
    val date: LocalDate,
    val eligiblePeriods: Int,
    val unavailablePeriods: Int,
    val wholeDay: LeaveRecommendation,
    val subset: LeaveRecommendation?,
)

data class SemesterLeaveOutlook(
    val bestCase: AttendanceProjection,
    val conservativeBestCase: AttendanceProjection,
    val plannedCase: ScenarioResult?,
    val plannedConfidence: LeaveConfidence,
    val additionalAbsences: Int?,
    val budgetConfidence: LeaveConfidence,
    val consecutiveAttendanceNeeded: Long?,
    val recoveryPossible: Boolean?,
    val recoveryWithPlan: Boolean?,
    val coverageComplete: Boolean,
)

/** Composes the Phase 7A scenario evaluator. Unselected eligible periods are assumed attended. */
object LeavePlanner {
    fun tomorrow(forecast: AttendanceForecast, confirmedThrough: LocalDate?): TomorrowLeave {
        val date = forecast.today.plusDays(1)
        val eligible = forecast.selectable.filter { it.key.date == date }
        val scheduledDay = forecast.days.firstOrNull { it.date == date }
        val unavailable = scheduledDay?.let { it.periods.size - eligible.size + it.invalidPeriods.size } ?: 0
        if (eligible.isEmpty()) {
            return TomorrowLeave(date, 0, unavailable, LeaveRecommendation(LeaveConfidence.INSUFFICIENT_DATA, null), null)
        }
        val base = AttendanceScenario.forDate(forecast, date)
        val availablePlan = day(forecast, base.chooseDay(date, PlannedAttendance.MISS), confirmedThrough)
        val wholeDay = if (unavailable > 0 && availablePlan.confidence == LeaveConfidence.SAFE) {
            availablePlan.copy(confidence = LeaveConfidence.CONDITIONAL)
        } else availablePlan
        val subsetLimit = if (unavailable == 0) eligible.size - 1 else eligible.size
        val subset = maximumAbsences(forecast, base, eligible, confirmedThrough, subsetLimit)
            ?.takeIf { it.hypotheticalAbsences.isNotEmpty() }
        return TomorrowLeave(date, eligible.size, unavailable, wholeDay, subset)
    }

    fun day(forecast: AttendanceForecast, draft: AttendanceScenario, confirmedThrough: LocalDate?): LeaveRecommendation {
        val result = draft.assumeAttendance().evaluate(forecast, confirmedThrough)
            ?: return LeaveRecommendation(LeaveConfidence.CONDITIONAL, null)
        val absences = draft.reviewed.values.map(ScenarioPeriod::period).filter { draft.choices[it.key] == PlannedAttendance.MISS }
        return LeaveRecommendation(result.confidence(), result, absences)
    }

    fun semester(forecast: AttendanceForecast, draft: AttendanceScenario?, confirmedThrough: LocalDate?): SemesterLeaveOutlook {
        val last = forecast.semester.lastInstructionalDate
        val bestDraft = AttendanceScenario.forDate(forecast, last)
        val best = requireNotNull(day(forecast, bestDraft, confirmedThrough).result)
        val plannedDraft = when {
            draft == null -> bestDraft
            draft.isStale(forecast) -> null
            else -> draft.moveThrough(forecast, last)
        }
        val planned = plannedDraft?.let { day(forecast, it, confirmedThrough) }
        val capacity = plannedDraft?.let { plan ->
            val candidates = forecast.selectable.filter { it.key !in plan.choices }
            maximumAbsences(forecast, plan, candidates, confirmedThrough, candidates.size)
        }
        val needed = forecast.current.attendToRecover
        return SemesterLeaveOutlook(
            best.projected, best.conservative, planned?.result, planned?.confidence ?: LeaveConfidence.CONDITIONAL,
            when {
                needed == null || plannedDraft == null -> null
                else -> capacity?.hypotheticalAbsences?.size?.minus(plannedDraft.choices.values.count { it == PlannedAttendance.MISS }) ?: 0
            },
            capacity?.confidence ?: planned?.confidence ?: LeaveConfidence.CONDITIONAL,
            needed,
            needed?.let { it == 0L || best.selectedTimeline.reachesTarget() },
            needed?.let { planned?.result?.selectedTimeline?.let { timeline -> it == 0L || timeline.reachesTarget() } },
            confirmedThrough != null && confirmedThrough >= last,
        )
    }

    /**
     * For a fixed number of misses, placing them latest leaves at least as much attendance
     * margin at every earlier cutoff as any other placement. Find the largest feasible count.
     * The candidate still goes through the normal coverage and uncertainty checks.
     */
    private fun maximumAbsences(
        forecast: AttendanceForecast,
        draft: AttendanceScenario,
        candidates: List<ForecastPeriod>,
        confirmedThrough: LocalDate?,
        limit: Int,
    ): LeaveRecommendation? {
        val latest = candidates.sortedByDescending { it.endsAt }
        fun evaluate(count: Int): LeaveRecommendation {
            val extra = latest.take(count).associate { it.key to PlannedAttendance.MISS }
            return day(forecast, draft.copy(choices = draft.choices + extra), confirmedThrough)
        }
        fun LeaveRecommendation.staysAtTarget(): Boolean {
            val timeline = result?.conservativeTimeline ?: return false
            return forecast.current.meetsTarget == true && !timeline.baselineBelowTarget &&
                timeline.firstDropBelowTarget == null && timeline.totals.meetsTarget == true
        }
        var best = evaluate(0)
        if (!best.staysAtTarget()) return null
        var lower = 1
        var upper = limit
        while (lower <= upper) {
            val count = lower + (upper - lower) / 2
            val candidate = evaluate(count)
            if (candidate.staysAtTarget()) {
                best = candidate
                lower = count + 1
            } else {
                upper = count - 1
            }
        }
        return best
    }
}

private fun AttendanceScenario.assumeAttendance(): AttendanceScenario =
    copy(choices = reviewed.filterValues { it.selectable }.mapValues { PlannedAttendance.ATTEND } + choices)

private fun ScenarioResult.confidence(): LeaveConfidence = when {
    projected.conducted == 0L || ForecastUncertainty.NO_CONFIRMED_ATTENDANCE in uncertainty -> LeaveConfidence.INSUFFICIENT_DATA
    projected.meetsTarget == false -> LeaveConfidence.BELOW_TARGET
    recommendation == ScenarioRecommendation.MAINTAINS_TARGET && conservative.meetsTarget == true -> LeaveConfidence.SAFE
    else -> LeaveConfidence.CONDITIONAL
}

private fun TimelineProjection.reachesTarget() = totals.meetsTarget == true || crossings.any { it.meetsTarget }
