package com.asrith.attendance.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.domain.CalendarGrid
import com.asrith.attendance.domain.attendance.AttendanceProjection
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.Semester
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
    Screen {
        Observe(model.semesters, "Could not load the semester calendar.") { semesters ->
            val active = semesters.firstOrNull { now.atZone(it.zoneId).toLocalDate() in it.startDate..it.endDate }
            val today = now.atZone(active?.zoneId ?: ZoneId.systemDefault()).toLocalDate()
            val month = monthString?.let(YearMonth::parse) ?: YearMonth.from(today)
            val date = selectedDay?.let(LocalDate::parse)?.takeIf { YearMonth.from(it) == month }
                ?: if (YearMonth.from(today) == month) today else month.atDay(1)
            val attendance = remember(model, semesters, month) {
                model.calendarMonth(semesters, month.atDay(1), month.atEndOfMonth())
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(active?.name.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = calendar::resetMonth) { Text("Today") }
            }
            Observe(attendance, "Could not load attendance for this month.") { summary ->
                SectionCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { calendar.shiftMonth(month, -1) }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month")
                        }
                        Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())),
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center)
                        IconButton(onClick = { calendar.shiftMonth(month, 1) }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
                        }
                    }
                    CalendarDates(month, today, date, summary.recordedDates, calendar::selectDay)
                }
                SelectedDayPreview(model, semesters.firstOrNull { date in it.startDate..it.endDate }, date, onDate)
                CalendarMonthOverview(summary)
            }
            if (semesters.isEmpty()) Text("Set up a semester to track attendance by date.")
        }
    }
}

@Composable
private fun SelectedDayPreview(model: ManagementViewModel, semester: Semester?, date: LocalDate, open: (LocalDate) -> Unit) {
    SectionCard {
        Text(date.dayLabel(), style = MaterialTheme.typography.titleMedium)
        if (semester == null) {
            Text("No semester covers this date.")
        } else {
            val flow = remember(model, semester, date) { model.datedClasses(semester, date) }
            Observe(flow, "Could not load this date.") { rows ->
                val scheduled = rows.filter { it.attendance?.status != AttendanceStatus.CANCELLED }
                val recorded = scheduled.count { it.attendance != null }
                Text("${scheduled.size} scheduled · $recorded recorded · ${scheduled.size - recorded} unmarked")
                val cancelled = rows.size - scheduled.size
                if (cancelled > 0) Text("$cancelled cancelled or removed", style = MaterialTheme.typography.bodySmall)
            }
        }
        OutlinedButton(onClick = { open(date) }) { Text("Open day") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarMonthOverview(summary: CalendarMonthData) {
    val days = summary.days
    val present = days.sumOf { it.present.toLong() }
    val absent = days.sumOf { it.absent.toLong() }
    val projection = AttendanceProjection(present, absent)
    val attendedDays = days.count { it.present > 0 && it.absent == 0 && it.unverified == 0 && it.unmarked == 0 }
    val missedDays = days.count { it.absent > 0 && it.present == 0 && it.unverified == 0 && it.unmarked == 0 }
    val mixedDays = days.count { it.present > 0 && it.absent > 0 && it.unverified == 0 && it.unmarked == 0 }
    val unresolvedDays = days.count { it.unverified > 0 || it.unmarked > 0 }
    SectionCard {
        SectionHeading("Month overview", "Completed saved periods")
        if (attendedDays + missedDays + mixedDays + unresolvedDays == 0) {
            Text("No completed attendance to show for this month.")
        } else {
            Text("Days", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric("Attended", attendedDays.toString())
                Metric("Missed", missedDays.toString())
                Metric("Mixed", mixedDays.toString())
                Metric("Need review", unresolvedDays.toString())
            }
            HorizontalDivider()
            Text("Periods", style = MaterialTheme.typography.titleSmall)
            Text("$present present · $absent absent · ${days.sumOf { it.unverified }} unverified · ${days.sumOf { it.unmarked }} unmarked")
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
    recorded: Set<LocalDate>,
    onDate: (LocalDate) -> Unit,
) {
    val grid = remember(month) { CalendarGrid.days(month) }
    val shape = RoundedCornerShape(8.dp)
    val weekdayLabels = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        weekdayLabels.forEach { day ->
            Text(day, Modifier.weight(1f), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    grid.chunked(7).forEach { week ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            week.forEach { date ->
                if (date == null) {
                    Spacer(Modifier.weight(1f).height(48.dp))
                } else {
                    val isToday = date == today
                    val hasRecord = date in recorded
                    val accessibleLabel = date.dayLabel() + (if (isToday) ", today" else "") +
                        (if (hasRecord) ", attendance recorded" else ", no saved attendance")
                    val colors = MaterialTheme.colorScheme
                    val isSelected = date == selectedDate
                    val shapeColor = when {
                        isSelected -> colors.primaryContainer
                        isToday -> colors.surfaceContainerHigh
                        else -> colors.surface
                    }
                    Box(
                        Modifier.weight(1f).height(48.dp).background(shapeColor, shape)
                            .clickable(onClickLabel = "Preview date") { onDate(date) }
                            .semantics { contentDescription = accessibleLabel; selected = isSelected },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(date.dayOfMonth.toString(), fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) colors.onPrimaryContainer else if (isToday) colors.primary else colors.onSurface)
                        if (hasRecord) {
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(5.dp)
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)))
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CalendarLegend("Today") {
            Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(3.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(3.dp)))
        }
        CalendarLegend("Saved attendance") {
            Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)))
        }
    }
}

@Composable private fun CalendarLegend(label: String, marker: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        marker()
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
