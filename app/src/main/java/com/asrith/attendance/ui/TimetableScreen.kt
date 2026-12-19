package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.model.TimetablePeriod
import com.asrith.attendance.domain.model.TimetablePeriodRevision
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun TimetableScreen(model: ManagementViewModel) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var semesterEditor by rememberSaveable { mutableStateOf<String?>(null) }
    Screen {
        val now by model.now.collectAsStateWithLifecycle()
        Observe(model.semesters, "Could not load semesters.") { semesters ->
            val semester = semesters.find { it.id.toString() == selectedId } ?: semesters.displayedSemester(now)
            if (semester == null) {
                SectionCard {
                    SectionHeading("Start with your semester", "Set your dates and time zone. Then add a subject and its weekly class times.")
                    Button(onClick = { semesterEditor = "new" }) { Text("Add semester") }
                }
            } else {
                SectionCard {
                    ChoiceMenu("Semester: ${semester.name}", semesters, Semester::name) { selectedId = it.id.toString() }
                    Text("${semester.startDate} to ${semester.endDate}", style = MaterialTheme.typography.titleSmall)
                    Text("Classes through ${semester.lastInstructionalDate} · ${semester.zoneId.id}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.item)) {
                        TextButton(onClick = { semesterEditor = semester.id.toString() }) { Text("Edit semester") }
                        TextButton(onClick = { semesterEditor = "new" }) { Text("Add semester") }
                    }
                }
                key(semester.id) { SemesterPeriods(model, semester) }
            }
            semesterEditor?.let { selected ->
                val existing = semesters.find { it.id.toString() == selected }
                if (selected == "new" || existing != null) {
                    key(selected) {
                        SemesterEditor(model, existing, onClose = { semesterEditor = null }) { saved ->
                            selectedId = saved.toString()
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SemesterEditor(
    model: ManagementViewModel,
    semester: Semester?,
    onClose: () -> Unit,
    onSaved: (UUID) -> Unit,
) {
    val existingZone = semester?.zoneId ?: ZoneId.systemDefault()
    val id = rememberSaveable { semester?.id?.toString() ?: UUID.randomUUID().toString() }
    var name by rememberSaveable { mutableStateOf(semester?.name.orEmpty()) }
    var start by rememberSaveable { mutableStateOf((semester?.startDate ?: model.today(existingZone)).toString()) }
    var last by rememberSaveable { mutableStateOf(semester?.lastInstructionalDate?.toString().orEmpty()) }
    var end by rememberSaveable { mutableStateOf(semester?.endDate?.toString().orEmpty()) }
    var zone by rememberSaveable { mutableStateOf(existingZone.id) }
    val submission = rememberSubmission()
    EditorDialog(if (semester == null) "Add semester" else "Edit semester", submission, onClose,
        onSave = {
            submission.save("Could not save this semester.", { onSaved(UUID.fromString(id)); onClose() }) {
                val zoneId = runCatching { ZoneId.of(zone.trim()) }.getOrElse {
                    throw IllegalArgumentException("Enter a time zone such as Asia/Kolkata or UTC.")
                }
                model.saveSemester(Semester(
                    UUID.fromString(id), name.trim(), parseDate(start, "start date"),
                    parseDate(last, "last instructional date"), parseDate(end, "end date"), zoneId,
                ))
            }
        },
    ) {
        Text("Use YYYY-MM-DD for dates. The time zone locks after the first class session is saved.")
        FormField("Semester name", name, { name = it }, !submission.saving)
        FormField("Start date", start, { start = it }, !submission.saving)
        FormField("Last instructional date", last, { last = it }, !submission.saving)
        FormField("End date", end, { end = it }, !submission.saving)
        FormField("Time zone", zone, { zone = it }, !submission.saving)
    }
}

private data class PeriodSelection(val period: TimetablePeriod, val revision: TimetablePeriodRevision)

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun SemesterPeriods(model: ManagementViewModel, semester: Semester) {
    val periods = remember(model, semester.id) { model.periods(semester.id) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PeriodSelection?>(null) }
    var ending by remember { mutableStateOf<PeriodSelection?>(null) }
    val today = model.today(semester.zoneId)
    Observe(model.subjects, "Could not load subjects for timetable setup.") { subjects ->
        val active = subjects.filter(Subject::isActive)
        var addingSubject by rememberSaveable { mutableStateOf(false) }
        if (active.isEmpty()) {
            SectionHeading("Weekly periods", "Add a subject to start scheduling classes.")
            Button(onClick = { addingSubject = true }) { Text("Add subject") }
        } else {
            ActionRow(action = { Button(onClick = { adding = true }) { Text("Add period") } }) {
                SectionHeading("Weekly periods")
            }
        }
        if (addingSubject) SubjectEditor(null, model) { addingSubject = false }
        if (adding) PeriodEditor(model, semester, active, existing = null, onClose = { adding = false })
        editing?.let { PeriodEditor(model, semester, subjects, it, onClose = { editing = null }) }
        ending?.let { EndPeriodEditor(model, semester, it, onClose = { ending = null }) }

        Observe(periods, "Could not load timetable periods.") { plans ->
            val revisions = plans.flatMap { plan -> plan.revisions.map { PeriodSelection(plan.period, it) } }
                .sortedWith(compareBy({ it.revision.weekday }, { it.revision.startTime }, { it.revision.effectiveFrom }))
            if (revisions.isEmpty() && active.isNotEmpty()) {
                Text("No weekly periods yet. Add a recurring class here or use Calendar for a one-off class.")
            }
            val names = subjects.associate { it.id to it.name }
            revisions.groupBy { it.revision.weekday }.forEach { (weekday, entries) ->
                SectionCard {
                    Text(weekday.label(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    entries.forEachIndexed { index, entry ->
                        val revision = entry.revision
                        key(entry.period.id, revision.effectiveFrom) {
                            if (index > 0) HorizontalDivider()
                            val last = revision.effectiveUntilExclusive.minusDays(1)
                            Text(names[entry.period.subjectId] ?: "Unknown subject", style = MaterialTheme.typography.titleMedium)
                            Text("${revision.startTime}–${revision.endTime}" + (revision.roomNumber?.let { " · Room $it" } ?: ""),
                                style = MaterialTheme.typography.bodyMedium)
                            Text("${revision.effectiveFrom} to $last", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (last > today) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.item)) {
                                    if (maxOf(today.plusDays(1), revision.effectiveFrom.plusDays(1)) <= last) {
                                        TextButton(onClick = { editing = entry }) { Text("Edit future dates") }
                                    }
                                    TextButton(onClick = { ending = entry }) { Text("End coverage") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PeriodEditor(
    model: ManagementViewModel,
    semester: Semester,
    subjects: List<Subject>,
    existing: PeriodSelection?,
    onClose: () -> Unit,
) {
    val previous = existing?.revision
    val today = model.today(semester.zoneId)
    val firstDate = if (previous == null) {
        today.coerceIn(semester.startDate, semester.lastInstructionalDate)
    } else {
        maxOf(today.plusDays(1), previous.effectiveFrom.plusDays(1))
    }
    val id = rememberSaveable { existing?.period?.id?.toString() ?: UUID.randomUUID().toString() }
    var subjectId by rememberSaveable { mutableStateOf(existing?.period?.subjectId?.toString()) }
    var weekday by rememberSaveable { mutableStateOf(previous?.weekday?.name ?: firstDate.dayOfWeek.name) }
    var start by rememberSaveable { mutableStateOf(previous?.startTime?.toString().orEmpty()) }
    var end by rememberSaveable { mutableStateOf(previous?.endTime?.toString().orEmpty()) }
    var room by rememberSaveable { mutableStateOf(previous?.roomNumber.orEmpty()) }
    var from by rememberSaveable { mutableStateOf(firstDate.toString()) }
    var through by rememberSaveable {
        mutableStateOf((previous?.effectiveUntilExclusive?.minusDays(1) ?: semester.lastInstructionalDate).toString())
    }
    val submission = rememberSubmission()
    EditorDialog(if (existing == null) "Add period" else "Edit future dates", submission, onClose,
        onSave = {
            submission.save("Could not save this period.", onClose) {
                val periodId = UUID.fromString(id)
                val revision = TimetablePeriodRevision(
                    periodId, parseDate(from, "effective start"), parseDate(through, "last effective date").plusDays(1),
                    DayOfWeek.valueOf(weekday), parseTime(start, "start time"), parseTime(end, "end time"),
                    room.trim().ifBlank { null },
                )
                if (existing == null) {
                    val selected = requireNotNull(subjectId) { "Choose a subject." }
                    model.createPeriod(TimetablePeriod(periodId, semester.id, UUID.fromString(selected)), revision)
                } else {
                    require(previous != null && revision.effectiveFrom > previous.effectiveFrom &&
                        revision.effectiveFrom < previous.effectiveUntilExclusive) {
                        "Choose an effective start within this revision, after its first date."
                    }
                    model.revisePeriod(revision)
                }
            }
        },
    ) {
        val selectedSubject = subjects.find { it.id.toString() == subjectId }
        if (existing == null) {
            ChoiceMenu(selectedSubject?.name ?: "Choose subject", subjects, Subject::name) { subjectId = it.id.toString() }
        } else {
            Text(selectedSubject?.name ?: "Unknown subject", style = MaterialTheme.typography.titleMedium)
            Text("To change the subject, end this coverage and add a period with the new subject.")
        }
        ChoiceMenu("Weekday: ${DayOfWeek.valueOf(weekday).label()}", DayOfWeek.entries, DayOfWeek::label) { weekday = it.name }
        Text("Times use HH:MM (24-hour). Dates use YYYY-MM-DD.", style = MaterialTheme.typography.bodySmall)
        FormField("Start time", start, { start = it }, !submission.saving)
        FormField("End time", end, { end = it }, !submission.saving)
        FormField("Room (optional)", room, { room = it }, !submission.saving)
        FormField("Effective from", from, { from = it }, !submission.saving)
        FormField("Effective through (inclusive)", through, { through = it }, !submission.saving)
    }
}

@Composable
private fun EndPeriodEditor(model: ManagementViewModel, semester: Semester, selected: PeriodSelection, onClose: () -> Unit) {
    var from by rememberSaveable {
        mutableStateOf(maxOf(model.today(semester.zoneId).plusDays(1), selected.revision.effectiveFrom).toString())
    }
    val submission = rememberSubmission()
    EditorDialog("End period coverage", submission, onClose, onSave = {
        submission.save("Could not end this period’s coverage.", onClose) {
            val day = parseDate(from, "first date without this period")
            require(day >= selected.revision.effectiveFrom && day < selected.revision.effectiveUntilExclusive) {
                "Choose a date within this revision’s coverage."
            }
            model.endPeriod(selected.period.id, day)
        }
    }, confirmLabel = "End coverage") {
        Text("This change starts on a future date. Saved sessions and attendance stay in history.")
        FormField("First date without this period", from, { from = it }, !submission.saving)
    }
}

internal fun DayOfWeek.label() = getDisplayName(TextStyle.FULL, Locale.getDefault())
