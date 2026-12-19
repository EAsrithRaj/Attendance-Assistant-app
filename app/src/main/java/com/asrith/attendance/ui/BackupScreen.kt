package com.asrith.attendance.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.asrith.attendance.data.backup.BackupPreview
import com.asrith.attendance.data.backup.WorkspaceBackup
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackupScreen(backup: WorkspaceBackup) {
    val resolver = LocalContext.current.contentResolver
    val submission = rememberSubmission()
    var choosingExport by remember { mutableStateOf(false) }
    var restoreFile by remember { mutableStateOf<Uri?>(null) }
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<BackupPreview?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var confirmingRestore by remember { mutableStateOf(false) }
    val latestPreview by rememberUpdatedState(preview)
    LaunchedEffect(backup) {
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) {
                // Leaving an inline preview also releases the private staged workspace.
                latestPreview?.let { staged -> runCatching { backup.discard(staged) } }
            }
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val secret = password.toCharArray()
        password = ""
        repeated = ""
        if (uri != null && secret.isNotEmpty()) {
            submission.save("Could not write the backup. Check available storage and try again.", { feedback = "Encrypted backup saved." }) {
                try {
                    backup.export({ resolver.openOutputStream(uri, "wt") ?: throw IOException() }, secret)
                } finally {
                    secret.fill('\u0000')
                }
            }
        } else {
            secret.fill('\u0000')
            feedback = if (uri == null) "Backup cancelled." else "Choose a new destination and enter your password again."
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            restoreFile = uri
            password = ""
            feedback = null
        }
    }
    Screen {
        SectionHeading("Personal workspace", "Includes your timetable, attendance, campus settings and daily summaries. Android permissions stay on this device.")
        SectionCard {
            Text("Create encrypted backup", style = MaterialTheme.typography.titleMedium)
            Text("Keep the password somewhere safe. You’ll need it to restore your data.")
            Button(onClick = {
                feedback = null
                password = ""
                repeated = ""
                choosingExport = true
            }, enabled = !submission.saving && preview == null) { Text("Create backup") }
        }
        SectionCard {
            Text("Restore from file", style = MaterialTheme.typography.titleMedium)
            if (preview == null) Text("Review the date and records before replacing your data.", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { open.launch(arrayOf("*/*")) }, enabled = !submission.saving && preview == null) {
                Text("Choose backup to restore")
            }
            preview?.let { reviewed ->
                StatusPill("Validated backup", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                Text(backupDateLabel(reviewed))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Metric("Timetable periods", reviewed.count("timetable_periods"))
                    Metric("Attendance results", reviewed.count("attendance_records"))
                    Metric("GPS attempts", reviewed.count("gps_verification_attempts"))
                }
                Text("Restoring replaces your current personal data and settings.", color = MaterialTheme.colorScheme.error)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        submission.save("Could not discard the preview.", { preview = null }) { backup.discard(reviewed) }
                    }, enabled = !submission.saving) { Text("Discard preview") }
                    Button(onClick = { confirmingRestore = true }, enabled = !submission.saving) { Text("Review replacement") }
                }
            }
        }
        feedback?.let { Text(it) }
        submission.error?.let { ErrorText(it) }
        if (submission.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (choosingExport) {
        EditorDialog("Protect the backup", submission, onClose = {
            choosingExport = false
            password = ""
            repeated = ""
        }, onSave = {
            choosingExport = false
            create.launch("attendance-${LocalDate.now()}.aabk")
        }, confirmLabel = "Choose destination", canConfirm = password.length >= 8 && password == repeated) {
            Text("Use at least 8 characters. The password is needed to restore this backup.")
            PasswordField("Backup password", password) { password = it }
            PasswordField("Confirm password", repeated) { repeated = it }
            if (repeated.isNotEmpty() && repeated != password) ErrorText("Passwords do not match.")
        }
    }
    restoreFile?.let { uri ->
        EditorDialog("Unlock backup", submission, onClose = {
            restoreFile = null
            password = ""
        }, onSave = {
            val secret = password.toCharArray()
            password = ""
            restoreFile = null
            submission.save("Could not read the backup.", {}) {
                try {
                    preview = backup.prepare({ resolver.openInputStream(uri) ?: throw IOException() }, secret)
                } finally {
                    secret.fill('\u0000')
                }
            }
        }, confirmLabel = "Validate and preview", canConfirm = password.length >= 8) {
            PasswordField("Backup password", password) { password = it }
        }
    }
    preview?.takeIf { confirmingRestore }?.let { reviewed ->
        EditorDialog("Replace personal workspace?", submission, onClose = { confirmingRestore = false }, onSave = {
            submission.save("Could not replace the workspace. Check available storage and try again.", {
                confirmingRestore = false
                preview = null
            }) {
                backup.restore(reviewed)
            }
        }, confirmLabel = "Replace personal data") {
            Text(backupDateLabel(reviewed))
            for ((table, label) in previewFields) Text("$label · ${reviewed.count(table)}")
            Text("Restoring replaces your current personal data and settings. Create a backup of the current workspace first if you want to keep it.")
            Text("Android permissions will follow this device’s settings.")
        }
    }
}

private fun BackupPreview.count(table: String) = (counts[table] ?: 0).toString()

private fun backupDateLabel(backup: BackupPreview): String {
    val date = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
    return "Backup from ${date.format(backup.createdAt)} · Room schema ${backup.schemaVersion}"
}

@Composable
private fun PasswordField(label: String, value: String, change: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 256) change(it) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = PasswordVisualTransformation(),
    )
}

private val previewFields = listOf(
    "subjects" to "Subjects",
    "semesters" to "Semesters",
    "timetable_periods" to "Timetable periods",
    "timetable_period_revisions" to "Timetable revisions",
    "semester_day_overrides" to "Date overrides",
    "class_sessions" to "Dated periods",
    "attendance_records" to "Attendance results",
    "attendance_revisions" to "Attendance corrections",
    "gps_verification_attempts" to "GPS attempts",
)
