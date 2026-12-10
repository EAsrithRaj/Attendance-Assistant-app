package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.asrith.attendance.domain.model.Subject
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SubjectsScreen(model: ManagementViewModel) {
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var deactivation by rememberSaveable { mutableStateOf<String?>(null) }
    Screen {
        SectionHeading("Your subjects", "Choose the subjects you want to assign to timetable periods.")
        Button(onClick = { editor = "new" }) { Text("Add subject") }
        Observe(model.subjects, "Could not load subjects.") { subjects ->
            if (subjects.isEmpty()) Text("No subjects yet. Add one to start your timetable.")
            subjects.sortedByDescending(Subject::isActive).forEach { subject ->
                key(subject.id) {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        ListItem(
                            headlineContent = { Text(subject.name) },
                            supportingContent = {
                                Text(listOfNotNull(subject.code, if (subject.isActive) null else "Inactive")
                                    .joinToString(" · ").ifEmpty { "Active" })
                            },
                        )
                        FlowRow(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 4.dp)) {
                            TextButton(onClick = { editor = subject.id.toString() },
                                modifier = Modifier.semantics { contentDescription = "Edit ${subject.name}" }) { Text("Edit") }
                            if (subject.isActive) {
                                TextButton(onClick = { deactivation = subject.id.toString() },
                                    modifier = Modifier.semantics { contentDescription = "Deactivate ${subject.name}" }) { Text("Deactivate") }
                            }
                        }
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
