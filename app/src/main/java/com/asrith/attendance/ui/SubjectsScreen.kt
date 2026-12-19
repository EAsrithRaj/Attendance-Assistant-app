package com.asrith.attendance.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.domain.attendance.AttendanceProjection
import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.Subject
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

@Composable internal fun SubjectsScreen(model: ManagementViewModel, records: (UUID) -> Unit) {
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var deactivation by rememberSaveable { mutableStateOf<String?>(null) }
    Screen {
        ActionRow(action = { Button(onClick = { editor = "new" }) { Text("Add subject") } }) {
            SectionHeading("Your courses")
        }
        Observe(model.subjects, "Could not load subjects.") { subjects ->
            if (subjects.isEmpty()) {
                Text("Add your courses before setting up a timetable.")
            } else {
                val reports = remember(model) {
                    model.subjectAttendanceReports().map<SubjectAttendanceReport?, Load<SubjectAttendanceReport?>> { Load.Ready(it) }
                        .catch { emit(Load.Failed) }
                }
                val state by reports.collectAsStateWithLifecycle(initialValue = Load.Loading)
                when (val loaded = state) {
                    Load.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    Load.Failed -> {
                        ErrorText("Attendance totals could not be loaded.")
                        SubjectCards(subjects, null, records, { editor = it.toString() }, { deactivation = it.toString() })
                    }
                    is Load.Ready -> {
                        loaded.value?.let { report ->
                            SectionCard(color = MaterialTheme.colorScheme.surfaceContainer) {
                                Text("Overall attendance", style = MaterialTheme.typography.titleMedium)
                                Text(report.semesterName, style = MaterialTheme.typography.bodySmall)
                                SubjectAttendance(report.summary.overall)
                            }
                        }
                        SubjectCards(subjects, loaded.value?.summary?.bySubject, records,
                            { editor = it.toString() }, { deactivation = it.toString() })
                    }
                }
            }
            editor?.let { selected ->
                val subject = subjects.find { it.id.toString() == selected }
                if (selected == "new" || subject != null) {
                    key(selected) { SubjectEditor(subject, model, onClose = { editor = null }) }
                }
            }
            subjects.find { it.id.toString() == deactivation }?.let { subject ->
                key(subject.id) {
                    val submission = rememberSubmission()
                    val close = { deactivation = null }
                    EditorDialog(
                        "Deactivate ${subject.name}?", submission, close,
                        onSave = { submission.save("Could not deactivate this subject.", close) { model.deactivateSubject(subject.id) } },
                        confirmLabel = "Deactivate",
                    ) {
                        Text("Existing periods and attendance stay in your history. This subject will be unavailable for new periods.")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubjectCards(
    subjects: List<Subject>,
    attendance: Map<UUID, AttendanceCounts>?,
    records: (UUID) -> Unit,
    edit: (UUID) -> Unit,
    deactivate: (UUID) -> Unit,
) {
    subjects.groupBy { it.isActive }.toSortedMap(reverseOrder()).forEach { (active, group) ->
        if (!active) SectionHeading("Inactive subjects")
        SectionCard {
            group.forEachIndexed { index, subject ->
                key(subject.id) {
                    if (index > 0) HorizontalDivider()
                    Text(subject.name, style = MaterialTheme.typography.titleMedium)
                    listOfNotNull(subject.code, "Inactive".takeUnless { subject.isActive }).joinToString(" · ")
                        .takeIf(String::isNotEmpty)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    if (attendance != null) {
                        attendance[subject.id]?.let { SubjectAttendance(it) }
                            ?: Text("No results this semester", style = MaterialTheme.typography.bodySmall)
                    }
                    FlowRow {
                        TextButton(onClick = { records(subject.id) },
                            modifier = Modifier.semantics { contentDescription = "View records for ${subject.name}" }) { Text("View records") }
                        TextButton(onClick = { edit(subject.id) },
                            modifier = Modifier.semantics { contentDescription = "Edit ${subject.name}" }) { Text("Edit") }
                        if (active) TextButton(onClick = { deactivate(subject.id) },
                            modifier = Modifier.semantics { contentDescription = "Deactivate ${subject.name}" }) {
                            Text("Deactivate", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubjectAttendance(counts: AttendanceCounts) {
    val result = AttendanceProjection(counts.present.toLong(), counts.absent.toLong())
    Text(result.formattedAttendance()?.let { "$it confirmed" } ?: "No confirmed attendance",
        style = MaterialTheme.typography.titleSmall,
        color = when (result.meetsTarget) {
            true -> MaterialTheme.colorScheme.primary
            false -> MaterialTheme.colorScheme.error
            null -> MaterialTheme.colorScheme.onSurfaceVariant
        })
    Text("${counts.present} attended · ${counts.absent} absent · ${counts.unverified} unverified",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SubjectRecordsScreen(model: ManagementViewModel, id: UUID, onDate: (LocalDate) -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val now by model.now.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = Space.contentWidth).fillMaxWidth().padding(horizontal = Space.inset)) {
            Observe(model.subjects, "Could not load subjects.") { subjects ->
                val subject = subjects.find { it.id == id }
                if (subject == null) Text("Subject unavailable.") else {
                    Observe(model.semesters, "Could not load semesters.") { terms ->
                        val term = terms.find { it.id.toString() == selected } ?: terms.displayedSemester(now)
                        if (term == null) Text("Add a semester to start tracking classes.") else {
                            val history = remember(model, term, id) { model.subjectHistory(term, id) }
                            Observe(history, "Could not load subject records.") { rows ->
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.item),
                                    contentPadding = PaddingValues(vertical = Space.group)) {
                                    item {
                                        SectionHeading(subject.name, "Select a saved period to review its date and correct attendance.")
                                        ChoiceMenu(term.name, terms, { it.name }) { selected = it.id.toString() }
                                    }
                                    if (rows.isEmpty()) item { Text("No saved classes in this semester.") }
                                    items(rows, key = { it.session.id.toString() }) { row ->
                                        SectionCard(modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Open day") {
                                            onDate(row.session.date)
                                        }) {
                                            Text(row.session.date.dayLabel(), style = MaterialTheme.typography.titleSmall)
                                            Text("${row.session.startTime}–${row.session.endTime}", style = MaterialTheme.typography.bodyMedium)
                                            AttendanceStateLabel(row.attendance?.status)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun SubjectEditor(subject: Subject?, model: ManagementViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(subject?.name.orEmpty()) }
    var code by rememberSaveable { mutableStateOf(subject?.code.orEmpty()) }
    val id = rememberSaveable { subject?.id?.toString() ?: UUID.randomUUID().toString() }
    val submission = rememberSubmission()
    EditorDialog(if (subject == null) "Add subject" else "Edit subject", submission, onClose,
        onSave = {
            val updated = Subject(UUID.fromString(id), name.trim(), code.trim().ifBlank { null }, subject?.isActive ?: true)
            submission.save("Could not save this subject.", onClose) { model.saveSubject(updated) }
        },
    ) {
        FormField("Name", name, { name = it }, !submission.saving)
        FormField("Code (optional)", code, { code = it }, !submission.saving)
    }
}
