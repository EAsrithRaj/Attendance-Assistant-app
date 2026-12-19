package com.asrith.attendance.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.domain.CalendarGrid
import com.asrith.attendance.domain.model.AttendanceStatus
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun CalendarAttendanceScreen(
    calendar: AttendanceViewModel,
    model: ManagementViewModel,
    onDate: (LocalDate) -> Unit,
) {
    val monthString by calendar.month.collectAsStateWithLifecycle()
    val now by model.now.collectAsStateWithLifecycle()
    val selectedDay by calendar.selectedDay.collectAsStateWithLifecycle()
    Screen(horizontal = 8.dp) {
        Observe(model.semesters, "Could not load the semester calendar.") { semesters ->
            val active = semesters.firstOrNull { now.atZone(it.zoneId).toLocalDate() in it.startDate..it.endDate }
            val today = now.atZone(active?.zoneId ?: ZoneId.systemDefault()).toLocalDate()
            val month = monthString?.let(YearMonth::parse) ?: YearMonth.from(today)
            val date = selectedDay?.let(LocalDate::parse)?.takeIf { YearMonth.from(it) == month }
                ?: if (YearMonth.from(today) == month) today else month.atDay(1)
            val attendance = remember(model, semesters, month) {
                model.calendarMonth(semesters, month.atDay(1), month.atEndOfMonth())
            }
            Observe(attendance, "Could not load attendance for this month.") { summary ->
                val selected = summary.agenda[date]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { calendar.shiftMonth(month, -1) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month")
                    }
                    Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())),
                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    IconButton(onClick = { calendar.shiftMonth(month, 1) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
                    }
                    TextButton(onClick = calendar::resetMonth) { Text("Today") }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    CalendarDates(month, today, date, summary.agenda, calendar::selectDay)
                }
                SelectedDayPreview(model, selected, date, onDate)
                CalendarMonthOverview(summary)
            }
            if (semesters.isEmpty()) Text("Set up a semester to track attendance by date.")
        }
    }
}

@Composable
private fun SelectedDayPreview(model: ManagementViewModel, day: CalendarDay?, date: LocalDate, open: (LocalDate) -> Unit) {
    SectionCard {
        ActionRow(action = { Button(onClick = { open(date) }) { Text("Open day") } }) {
            Text(date.dayLabel(), style = MaterialTheme.typography.titleMedium)
        }
        if (day == null) {
            Text("No semester covers this date.")
        } else {
            Text(day.semester.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            day.override?.let { Text(it.displayName(), color = MaterialTheme.colorScheme.primary) }
            val count = day.scheduled.size
            Text("$count scheduled · ${day.recorded} recorded · ${count - day.recorded} unmarked",
                style = MaterialTheme.typography.bodyMedium)
            if (count > 0) Observe(model.subjects, "Could not load subject names.") { subjects ->
                val names = subjects.associate { it.id to it.name }
                day.scheduled.forEach { row ->
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(row.session.startTime.toString(), style = MaterialTheme.typography.labelMedium)
                        Text(names[row.session.subjectId] ?: "Unknown subject", Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium)
                        AttendanceStateLabel(row.attendance?.status)
                    }
                }
            }
            if (day.rows.size > count) Text("${day.rows.size - count} cancelled or removed", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarMonthOverview(summary: CalendarMonthData) {
    val days = summary.days
    val projection = summary.projection
    SectionCard {
        SectionHeading("Month overview", "Completed saved periods")
        if (summary.attended + summary.missed + summary.mixed + summary.unresolved == 0) {
            Text("No completed attendance to show for this month.")
        } else {
            Text("Days", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric("Attended", summary.attended.toString())
                Metric("Missed", summary.missed.toString())
                Metric("Mixed", summary.mixed.toString())
                Metric("Need review", summary.unresolved.toString())
            }
            HorizontalDivider()
            Text("Periods", style = MaterialTheme.typography.titleSmall)
            Text("${projection.present} present · ${projection.absent} absent · ${days.sumOf { it.unverified }} unverified · ${days.sumOf { it.unmarked }} unmarked")
            Text(projection.formattedAttendance()?.let { "$it confirmed attendance" } ?: "Confirmed attendance unavailable",
                style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun CalendarDates(
    month: YearMonth,
    today: LocalDate,
    selectedDate: LocalDate,
    agenda: Map<LocalDate, CalendarDay>,
    onDate: (LocalDate) -> Unit,
) {
    val grid = remember(month) { CalendarGrid.days(month) }
    val shape = RoundedCornerShape(8.dp)
    val largeType = LocalDensity.current.fontScale > 1.3f
    val weekdayLabels = java.time.DayOfWeek.entries.map {
        it.getDisplayName(if (largeType) java.time.format.TextStyle.NARROW else java.time.format.TextStyle.SHORT, Locale.getDefault())
    }
    Row(Modifier.fillMaxWidth()) {
        weekdayLabels.forEach { day ->
            Text(day, Modifier.weight(1f), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    grid.chunked(7).forEach { week ->
        Row(Modifier.fillMaxWidth()) {
            week.forEach { date ->
                if (date == null) {
                    Spacer(Modifier.weight(1f).height(48.dp))
                } else {
                    val isToday = date == today
                    val day = agenda[date]
                    val hasRecord = day?.hasRecord == true
                    val accessibleLabel = date.dayLabel() + (if (isToday) ", today" else "") +
                        (if (hasRecord) ", attendance recorded" else ", no saved attendance")
                    val colors = MaterialTheme.colorScheme
                    val isSelected = date == selectedDate
                    val shapeColor = when {
                        isSelected -> colors.primary
                        isToday -> colors.surfaceContainerHigh
                        else -> colors.background
                    }
                    Box(
                        Modifier.weight(1f).heightIn(min = if (largeType) 64.dp else 48.dp).background(shapeColor, shape)
                            .clickable(onClickLabel = "Preview date") { onDate(date) }
                            .semantics {
                                contentDescription = accessibleLabel
                                selected = isSelected
                                stateDescription = day?.statusDescription().orEmpty()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(date.dayOfMonth.toString(), fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 6.dp),
                            color = if (isSelected) colors.onPrimary else if (isToday) colors.primary else colors.onSurface)
                        val marker = when {
                            day == null -> null
                            day.override != null -> colors.tertiary
                            day.scheduled.any { it.attendance?.status == AttendanceStatus.ABSENT } -> colors.error
                            day.scheduled.any { it.attendance?.status != AttendanceStatus.PRESENT } -> colors.onSurfaceVariant
                            day.scheduled.isNotEmpty() -> colors.primary
                            else -> null
                        }
                        if (marker != null) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp)
                            .size(5.dp).background(if (isSelected) colors.onPrimary else marker, RoundedCornerShape(50)))
                    }
                }
            }
        }
    }
    CalendarKey()
}

private fun CalendarDay.statusDescription() = buildList {
    override?.let { add(it.displayName()) }
    results.forEach { (status, count) -> add("$count ${status.attendanceLabel().lowercase()}") }
}.joinToString(", ")

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun CalendarKey() {
    val colors = MaterialTheme.colorScheme
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Present" to colors.primary, "Absence" to colors.error, "Pending" to colors.onSurfaceVariant,
            "Exception" to colors.tertiary).forEach { (label, color) ->
            CalendarLegend(label) {
                Box(Modifier.size(6.dp).background(color, RoundedCornerShape(50)))
            }
        }
    }
}

@Composable private fun CalendarLegend(label: String, marker: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        marker()
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
