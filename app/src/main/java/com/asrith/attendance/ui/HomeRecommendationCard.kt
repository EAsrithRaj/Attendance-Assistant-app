package com.asrith.attendance.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.asrith.attendance.data.repository.ForecastState
import com.asrith.attendance.domain.attendance.AttendanceForecast
import com.asrith.attendance.domain.attendance.LeaveConfidence
import com.asrith.attendance.domain.attendance.LeavePlanner
import com.asrith.attendance.domain.attendance.ScenarioRecommendation
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

internal enum class HomeReview(val label: String) {
    TIMETABLE("Review timetable"),
    ATTENDANCE("Review attendance"),
    CLASS_TIMES("Review class times"),
}

internal data class HomeRecommendation(
    val headline: String,
    val detail: String? = null,
    val review: HomeReview? = null,
)

internal fun homeRecommendation(state: ForecastState): HomeRecommendation {
    val (forecast, confirmedThrough, invalidatedOn) = state
    val tomorrowDate = forecast.today.plusDays(1)
    val lastDay = forecast.semester.lastInstructionalDate
    val withinTerm = tomorrowDate in forecast.planningStart..lastDay
    val covered = confirmedThrough != null && tomorrowDate <= confirmedThrough
    val review = when {
        withinTerm && (!covered || invalidatedOn != null) -> HomeReview.TIMETABLE
        forecast.invalidIntervals.any { it.key.date <= tomorrowDate } -> HomeReview.CLASS_TIMES
        forecast.unresolvedPast > 0 -> HomeReview.ATTENDANCE
        else -> null
    }
    if (!withinTerm) return HomeRecommendation("No classes tomorrow.", review = review)
    if (confirmedThrough == null || !covered) {
        return HomeRecommendation("Review your timetable to get a recommendation.", review = review)
    }

    val tomorrow = LeavePlanner.tomorrow(forecast, confirmedThrough)
    val wholeDay = tomorrow.wholeDay
    val result = wholeDay.result
    val subset = tomorrow.subset
    if (wholeDay.confidence == LeaveConfidence.SAFE) {
        val detail = if (result != null && result.attending > 0) "Attend your remaining classes today first." else null
        return HomeRecommendation("You can skip tomorrow.", detail, review)
    }
    if (subset?.confidence == LeaveConfidence.SAFE) {
        val periods = subset.hypotheticalAbsences.sortedBy { it.startsAt }
        val slots = periods.joinToString(", ") { "${it.startTime}–${it.endTime}" }
        val count = if (periods.size == 1) "1 period" else "${periods.size} periods"
        return HomeRecommendation("You can skip $count tomorrow.", "$slots. Attend the rest.", review)
    }
    if (tomorrow.eligiblePeriods == 0 && tomorrow.unavailablePeriods == 0) {
        val next = forecast.remaining.firstOrNull { it.key.date > tomorrowDate && it.key.date <= confirmedThrough }
        val nextDay = next?.key?.date?.let { date ->
            if (date <= forecast.today.plusWeeks(1)) date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
            else date.format(DateTimeFormatter.ofPattern("EEEE, d MMM"))
        }
        return HomeRecommendation("No classes tomorrow.", nextDay?.let { "Next classes on $it." }, review)
    }
    if (tomorrow.unavailablePeriods == 0 && result?.uncertainty?.isEmpty() == true) {
        when (result.recommendation) {
            ScenarioRecommendation.BELOW_TARGET ->
                return HomeRecommendation("You need to attend tomorrow.", "Skipping the day would leave you below 75%.", review)
            ScenarioRecommendation.INTERIM_DROP, ScenarioRecommendation.REACHES_TARGET ->
                return HomeRecommendation("Plan to attend tomorrow.", "Skipping could put you below 75%.", review)
            else -> Unit
        }
    }
    val headline = when (review) {
        HomeReview.ATTENDANCE -> "Review past attendance to get a recommendation."
        HomeReview.CLASS_TIMES -> "Review class times to get a recommendation."
        else -> if (forecast.current.conducted == 0L) "Mark attendance to get a recommendation."
            else "No clear recommendation for tomorrow yet."
    }
    return HomeRecommendation(headline, review = review)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeRecommendationCard(
    state: ForecastState,
    recommendation: HomeRecommendation,
    onPlan: () -> Unit,
    onTimetable: () -> Unit,
    onReviewClassTimes: (LocalDate) -> Unit,
    onConfirm: suspend (AttendanceForecast, LocalDate) -> Unit,
) {
    var coverageReview by remember(state.forecast.semester.id) { mutableStateOf<ForecastState?>(null) }
    SectionCard(color = MaterialTheme.colorScheme.surfaceContainer) {
        Text(recommendation.headline, style = MaterialTheme.typography.titleMedium)
        recommendation.detail?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            recommendation.review?.let { review ->
                Button(onClick = {
                    when (review) {
                        HomeReview.TIMETABLE -> coverageReview = state
                        HomeReview.ATTENDANCE -> state.forecast.firstUnresolvedDate?.let(onReviewClassTimes)
                        HomeReview.CLASS_TIMES -> onReviewClassTimes(state.forecast.invalidIntervals.first().key.date)
                    }
                }) { Text(review.label) }
            }
            TextButton(onClick = onPlan) { Text("Plan attendance") }
        }
    }
    coverageReview?.let { captured ->
        CoverageConfirmationDialog(captured.forecast, captured.forecast.semester.lastInstructionalDate,
            onClose = { coverageReview = null }, onConfirm = onConfirm,
            changedOn = captured.invalidatedOn,
            onTimetable = {
                coverageReview = null
                onTimetable()
            })
    }
}
