package com.asrith.attendance.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.asrith.attendance.data.repository.ForecastState
import com.asrith.attendance.domain.attendance.AttendanceForecast
import com.asrith.attendance.domain.attendance.ForecastUncertainty
import com.asrith.attendance.domain.attendance.LeaveConfidence
import com.asrith.attendance.domain.attendance.LeavePlanner
import com.asrith.attendance.domain.attendance.ScenarioResult
import java.time.format.DateTimeFormatter

@Composable
internal fun TomorrowLeavePreview(state: ForecastState) {
    val forecast = state.forecast
    val tomorrow = remember(forecast, state.confirmedThrough) { LeavePlanner.tomorrow(forecast, state.confirmedThrough) }
    Text("Tomorrow’s recommendation", style = MaterialTheme.typography.titleMedium)
    Text(tomorrow.date.dayLabel(), style = MaterialTheme.typography.bodySmall)
    val wholeDay = tomorrow.wholeDay
    val result = wholeDay.result
    if (result == null) {
        LeaveConfidenceLabel(wholeDay.confidence)
        Text(if (tomorrow.unavailablePeriods > 0) "Tomorrow’s periods are already marked or need review."
            else "No selectable periods are known for tomorrow.")
        return
    }
    LeaveConfidenceLabel(wholeDay.confidence)
    Text(if (tomorrow.unavailablePeriods > 0) {
        "Whole-day leave cannot be assessed. ${tomorrow.unavailablePeriods} scheduled periods are unavailable to plan."
    } else when (wholeDay.confidence) {
        LeaveConfidence.SAFE -> "You can miss all ${tomorrow.eligiblePeriods} selectable periods and stay at or above 75%."
        LeaveConfidence.BELOW_TARGET -> "Missing all ${tomorrow.eligiblePeriods} selectable periods ends below 75%."
        LeaveConfidence.CONDITIONAL -> "Missing the whole day depends on the assumptions below."
        LeaveConfidence.INSUFFICIENT_DATA -> "Confirmed attendance is needed to assess missing the whole day."
    })
    Text("Assumes you attend any earlier selectable periods and keep saved results.")
    ProjectionLine(if (tomorrow.unavailablePeriods > 0) "Projected after missing the selectable periods"
        else "Projected after missing tomorrow", result.projected)
    if (result.conservative != result.projected) ProjectionLine("Conservative projection", result.conservative)
    result.conservativeAdditionalMisses?.let { Text("Calculated absence budget after tomorrow · $it") }
    LeaveAssumptionNotes(forecast, result)
    val subset = tomorrow.subset
    if (subset != null) {
        val slots = subset.hypotheticalAbsences.sortedBy { it.startsAt }.joinToString(", ") { "${it.startTime}–${it.endTime}" }
        Text(if (subset.confidence == LeaveConfidence.SAFE) "Safe subset · $slots" else "Conditional subset · $slots")
        subset.result?.let { ProjectionLine("Projected after missing this subset", it.projected) }
    } else if (wholeDay.confidence == LeaveConfidence.INSUFFICIENT_DATA) {
        Text("Confirmed attendance is needed to assess a subset.")
    } else if (tomorrow.eligiblePeriods > 1 || tomorrow.unavailablePeriods > 0) {
        Text("No smaller set of absences keeps the conservative projection at 75% throughout.")
    } else {
        Text("There is only one selectable period tomorrow.")
    }
}

@Composable
internal fun LeaveConfidenceLabel(confidence: LeaveConfidence) {
    val label = when (confidence) {
        LeaveConfidence.SAFE -> "SAFE"
        LeaveConfidence.CONDITIONAL -> "CONDITIONAL"
        LeaveConfidence.BELOW_TARGET -> "BELOW TARGET"
        LeaveConfidence.INSUFFICIENT_DATA -> "INSUFFICIENT DATA"
    }
    val colors = MaterialTheme.colorScheme
    Text(label, style = MaterialTheme.typography.labelLarge, color = when (confidence) {
        LeaveConfidence.SAFE -> colors.primary
        LeaveConfidence.BELOW_TARGET -> colors.error
        else -> colors.onSurfaceVariant
    })
}

@Composable
internal fun LeaveAssumptionNotes(forecast: AttendanceForecast, result: ScenarioResult) {
    if (result.uncertainty.isNotEmpty()) {
        Text("Conditional factors · " + result.uncertainty.joinToString(", ") { it.description() },
            style = MaterialTheme.typography.bodySmall)
    }
    if (result.conservativeTimeline.baselineBelowTarget) Text("Conservative baseline is already below 75%.")
    for ((label, timeline) in listOf("Selected plan" to result.selectedTimeline, "Conservative forecast" to result.conservativeTimeline)) {
        for (drop in timeline.crossings.filterNot { it.meetsTarget }) {
            val local = drop.at.atZone(forecast.semester.zoneId)
            Text("$label falls below 75% by ${local.toLocalDate().dayLabel()} at ${local.format(DateTimeFormatter.ofPattern("HH:mm"))}.")
        }
    }
}

private fun ForecastUncertainty.description() = when (this) {
    ForecastUncertainty.NO_CONFIRMED_ATTENDANCE -> "current attendance is unconfirmed"
    ForecastUncertainty.UNCOVERED_SCHEDULE -> "timetable coverage is unconfirmed"
    ForecastUncertainty.UNRESOLVED_PAST -> "past attendance is unresolved"
    ForecastUncertainty.UNASSIGNED_PERIODS -> "unfinished periods are unresolved"
    ForecastUncertainty.OVERLAPPING_ATTENDANCE -> "planned attendances overlap"
    ForecastUncertainty.INVALID_INTERVALS -> "some class times need review"
}
