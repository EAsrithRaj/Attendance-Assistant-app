package com.asrith.attendance.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.domain.attendance.AttendanceProjection
import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.repository.DATED_EDIT_REASON
import com.asrith.attendance.domain.repository.DATED_REMOVAL_REASON
import com.asrith.attendance.gps.GpsRuntime
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun HomeAttendanceScreen(
    model: ManagementViewModel,
    onTimetable: () -> Unit,
    gps: GpsRuntime?,
    onPlan: (UUID) -> Unit,
    onReviewAttendance: () -> Unit,
    onReviewClassTimes: (LocalDate) -> Unit,
) {
    val now by model.now.collectAsStateWithLifecycle()
    Screen {
        Observe(model.semesters, "Could not load your semesters.") { semesters ->
            val semester = semesters.displayedSemester(now)
            val today = now.atZone(semester?.zoneId ?: ZoneId.systemDefault()).toLocalDate()
            Text(today.dayLabel(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (semester == null) {
                AttendanceTotalCard(null, null, "Set up your first semester to track attendance.")
                EmptyPanel(Icons.Filled.DateRange, "No timetable configured", "Set semester dates and add weekly periods.",
                    "Open timetable setup", onTimetable)
            } else {
                val message = if (today < semester.startDate) "This semester starts on ${semester.startDate}." else "No confirmed attendance yet."
                val reports = remember(model, semester) { model.attendanceSummary(semester) }
                Observe(reports, "Could not load attendance totals.") { summary ->
                    AttendanceTotalCard(semester, summary?.overall, message)
                }
                val intelligence = model.intelligence
                if (intelligence != null) {
                    val forecasts = remember(intelligence, semester.id, model) { intelligence.observe(semester.id, model.now) }
                    Observe(forecasts, "Could not load the attendance forecast.") { state ->
                        if (state != null) HomeRecommendationCard(
                            state, onPlan = { onPlan(semester.id) }, onTimetable = onTimetable,
                            onReviewAttendance = onReviewAttendance, onReviewClassTimes = onReviewClassTimes,
                            onConfirm = intelligence::confirm,
                        )
                    }
                }
                TodayClasses(model, semester, today, onTimetable, gps)
            }
        }
    }
}

@Composable
private fun AttendanceTotalCard(
    semester: Semester?,
    counts: AttendanceCounts?,
    emptyMessage: String,
) {
    val confirmed = counts?.let { AttendanceProjection(it.present.toLong(), it.absent.toLong()) }
    val colors = MaterialTheme.colorScheme
    SectionCard(color = colors.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Overall attendance", style = MaterialTheme.typography.titleMedium)
            semester?.let { Text(it.name, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
            AttendanceGauge(confirmed)
            StatusPill("Target 75%", colors.primaryContainer, colors.onPrimaryContainer)
            Text(when (confirmed?.meetsTarget) {
                true -> "At or above target"
                false -> "Below target"
                null -> emptyMessage
            }, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            if (confirmed != null && confirmed.conducted > 0) {
                Text("${confirmed.present} of ${confirmed.conducted} confirmed periods attended",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            } else if (counts != null) {
                Text("Results count after the period ends.", style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            counts?.unverified?.takeIf { it > 0 }?.let {
                Text("$it unverified", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AttendanceGauge(confirmed: AttendanceProjection?) {
    val colors = MaterialTheme.colorScheme
    val fraction = confirmed?.percentage?.div(100)?.toFloat()
    val indicator = if (confirmed?.meetsTarget == false) colors.error else colors.primary
    val overlayNumber = LocalDensity.current.fontScale <= 1.25f
    val value = confirmed?.formattedAttendance() ?: "—"
    Box(Modifier.widthIn(max = 216.dp).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxWidth().height(106.dp)) {
            val radius = minOf(size.width / 2 - 8.dp.toPx(), size.height - 8.dp.toPx())
            if (radius <= 0f) return@Canvas
            val center = Offset(size.width / 2, size.height)
            val topLeft = center - Offset(radius, radius)
            val diameter = Size(radius * 2, radius * 2)
            val stroke = Stroke(7.dp.toPx(), cap = StrokeCap.Round)
            drawArc(colors.outlineVariant, 180f, 180f, false, topLeft, diameter, style = stroke)
            if (fraction != null && fraction > 0f) {
                drawArc(indicator, 180f, 180f * fraction.coerceAtMost(1f), false, topLeft, diameter, style = stroke)
            }
            val angle = Math.toRadians(315.0)
            val radial = Offset(cos(angle).toFloat(), sin(angle).toFloat())
            drawLine(colors.onSurface, center + radial * (radius - 6.dp.toPx()),
                center + radial * (radius + 6.dp.toPx()), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
        if (overlayNumber) {
            Text(value, modifier = Modifier.padding(top = 34.dp),
                style = MaterialTheme.typography.displayLarge, color = colors.onSurface, textAlign = TextAlign.Center)
        }
    }
    if (!overlayNumber) Text(value, style = MaterialTheme.typography.displayLarge, textAlign = TextAlign.Center)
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
        val scheduled = visible.count { it.attendance?.status != AttendanceStatus.CANCELLED }
        SectionHeading("Today’s timetable", "$scheduled scheduled periods")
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
