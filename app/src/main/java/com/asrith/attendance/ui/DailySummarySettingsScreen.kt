package com.asrith.attendance.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.notifications.DailySummaryRuntime
import com.asrith.attendance.notifications.SummaryPermission
import java.time.format.DateTimeFormatter

@Composable
internal fun DailySummarySettingsScreen(runtime: DailySummaryRuntime) {
    val context = LocalContext.current
    val settings by runtime.settings.collectAsStateWithLifecycle()
    var permission by remember { mutableStateOf(runtime.notifications.permission()) }
    val refresh = { permission = runtime.notifications.permission() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    val save = rememberSubmission()
    var editingTime by rememberSaveable { mutableStateOf(false) }
    var testMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val time = settings.time.format(DateTimeFormatter.ofPattern("HH:mm"))

    Screen {
        ListItem(
            headlineContent = { Text("Daily summary") },
            supportingContent = { Text("Personal attendance and tomorrow’s timetable at $time in your semester’s timezone. Android may deliver it later.") },
            trailingContent = {
                Switch(settings.enabled, enabled = !save.saving, onCheckedChange = { enabled ->
                    save.save("Could not update daily summary.", {}) { runtime.save(settings.copy(enabled = enabled)) }
                })
            },
        )
        OutlinedButton(onClick = { editingTime = true }, enabled = !save.saving) { Text("Change summary time") }
        save.error?.let { ErrorText(it) }
        SectionHeading("Notification permission")
        Text(when (permission) {
            SummaryPermission.ALLOWED -> "Daily summary notifications are allowed."
            SummaryPermission.RUNTIME_PERMISSION, SummaryPermission.APP_DISABLED ->
                "Notifications are disabled for Attendance Assistant. Attendance and planning are still available."
            SummaryPermission.CHANNEL_DISABLED -> "Android has disabled the daily summary channel. Enable it in notification settings."
        })
        if (permission == SummaryPermission.RUNTIME_PERMISSION) {
            Button(onClick = { requestPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow notifications") }
        }
        if (permission != SummaryPermission.ALLOWED) {
            OutlinedButton(onClick = { context.startActivity(runtime.notifications.settingsIntent(permission)) }) {
                Text("Open Android notification settings")
            }
        }
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            enabled = permission == SummaryPermission.ALLOWED,
            onClick = {
                testMessage = if (runtime.notifications.postTest()) "Test notification sent." else "Android blocked the test notification."
                refresh()
            },
        ) { Text("Send test notification") }
        testMessage?.let { Text(it) }
    }
    if (editingTime) {
        var input by rememberSaveable { mutableStateOf(time) }
        val edit = rememberSubmission()
        val close = { editingTime = false }
        EditorDialog("Summary time", edit, close, onSave = {
            edit.save("Could not change the summary time.", close) {
                runtime.save(settings.copy(time = parseTime(input, "the summary time")))
            }
        }) {
            FormField("Time (24-hour HH:mm)", input, { input = it }, !edit.saving)
            Text("This time uses the semester’s timezone.")
        }
    }
}
