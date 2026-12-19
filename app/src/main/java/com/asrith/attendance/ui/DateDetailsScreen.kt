package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.data.local.entity.GpsAttemptEntity
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.SemesterDayKind
import com.asrith.attendance.domain.model.SemesterDayOverride
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.scheduling.DatedClass
import com.asrith.attendance.gps.GpsRuntime
import java.time.DayOfWeek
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
                val exceptions = remember(model, semester.id, date) { model.dayOverride(semester.id, date) }
                Observe(exceptions, "Could not load day type.") { exception ->
                    DayTypeEditor(model, semester, date, exception)
                }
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
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DatedClass?>(null) }
    var showCancelled by rememberSaveable { mutableStateOf(false) }
    val (cancelled, scheduled) = day.partition { it.attendance?.status == AttendanceStatus.CANCELLED }
    val names = subjects.associate { it.id to it.name }
    val now by model.now.collectAsStateWithLifecycle()
    val canMark = date <= now.atZone(semester.zoneId).toLocalDate()
    val canAdd = date <= semester.lastInstructionalDate && subjects.any(Subject::isActive)
    ActionRow(action = {
        if (date <= semester.lastInstructionalDate) {
            Button(onClick = { adding = true }, enabled = canAdd) { Text("Add period") }
        }
    }) { SectionHeading("${scheduled.size} scheduled") }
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

internal fun SemesterDayOverride.displayName(): String {
    val type = when (kind) {
        SemesterDayKind.HOLIDAY -> "Holiday"
        SemesterDayKind.EXAM -> "Exam"
        SemesterDayKind.SPECIAL_WORKING -> followWeekday?.let { "Following ${it.label()} timetable" } ?: "Special working day"
    }
    return listOfNotNull(type, label).joinToString(" · ")
}

@Composable
private fun DayTypeEditor(model: ManagementViewModel, semester: Semester, date: LocalDate, current: SemesterDayOverride?) {
    var editing by rememberSaveable { mutableStateOf(false) }
    ActionRow(action = { TextButton(onClick = { editing = true }) { Text("Change day type") } }) {
        Text(semester.name, style = MaterialTheme.typography.bodySmall)
        Text(current?.displayName() ?: "Regular timetable", style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary)
    }
    if (!editing) return
    val submission = rememberSubmission()
    var kind by rememberSaveable { mutableStateOf(current?.kind) }
    var weekday by rememberSaveable { mutableStateOf(if (kind == SemesterDayKind.SPECIAL_WORKING) current?.followWeekday else date.dayOfWeek) }
    var label by rememberSaveable { mutableStateOf(current?.label.orEmpty()) }
    val close = { editing = false }
    EditorDialog("Change day type", submission, close, onSave = {
        submission.save("Could not update this day.", close) {
            val change = kind?.let { selected ->
                SemesterDayOverride(semester.id, date, selected, weekday.takeIf { selected == SemesterDayKind.SPECIAL_WORKING },
                    label.trim().ifEmpty { null })
            }
            model.setDayOverride(semester.id, date, change)
        }
    }) {
        Text(date.dayLabel())
        val options = listOf(null to "Regular timetable", SemesterDayKind.HOLIDAY to "Holiday",
            SemesterDayKind.EXAM to "Exam", SemesterDayKind.SPECIAL_WORKING to "Special working day")
        Column(Modifier.selectableGroup()) {
            options.filter { it.first != SemesterDayKind.SPECIAL_WORKING || date <= semester.lastInstructionalDate }
                .forEach { (value, title) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(kind == value, !submission.saving, Role.RadioButton) { kind = value },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadioButton(kind == value, onClick = null)
                        Text(title)
                    }
                }
        }
        if (kind == SemesterDayKind.SPECIAL_WORKING) {
            ChoiceMenu(weekday?.let { "Follow ${it.label()}" } ?: "One-off periods only",
                DayOfWeek.entries + listOf(null), { it?.label() ?: "One-off periods only" }) { weekday = it }
        }
        if (kind != null) FormField("Label (optional)", label, { label = it }, !submission.saving)
        Text("Applies to this date only. Holidays and exams hide weekly classes. Saved periods stay in your history.")
    }
}
