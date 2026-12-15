package com.asrith.attendance.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.asrith.attendance.domain.attendance.AttendanceForecast
import com.asrith.attendance.domain.attendance.ForecastUncertainty
import com.asrith.attendance.domain.attendance.LeaveConfidence
import com.asrith.attendance.domain.attendance.ScenarioResult
import java.time.format.DateTimeFormatter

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
