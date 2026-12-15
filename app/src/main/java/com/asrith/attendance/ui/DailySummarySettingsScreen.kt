package com.asrith.attendance.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
        SectionCard {
            ListItem(
                headlineContent = { Text("Daily attendance summary", style = MaterialTheme.typography.titleMedium) },
                supportingContent = { Text("An evening recap of today’s attendance and tomorrow’s leave outlook.") },
                trailingContent = {
                    Switch(settings.enabled, enabled = !save.saving, onCheckedChange = { enabled ->
                        save.save("Could not update daily summary.", {}) { runtime.save(settings.copy(enabled = enabled)) }
                    }, modifier = Modifier.semantics { contentDescription = "Daily attendance summary" })
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            HorizontalDivider()
            Metric("Delivery time · Semester time zone", time)
            OutlinedButton(onClick = { editingTime = true }, enabled = !save.saving) { Text("Change summary time") }
            save.error?.let { ErrorText(it) }
        }
        SectionCard {
            SectionHeading("Android readiness")
            Text("App notification permission", style = MaterialTheme.typography.titleSmall)
            Text(when (permission) {
                SummaryPermission.ALLOWED, SummaryPermission.CHANNEL_DISABLED -> "Allowed by Android"
                SummaryPermission.RUNTIME_PERMISSION, SummaryPermission.APP_DISABLED -> "Blocked by Android"
            })
            if (permission == SummaryPermission.RUNTIME_PERMISSION) {
                Button(onClick = { requestPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow notifications") }
            }
            HorizontalDivider()
            Text("Daily summary channel", style = MaterialTheme.typography.titleSmall)
            Text(when (permission) {
                SummaryPermission.ALLOWED -> "Enabled"
                SummaryPermission.CHANNEL_DISABLED -> "Disabled in system settings"
                else -> "Allow app notifications to check this channel."
            })
            val channelSettings = permission == SummaryPermission.ALLOWED || permission == SummaryPermission.CHANNEL_DISABLED
            OutlinedButton(onClick = {
                val target = if (channelSettings) SummaryPermission.CHANNEL_DISABLED else permission
                context.startActivity(runtime.notifications.settingsIntent(target))
            }) { Text("Open Android notification settings") }
        }
        SectionCard {
            SectionHeading("Test notification", "Sends a separate alert now. Android may deliver scheduled summaries later than the selected time.")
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
