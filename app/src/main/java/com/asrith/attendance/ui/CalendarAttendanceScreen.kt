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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.domain.CalendarGrid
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
    Screen {
        SectionHeading("Semester calendar", "Tap a date for saved attendance or to mark its scheduled classes.")
        Observe(model.semesters, "Could not load the semester calendar.") { semesters ->
            val activeZone = semesters.firstOrNull { now.atZone(it.zoneId).toLocalDate() in it.startDate..it.endDate }?.zoneId
            val today = now.atZone(activeZone ?: ZoneId.systemDefault()).toLocalDate()
            val month = monthString?.let(YearMonth::parse) ?: YearMonth.from(today)
            val dates = remember(model, semesters, month) {
                model.recordedDates(semesters, month.atDay(1), month.atEndOfMonth())
            }
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { calendar.shiftMonth(month, -1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                        Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())),
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        IconButton(onClick = { calendar.shiftMonth(month, 1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month") }
                    }
                    TextButton(onClick = calendar::resetMonth, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Today") }
                    Observe(dates, "Could not load attendance for this month.") { recorded ->
                        CalendarDates(month, today, recorded, onDate)
                    }
                }
            }
            if (semesters.isEmpty()) Text("Set up a semester to track attendance by date.")
        }
    }
}

@Composable
private fun CalendarDates(month: YearMonth, today: LocalDate, recorded: Set<LocalDate>, onDate: (LocalDate) -> Unit) {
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
                    val color = if (isToday) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    Box(
                        Modifier.weight(1f).height(48.dp).background(color, shape)
                            .clickable(onClickLabel = "Open date details") { onDate(date) }
                            .semantics { contentDescription = accessibleLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(date.dayOfMonth.toString(), fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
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
            Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(3.dp))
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
