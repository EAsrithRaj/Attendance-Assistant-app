package com.asrith.attendance.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.asrith.attendance.data.backup.BackupPreview
import com.asrith.attendance.data.backup.WorkspaceBackup
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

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
        } else secret.fill('\u0000')
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            restoreFile = uri
            password = ""
            feedback = null
        }
    }
    Screen {
        SectionHeading("Personal workspace", "Save or restore a password-encrypted file using Android’s file picker.")
        Text("Backups include attendance and correction history, timetable and coverage, college location and GPS settings, and daily summary preferences.")
        Text("Keep your password somewhere safe. Android permissions and demo data are separate.")
        Button(onClick = {
            feedback = null
            password = ""
            repeated = ""
            choosingExport = true
        }, enabled = !submission.saving) { Text("Create backup") }
        OutlinedButton(onClick = { open.launch(arrayOf("*/*")) }, enabled = !submission.saving) { Text("Choose backup to restore") }
        feedback?.let { Text(it) }
        submission.error?.let { ErrorText(it) }
        if (submission.saving) Text("Working with the backup…")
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
    preview?.let { reviewed ->
        EditorDialog("Replace personal workspace?", submission, onClose = {
            submission.save("Could not discard the preview.", { preview = null }) { backup.discard(reviewed) }
        }, onSave = {
            submission.save("Could not replace the workspace. Check available storage and try again.", { preview = null }) {
                backup.restore(reviewed)
            }
        }, confirmLabel = "Replace personal data") {
            val date = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
            Text("Backup from ${date.format(reviewed.createdAt)} • Room schema ${reviewed.schemaVersion}")
            for ((table, label) in previewFields) Text("$label · ${reviewed.counts[table] ?: 0}")
            Text("Restoring replaces your current personal data and settings. Create a backup of the current workspace first if you want to keep it.")
            Text("Android permissions will follow this device’s settings.")
        }
    }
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
