package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import java.time.format.DateTimeFormatter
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

@Composable
internal fun HomeAttendanceScreen(
    model: ManagementViewModel,
    onTimetable: () -> Unit,
    gps: GpsRuntime?,
    onPlan: (UUID) -> Unit,
    onDate: (LocalDate) -> Unit,
) {
    val now by model.now.collectAsStateWithLifecycle()
    Screen {
        Observe(model.semesters, "Could not load your semesters.") { semesters ->
            val semester = semesters.displayedSemester(now)
            val today = now.atZone(semester?.zoneId ?: ZoneId.systemDefault()).toLocalDate()
            Text(today.dayLabel(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (semester == null) {
                EmptyPanel(Icons.Filled.DateRange, "Set up your semester",
                    "Choose your semester dates, then add subjects and weekly classes. Your attendance will appear here.",
                    "Open timetable setup", onTimetable)
                SectionHeading("Have a timetable image?", "After setup, use Import timetable in Settings. Review the times and subjects before saving.")
            } else {
                val message = if (today < semester.startDate) "This semester starts on ${semester.startDate}." else "No confirmed attendance yet."
                val reports = remember(model, semester) { model.attendanceSummary(semester) }
                Observe(reports, "Could not load attendance totals.") { summary ->
                    AttendanceTotalCard(semester, summary?.overall, message)
                }
                TodayClasses(model, semester, today, onTimetable, gps)
                val intelligence = model.intelligence
                if (intelligence != null) {
                    val forecasts = remember(intelligence, semester.id, model) { intelligence.observe(semester.id, model.now) }
                    Observe(forecasts, "Could not load the attendance forecast.") { state ->
                        val advice = remember(state) { state?.let(::homeRecommendation) }
                        val forecast = state?.forecast
                        forecast?.firstUnresolvedDate?.takeUnless { advice?.review == HomeReview.ATTENDANCE }?.let { date ->
                            SectionCard(color = MaterialTheme.colorScheme.surfaceContainer) {
                                val count = forecast.unresolvedPast
                                Text(if (count == 1) "1 period needs review" else "$count periods need review",
                                    style = MaterialTheme.typography.titleSmall)
                                Text("Start with ${date.dayLabel()}.", style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { onDate(date) }) { Text("Review missing attendance") }
                            }
                        }
                        val next = forecast?.remaining?.firstOrNull { it.startsAt > now }
                        if (next != null) {
                            Observe(model.subjects, "Could not load the next class.") { subjects ->
                                val name = subjects.find { it.id == next.subjectId }?.name ?: "Unknown subject"
                                ActionRow(action = {
                                    TextButton(onClick = { onDate(next.key.date) }) { Text("View next class") }
                                }) {
                                    Column {
                                        Text("Up next", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        Text(name, style = MaterialTheme.typography.titleSmall)
                                        Text("${next.key.date.format(DateTimeFormatter.ofPattern("EEE, d MMM"))} · ${next.startTime}",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        if (state != null && advice != null) HomeRecommendationCard(
                            state, advice, onPlan = { onPlan(semester.id) }, onTimetable = onTimetable,
                            onReviewClassTimes = onDate,
                            onConfirm = intelligence::confirm,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttendanceTotalCard(semester: Semester, counts: AttendanceCounts?, emptyMessage: String) {
    val confirmed = counts?.let { AttendanceProjection(it.present.toLong(), it.absent.toLong()) }
    val colors = MaterialTheme.colorScheme
    val below = confirmed?.meetsTarget == false
    SectionCard {
        Text(semester.name, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Text("Overall attendance", style = MaterialTheme.typography.titleMedium)
        if (confirmed != null && confirmed.conducted > 0) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.group), verticalArrangement = Arrangement.spacedBy(Space.item)) {
                Text(confirmed.formattedAttendance().orEmpty(), style = MaterialTheme.typography.displayLarge)
                Column {
                    Text(if (below) "Below target" else "At or above target",
                        style = MaterialTheme.typography.labelLarge, color = if (below) colors.error else colors.primary)
                    Text("Target 75%", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            LinearProgressIndicator(progress = { confirmed.present.toFloat() / confirmed.conducted },
                modifier = Modifier.fillMaxWidth(), color = if (below) colors.error else colors.primary,
                trackColor = colors.surfaceVariant)
            Text("${confirmed.present} of ${confirmed.conducted} confirmed periods attended", style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(emptyMessage, style = MaterialTheme.typography.titleSmall)
            Text("Target 75% · Results count after the period ends.", style = MaterialTheme.typography.bodyMedium)
        }
        if (counts != null && counts.unverified + counts.unmarked > 0) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.item)) {
                if (counts.unverified > 0) StatusPill("${counts.unverified} unverified", colors.tertiaryContainer, colors.onTertiaryContainer)
                if (counts.unmarked > 0) StatusPill("${counts.unmarked} unmarked", colors.tertiaryContainer, colors.onTertiaryContainer)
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
        val scheduled = visible.count { it.attendance?.status != AttendanceStatus.CANCELLED }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Today’s timetable", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text("$scheduled scheduled", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (today in semester.startDate..semester.endDate) {
            val exception = remember(model, semester.id, today) { model.dayOverride(semester.id, today) }
            Observe(exception, "Could not load day type.") { it?.let { day -> Text(day.displayName()) } }
        }
        if (visible.isEmpty()) {
            ActionRow(action = { TextButton(onClick = onTimetable) { Text("View timetable setup") } }) {
                Text("No classes today", style = MaterialTheme.typography.bodyMedium)
            }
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
