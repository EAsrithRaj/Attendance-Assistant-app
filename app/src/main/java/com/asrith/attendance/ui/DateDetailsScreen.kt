package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.scheduling.DatedClass
import com.asrith.attendance.data.local.entity.GpsAttemptEntity
import com.asrith.attendance.gps.GpsRuntime
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

@Composable internal fun DateDetailsScreen(model: ManagementViewModel, date: LocalDate, onTimetable: () -> Unit, gps: GpsRuntime? = null) {
    val attempts = gpsAttemptsForDate(gps, date)
    Screen {
        SectionHeading(date.dayLabel())
        Observe(model.semesters, "Could not load semesters.") { semesters ->
            val semester = semesters.firstOrNull { date in it.startDate..it.endDate }
            if (semester == null) {
                Text("No semester covers this date.")
                Button(onClick = onTimetable) { Text("Open timetable setup") }
            } else {
                val classes = remember(model, semester, date) { model.datedClasses(semester, date) }
                Observe(model.subjects, "Could not load subjects.") { subjects ->
                    Observe(classes, "Could not load periods for this date.") { day ->
                        DayPeriods(model, semester, date, subjects, day, attempts)
                    }
                }
            }
        }
    }
}

@Composable private fun DayPeriods(
    model: ManagementViewModel,
    semester: Semester,
    date: LocalDate,
    subjects: List<Subject>,
    day: List<DatedClass>,
    attempts: List<GpsAttemptEntity>,
) {
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DatedClass?>(null) }
    var showCancelled by rememberSaveable { mutableStateOf(false) }
    val (cancelled, scheduled) = day.partition { it.attendance?.status == AttendanceStatus.CANCELLED }
    val names = subjects.associate { it.id to it.name }
    val canMark = date <= model.today(semester.zoneId)
    val canAdd = date <= semester.lastInstructionalDate && subjects.any(Subject::isActive)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("${scheduled.size} scheduled", style = MaterialTheme.typography.titleMedium)
        if (date <= semester.lastInstructionalDate) {
            Button(onClick = { adding = true }, enabled = canAdd) { Text("Add period") }
        }
    }
    if (!canMark) Text("Present and absent can be marked starting on the class date.")
    if (scheduled.isEmpty()) {
        Text(when {
            date > semester.lastInstructionalDate -> "This date is outside instructional days."
            canAdd -> "No active periods for this date. Add a one-off class if you need one."
            else -> "Add an active subject in Subjects before scheduling a period."
        })
    }
    scheduled.forEach { row ->
        key(row.session.id) {
            val name = names[row.session.subjectId] ?: "Unknown subject"
            DatedClassCard(row, name) {
                GpsSessionStatus(row, attempts)
                AttendanceActions(model, row, name, day, canMark, onEdit = { editing = row })
            }
        }
    }
    if (cancelled.isNotEmpty()) {
        OutlinedButton(onClick = { showCancelled = !showCancelled }) {
            Text(if (showCancelled) "Hide cancelled and removed" else "Cancelled and removed (${cancelled.size})")
        }
        if (showCancelled) cancelled.forEach { row ->
            key(row.session.id) {
                val name = names[row.session.subjectId] ?: "Unknown subject"
                DatedClassCard(row, name) {
                    row.attendance?.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    AttendanceActions(model, row, name, day, canMark)
                }
            }
        }
    }
    if (adding) DatedPeriodEditor(model, semester, date, subjects, day, null) { adding = false }
    editing?.let { original ->
        key(original.session.id) {
            DatedPeriodEditor(model, semester, date, subjects, day, original) { editing = null }
        }
    }
}

@Composable private fun DatedPeriodEditor(
    model: ManagementViewModel,
    semester: Semester,
    date: LocalDate,
    subjects: List<Subject>,
    day: List<DatedClass>,
    original: DatedClass?,
    close: () -> Unit,
) {
    val prior = original?.session
    var subjectId by rememberSaveable { mutableStateOf(prior?.subjectId?.toString()) }
    var start by rememberSaveable { mutableStateOf(prior?.startTime?.toString().orEmpty()) }
    var end by rememberSaveable { mutableStateOf(prior?.endTime?.toString().orEmpty()) }
    var room by rememberSaveable { mutableStateOf(prior?.roomNumber.orEmpty()) }
    val sessionId = rememberSaveable { UUID.randomUUID().toString() }
    val operationId = rememberSaveable { UUID.randomUUID().toString() }
    val startTime = remember(start) { runCatching { LocalTime.parse(start.trim()) }.getOrNull() }
    val overlapping = day.any {
        it.session.id != prior?.id && it.session.subjectId.toString() == subjectId && it.session.startTime == startTime
    }
    val originalOverlap = original != null && prior != null && !original.persisted && day.any {
        it.persisted && it.session.subjectId == prior.subjectId && it.session.startTime == prior.startTime
    }
    val requiresDistinct = overlapping || originalOverlap
    var distinct by remember(subjectId, start, requiresDistinct) { mutableStateOf(false) }
    val submission = rememberSubmission()
    EditorDialog(
        if (prior == null) "Add dated period" else "Edit dated period", submission, close,
        onSave = {
            submission.save("Could not save this period.", close) {
                val selected = requireNotNull(subjectId) { "Choose a subject." }
                val replacement = ClassSession(
                    UUID.fromString(sessionId), semester.id, UUID.fromString(selected), null, date,
                    parseTime(start, "start time"), parseTime(end, "end time"), room.trim().ifBlank { null },
                )
                model.saveDatedPeriod(UUID.fromString(operationId), original, replacement, distinct)
            }
        },
        confirmLabel = if (prior == null) "Add period" else "Save dated edit",
        canConfirm = !requiresDistinct || distinct,
    ) {
        Text("Changes apply only to ${date.dayLabel()}.")
        original?.attendance?.let {
            Text("The replacement keeps the ${it.status.attendanceLabel().lowercase()} result. The original stays in history.")
        }
        val selected = subjects.find { it.id.toString() == subjectId }
        ChoiceMenu(selected?.name ?: "Choose subject", subjects.filter(Subject::isActive), Subject::name) {
            if (!submission.saving) subjectId = it.id.toString()
        }
        FormField("Start time (HH:MM)", start, { start = it }, !submission.saving)
        FormField("End time (HH:MM)", end, { end = it }, !submission.saving)
        FormField("Room (optional)", room, { room = it }, !submission.saving)
        if (requiresDistinct) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(distinct, { distinct = it }, enabled = !submission.saving)
                Text("This is a separate period from the class already at that time.")
            }
        }
    }
}
