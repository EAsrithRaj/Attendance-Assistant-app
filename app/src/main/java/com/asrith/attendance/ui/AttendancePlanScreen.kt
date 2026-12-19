package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import com.asrith.attendance.data.repository.ForecastState
import com.asrith.attendance.domain.attendance.AttendanceForecast
import com.asrith.attendance.domain.attendance.AttendanceProjection
import com.asrith.attendance.domain.attendance.AttendanceScenario
import com.asrith.attendance.domain.attendance.ForecastPeriod
import com.asrith.attendance.domain.attendance.ForecastPeriodState
import com.asrith.attendance.domain.attendance.LeaveConfidence
import com.asrith.attendance.domain.attendance.LeavePlanner
import com.asrith.attendance.domain.attendance.LeaveRecommendation
import com.asrith.attendance.domain.attendance.PlannedAttendance
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.util.UUID

@Composable
internal fun AttendancePlanScreen(model: ManagementViewModel, semesterId: UUID, onTimetable: () -> Unit) {
    val intelligence = requireNotNull(model.intelligence)
    val states = remember(intelligence, semesterId, model) { intelligence.observe(semesterId, model.now) }
    Screen {
        Observe(states, "Could not load the attendance plan.") { state ->
            if (state == null) Text("This semester is unavailable.") else {
                Observe(model.subjects, "Could not load subject names.") { subjects ->
                    val plan by model.plan.collectAsStateWithLifecycle()
                    AttendancePlanContent(state, subjects.associate { it.id to it.name }, onTimetable,
                        plan.takeIf { it.semesterId == semesterId } ?: PlannerDraft(semesterId), model::updatePlan) { forecast, date ->
                        intelligence.confirm(forecast, date)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AttendancePlanContent(
    state: ForecastState,
    subjectNames: Map<UUID, String>,
    onTimetable: () -> Unit,
    plan: PlannerDraft,
    update: (PlannerDraft) -> Unit,
    confirmCoverage: suspend (AttendanceForecast, LocalDate) -> Unit,
) {
    val forecast = state.forecast
    val firstDay = forecast.planningStart
    val lastDay = forecast.semester.lastInstructionalDate
    val tomorrow = forecast.today.plusDays(1)
    val defaultDate = minOf(lastDay, maxOf(firstDay, tomorrow))
    val active = plan.scenario
    var choosingDay by remember { mutableStateOf(false) }
    var clearingPlan by remember { mutableStateOf(false) }
    var coverageReview by remember(forecast.semester.id) { mutableStateOf<Pair<AttendanceForecast, LocalDate>?>(null) }
    val date = plan.date?.takeIf { it in firstDay..lastDay } ?: defaultDate
    val stale = active?.isStale(forecast) == true
    val day = forecast.days.firstOrNull { it.date == date }
    val periods = day?.periods.orEmpty()
    val upcoming = periods.filter { it.stateAt(forecast.asOf) != ForecastPeriodState.COMPLETED }
    val available = periods.count { it.canPlan(forecast.asOf) }

    fun moveTo(next: LocalDate) {
        update(plan.copy(date = next))
        choosingDay = false
    }

    SectionCard(color = MaterialTheme.colorScheme.surfaceContainer) {
        Text(forecast.semester.name, style = MaterialTheme.typography.titleMedium)
        ProjectionLine("Current confirmed", forecast.current)
        if (forecast.current.conducted == 0L) {
            Text("Overall target 75%", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
        Text("Present ${forecast.current.present} · Absent ${forecast.current.absent} · Unverified ${forecast.unverified}",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (forecast.unresolvedPast > 0) Text("${forecast.unresolvedPast} past periods need review.",
            color = MaterialTheme.colorScheme.error)
    }
    if (forecast.invalidIntervals.isNotEmpty()) {
        ErrorText("Class times need review before these periods can be counted.")
        forecast.invalidIntervals.forEach { period ->
            Text("${period.key.date.dayLabel()} · ${subjectNames[period.subjectId] ?: "Unknown subject"} · ${period.startTime}–${period.endTime}")
        }
    }
    if (firstDay <= lastDay) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.compact)) {
            Text(coverageLabel(state))
            state.invalidatedOn?.let { ErrorText("Schedule changed on ${it.dayLabel()}. Review coverage for the affected date.") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { coverageReview = forecast to date }) { Text("Confirm coverage") }
                TextButton(onClick = onTimetable) { Text("Timetable") }
            }
        }
        HorizontalDivider()
        Text("Hypothetical plan · Preview only", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        if (tomorrow !in firstDay..lastDay) Text("Tomorrow is outside this semester’s remaining instructional dates.")
        SectionHeading(if (date == tomorrow) "Tomorrow" else "Plan a day", date.dayLabel())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(enabled = !stale && date > firstDay, onClick = { moveTo(date.minusDays(1)) }) { Text("Previous") }
            OutlinedButton(enabled = !stale, onClick = { choosingDay = true }) { Text("Choose date") }
            TextButton(enabled = !stale && date < lastDay, onClick = { moveTo(date.plusDays(1)) }) { Text("Next") }
        }
        if (stale) {
            ErrorText("The schedule or class status changed. Review this plan before using its forecast.")
            Button(onClick = { update(plan.copy(scenario = active?.rebase(forecast))) }) { Text("Review schedule changes") }
        }
        if (upcoming.isEmpty()) Text(if (state.confirmedThrough?.let { date <= it } == true)
            "No upcoming periods on this reviewed date." else "No upcoming periods are known for this date.")
        if (available == 0 && upcoming.isNotEmpty()) Text("No periods can be selected on this date.")
        day?.cancelledCount?.takeIf { it > 0 }?.let { Text("Cancelled periods excluded · $it") }
        val candidate = active ?: AttendanceScenario.forDate(forecast, lastDay)
        if (available > 0) {
            Button(enabled = !stale, onClick = {
                update(plan.copy(date = date, scenario = candidate.chooseDay(date, PlannedAttendance.MISS)))
            }) {
                Text("Miss all available periods")
            }
            OutlinedButton(enabled = !stale, onClick = {
                update(plan.copy(date = date, scenario = candidate.attendUnassignedOn(date)))
            }) { Text("Attend the rest") }
        }
        periods.forEach { period ->
            key(period.key) {
                PeriodPlanRow(period, subjectNames[period.subjectId] ?: "Unknown subject",
                    candidate.choices[period.key], period.stateAt(forecast.asOf), enabled = !stale) {
                    update(plan.copy(date = date, scenario = candidate.choose(period.key, it)))
                }
            }
        }
        if (!stale) {
            val throughDate = candidate.moveThrough(forecast, date)
            val wholeDay = active == null && available > 0
            if (wholeDay || active != null) {
                val example = if (wholeDay) throughDate.chooseDay(date, PlannedAttendance.MISS) else throughDate
                val recommendation = remember(forecast, example, state.confirmedThrough) {
                    LeavePlanner.day(forecast, example, state.confirmedThrough)
                }
                ScenarioCard(forecast, recommendation, wholeDay)
            }
        }
        if (active != null) TextButton(onClick = { clearingPlan = true }) { Text("Clear plan") }
    } else {
        Text("No remaining instructional days in this semester.")
    }
    HorizontalDivider()
    SectionCard {
        SemesterOutlook(state, active)
    }
    SectionCard {
        Text("What the forecast includes", style = MaterialTheme.typography.titleSmall)
        Text("Past saved without results ${forecast.savedUnmarked} · Past timetable previews ${forecast.expectedPast}")
        Text("Expected future periods ${forecast.expectedFuture} · Available to plan ${forecast.selectable.size}")
        Text("In progress without a result ${forecast.inProgress} · Saved results awaiting class end ${forecast.premarked}")
    }

    if (clearingPlan) {
        AlertDialog(
            onDismissRequest = { clearingPlan = false },
            title = { Text("Clear this plan?") },
            text = { Text("This clears the hypothetical choices for all dates in this plan.") },
            confirmButton = {
                TextButton(onClick = {
                    update(plan.copy(scenario = null))
                    clearingPlan = false
                }) { Text("Clear choices") }
            },
            dismissButton = { TextButton(onClick = { clearingPlan = false }) { Text("Keep planning") } },
        )
    }

    if (choosingDay) ForecastDateDialog("Choose plan date", date, "Choose date", { choosingDay = false }, onSave = {
        require(it in firstDay..lastDay) { "Choose a date within the remaining instructional days." }
        moveTo(it)
    })
    coverageReview?.let { (captured, through) ->
        CoverageConfirmationDialog(captured, through, onClose = { coverageReview = null }, onConfirm = confirmCoverage)
    }
}

@Composable
internal fun CoverageConfirmationDialog(
    forecast: AttendanceForecast,
    through: LocalDate,
    onClose: () -> Unit,
    onConfirm: suspend (AttendanceForecast, LocalDate) -> Unit,
    changedOn: LocalDate? = null,
    onTimetable: (() -> Unit)? = null,
) {
    val submission = rememberSubmission()
    EditorDialog("Confirm timetable coverage", submission, onClose, onSave = {
        submission.save("Could not confirm timetable coverage.", onClose) { onConfirm(forecast, through) }
    }, confirmLabel = "Confirm coverage") {
        if (changedOn != null) Text("The first change is on ${changedOn.dayLabel()}.")
        Text("Confirm that your timetable includes all classes, cancellations, and calendar exceptions from ${forecast.planningStart.dayLabel()} through ${through.dayLabel()}.")
        if (onTimetable != null) TextButton(onClick = onTimetable) { Text("Open timetable setup") }
    }
}

@Composable
private fun PeriodPlanRow(period: ForecastPeriod, name: String, selected: PlannedAttendance?, state: ForecastPeriodState, enabled: Boolean,
                          onChoice: (PlannedAttendance?) -> Unit) {
    SectionCard {
        Text(name, style = MaterialTheme.typography.titleSmall)
        Text(listOfNotNull("${period.startTime}–${period.endTime}", period.room).joinToString(" · "))
        if (state == ForecastPeriodState.SELECTABLE) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlannedAttendance.entries.forEach { choice ->
                FilterChip(selected = selected == choice, enabled = enabled,
                    onClick = { onChoice(choice.takeUnless { it == selected }) },
                    label = { Text(if (choice == PlannedAttendance.ATTEND) "Attend" else "Miss") })
            }
        } else {
            Text(when (state) {
                ForecastPeriodState.COMPLETED -> "Completed"
                ForecastPeriodState.PREMARKED -> "Saved ${period.recordedStatus?.attendanceLabel()?.lowercase()} · Awaiting class end"
                ForecastPeriodState.IN_PROGRESS -> "In progress"
                ForecastPeriodState.SELECTABLE -> error("Selectable periods have planning controls")
            })
        }
    }
}

@Composable
private fun ScenarioCard(forecast: AttendanceForecast, recommendation: LeaveRecommendation, wholeDayPreview: Boolean) {
    val result = recommendation.result ?: return
    SectionCard(color = MaterialTheme.colorScheme.surfaceContainer) {
        Text(if (wholeDayPreview) "If you miss all available periods this day" else "Selected attendance plan",
            style = MaterialTheme.typography.titleMedium)
        LeaveConfidenceLabel(recommendation.confidence)
        Text("Assume attendance at every other selectable period through this date.")
        Text("Attend ${result.attending} · Miss ${result.missed} · Unresolved unfinished ${result.undecided}")
        if (result.savedPresent > 0 || result.savedAbsent > 0) {
            Text("Saved results counted at class end · ${result.savedPresent} present · ${result.savedAbsent} absent")
        }
        ProjectionLine("Projected attendance", result.projected)
        ProjectionLine("Conservative forecast", result.conservative)
        Text("The conservative forecast models ${forecast.unresolvedPast} unresolved past and ${result.undecided} unassigned periods as missed.")
        result.conservativeAdditionalMisses?.let { Text("Calculated absence budget after this date · $it") }
        result.conservative.attendToRecover?.takeIf { it > 0 }?.let { Text("Consecutive attendances to recover after this date · $it") }
        LeaveAssumptionNotes(forecast, result)
    }
}

@Composable
private fun SemesterOutlook(state: ForecastState, draft: AttendanceScenario?) {
    val forecast = state.forecast
    val outlook = remember(forecast, draft, state.confirmedThrough) {
        LeavePlanner.semester(forecast, draft, state.confirmedThrough)
    }
    SectionHeading("Semester outlook")
    ProjectionLine("Best case · Attend every selectable period", outlook.bestCase)
    val planned = outlook.plannedCase
    if (planned != null) {
        ProjectionLine("Planned case · Attend all other selectable periods", planned.projected)
        Text("Hypothetical absences · ${planned.missed} across the semester")
        ProjectionLine("Conservative case · Count unresolved periods as missed", planned.conservative)
        if (planned.savedPresent > 0 || planned.savedAbsent > 0) {
            Text("Saved results included at class end · ${planned.savedPresent} present · ${planned.savedAbsent} absent")
        }
        if (forecast.unresolvedPast + planned.undecided > 0) {
            Text("Conservative assumptions · ${forecast.unresolvedPast} unresolved past · ${planned.undecided} unresolved unfinished")
        }
        LeaveConfidenceLabel(outlook.plannedConfidence)
        LeaveAssumptionNotes(forecast, planned)
    } else {
        Text("Review the timetable changes to refresh the planned and conservative cases.")
    }
    when (val recovery = outlook.consecutiveAttendanceNeeded) {
        null -> Text("Consecutive attendances to recover · Insufficient data")
        0L -> Text("Current confirmed results meet 75%.")
        else -> {
            Text("Consecutive attendances needed from confirmed results · $recovery")
            Text(if (outlook.recoveryPossible == true) "Recovery is possible in the best case with ${forecast.selectable.size} selectable periods."
                else "Recovery is unreachable on the current timetable, even if you attend every selectable period.")
            outlook.recoveryWithPlan?.let { possible ->
                Text(if (possible) "The selected plan can reach 75%." else "The selected plan cannot reach 75%.")
            }
            if (outlook.conservativeBestCase.meetsTarget == false && outlook.bestCase.meetsTarget == true) {
                Text("The best case ends below 75% if unresolved periods become absences.")
            }
        }
    }
    outlook.additionalAbsences?.let { count ->
        Text(if (outlook.budgetConfidence == LeaveConfidence.SAFE) "Additional safe semester absences · $count"
            else "Additional semester absences under these assumptions · $count")
        if (draft?.choices?.isNotEmpty() == true) Text("This budget preserves the Attend and Miss choices you set.")
    }
    if (!outlook.coverageComplete && forecast.planningStart <= forecast.semester.lastInstructionalDate) {
        Text("Conditional semester outlook · Timetable coverage ends before the last instructional date.")
    }
    if (forecast.selectable.isEmpty()) Text("No selectable periods remain on the current timetable.")
    if (forecast.anyOverlappingPeriods) Text("The timetable includes overlapping periods. Attending every period may be impractical.")
}

@Composable
private fun ForecastDateDialog(
    title: String, initial: LocalDate, action: String, onClose: () -> Unit,
    onSave: suspend (LocalDate) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial.toString()) }
    val submission = rememberSubmission()
    EditorDialog(title, submission, onClose, onSave = {
        submission.save("Could not use this date. Try again.", onClose) {
            onSave(parseDate(text, "the date"))
        }
    }, confirmLabel = action) {
        FormField("Date (YYYY-MM-DD)", text, { text = it }, !submission.saving)
    }
}

@Composable
internal fun ProjectionLine(label: String, projection: AttendanceProjection) {
    val target = when (projection.meetsTarget) {
        true -> "At or above 75%"
        false -> "Below 75%"
        null -> "Insufficient data"
    }
    Column {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text("${projection.formattedAttendance() ?: "—"} · ${projection.present}/${projection.conducted} attended · $target",
            style = MaterialTheme.typography.bodyMedium, color = when (projection.meetsTarget) {
                true -> MaterialTheme.colorScheme.primary
                false -> MaterialTheme.colorScheme.error
                null -> MaterialTheme.colorScheme.onSurfaceVariant
            })
    }
}

private fun coverageLabel(state: ForecastState) = state.confirmedThrough?.let { "Timetable confirmed through ${it.dayLabel()}" }
    ?: "Timetable coverage unconfirmed"

internal fun AttendanceProjection.formattedAttendance(): String? = percentage?.let {
    NumberFormat.getPercentInstance().apply {
        maximumFractionDigits = 1
        roundingMode = RoundingMode.DOWN
    }.format(present.toDouble() / conducted)
}
