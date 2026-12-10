package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.domain.attendance.AttendanceProjection
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.repository.DATED_EDIT_REASON
import com.asrith.attendance.domain.repository.DATED_REMOVAL_REASON
import com.asrith.attendance.gps.GpsRuntime
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@Composable
internal fun HomeAttendanceScreen(
    model: ManagementViewModel,
    onTimetable: () -> Unit,
    gps: GpsRuntime? = null,
    onPlan: ((UUID) -> Unit)? = null,
) {
    val now by model.now.collectAsStateWithLifecycle()
    Screen {
        Observe(model.semesters, "Could not load your semesters.") { semesters ->
            val semester = semesters.lastOrNull { now.atZone(it.zoneId).toLocalDate() in it.startDate..it.endDate }
                ?: semesters.lastOrNull { now.atZone(it.zoneId).toLocalDate() >= it.startDate }
                ?: semesters.firstOrNull()
            val today = now.atZone(semester?.zoneId ?: ZoneId.systemDefault()).toLocalDate()
            Text(today.dayLabel(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (semester == null) {
                AttendanceTotalCard(null, null, null, "Set up your first semester to track attendance.")
                EmptyPanel(Icons.Filled.DateRange, "No timetable configured", "Set semester dates and add weekly periods.",
                    "Open timetable setup", onTimetable)
            } else {
                val intelligence = model.intelligence
                val message = if (today < semester.startDate) "This semester starts on ${semester.startDate}." else "No confirmed attendance yet."
                if (intelligence != null && onPlan != null) {
                    val forecasts = remember(intelligence, semester.id, model) { intelligence.observe(semester.id, model.now) }
                    Observe(forecasts, "Could not load attendance and schedule.") { state ->
                        AttendanceTotalCard(semester, state?.forecast?.current, state?.forecast?.unverified, message)
                        if (state != null) AttendanceForecastCard(state) { onPlan(semester.id) }
                    }
                } else {
                    val reports = remember(model, semester) { model.attendanceSummary(semester) }
                    Observe(reports, "Could not load attendance totals.") { summary ->
                        val totals = summary?.overall
                        val projection = totals?.let { AttendanceProjection(it.present.toLong(), it.absent.toLong()) }
                        AttendanceTotalCard(semester, projection, totals?.unverified, message)
                    }
                }
                SectionHeading("Today’s timetable")
                TodayClasses(model, semester, today, onTimetable, gps)
            }
        }
    }
}

@Composable
private fun AttendanceTotalCard(semester: Semester?, confirmed: AttendanceProjection?, unverified: Int?, emptyMessage: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Overall attendance", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text("Target 75%", Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.labelMedium)
                }
            }
            semester?.let { Text(it.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(confirmed?.formattedAttendance() ?: "—", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary)
            Text(when (confirmed?.meetsTarget) {
                true -> "At or above target"
                false -> "Below target"
                null -> emptyMessage
            }, style = MaterialTheme.typography.bodyMedium)
            HorizontalDivider()
            Row(Modifier.fillMaxWidth()) {
                Metric("Attended", confirmed?.present?.toString() ?: "—", Modifier.weight(1f))
                Metric("Conducted", confirmed?.conducted?.toString() ?: "—", Modifier.weight(1f))
                Metric("Unverified", unverified?.toString() ?: "—", Modifier.weight(1f))
            }
            if (confirmed != null) {
                Text("Conducted periods include confirmed Present and Absent results.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TodayClasses(
    model: ManagementViewModel,
    semester: Semester,
    today: LocalDate,
    onTimetable: () -> Unit,
    gps: GpsRuntime?,
) {
    val rows = remember(model, semester, today) { model.datedClasses(semester, today) }
    val attempts = gpsAttemptsForDate(gps, today)
    Observe(rows, "Could not load today’s timetable.") { classes ->
        val visible = classes.filterNot { row ->
            val attendance = row.attendance
            attendance?.status == AttendanceStatus.CANCELLED &&
                (attendance.note == DATED_EDIT_REASON || attendance.note == DATED_REMOVAL_REASON)
        }
        if (visible.isEmpty()) {
            EmptyPanel(Icons.Filled.DateRange, "No classes today", "There are no scheduled or saved classes for this date.",
                "View timetable setup", onTimetable)
        } else {
            Observe(model.subjects, "Could not load subject names.") { subjects ->
                val names = subjects.associate { it.id to it.name }
                visible.forEach { row ->
                    key(row.session.id) {
                        val name = names[row.session.subjectId] ?: "Unknown subject"
                        DatedClassCard(row, name) {
                            GpsSessionStatus(row, attempts)
                            AttendanceActions(model, row, name, classes, canMark = true, quick = true)
                        }
                    }
                }
            }
        }
    }
}
