package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.domain.attendance.AttendanceProjection
import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.Subject
import java.util.UUID
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

@Composable internal fun SubjectsScreen(model: ManagementViewModel) {
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var deactivation by rememberSaveable { mutableStateOf<String?>(null) }
    Screen {
        Button(onClick = { editor = "new" }, modifier = Modifier.align(Alignment.End)) { Text("Add subject") }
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
                        SubjectCards(subjects, emptyMap(), { editor = it.toString() }, { deactivation = it.toString() })
                    }
                    is Load.Ready -> {
                        loaded.value?.let { report ->
                            SectionCard(color = MaterialTheme.colorScheme.surfaceContainer) {
                                Text("Overall attendance", style = MaterialTheme.typography.titleMedium)
                                Text(report.semesterName, style = MaterialTheme.typography.bodySmall)
                                SubjectAttendance(report.summary.overall)
                            }
                        }
                        SubjectCards(subjects, loaded.value?.summary?.bySubject.orEmpty(),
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
    attendance: Map<UUID, AttendanceCounts>,
    edit: (UUID) -> Unit,
    deactivate: (UUID) -> Unit,
) {
    subjects.sortedByDescending(Subject::isActive).forEach { subject ->
        key(subject.id) {
            SectionCard {
                Text(subject.name, style = MaterialTheme.typography.titleMedium)
                listOfNotNull(subject.code, "Inactive".takeUnless { subject.isActive }).joinToString(" · ")
                    .takeIf(String::isNotEmpty)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                attendance[subject.id]?.let { SubjectAttendance(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { edit(subject.id) },
                        modifier = Modifier.semantics { contentDescription = "Edit ${subject.name}" }) { Text("Edit") }
                    if (subject.isActive) {
                        TextButton(onClick = { deactivate(subject.id) },
                            modifier = Modifier.semantics { contentDescription = "Deactivate ${subject.name}" }) { Text("Deactivate") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubjectAttendance(counts: AttendanceCounts) {
    val result = AttendanceProjection(counts.present.toLong(), counts.absent.toLong())
    val ratio = result.formattedAttendance()
    Text(ratio?.let { "$it confirmed" } ?: "No confirmed attendance", style = MaterialTheme.typography.headlineSmall)
    Text("${counts.present} attended · ${counts.absent} absent · ${counts.unverified} unverified",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun SubjectEditor(subject: Subject?, model: ManagementViewModel, onClose: () -> Unit) {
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
        OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), enabled = !submission.saving)
        OutlinedTextField(code, { code = it }, label = { Text("Code (optional)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), enabled = !submission.saving)
    }
}
