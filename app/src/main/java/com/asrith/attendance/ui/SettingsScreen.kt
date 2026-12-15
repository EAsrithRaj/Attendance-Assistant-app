package com.asrith.attendance.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.gps.GpsRuntime
import com.asrith.attendance.notifications.DailySummaryRuntime
import kotlinx.coroutines.flow.catch

@Composable
internal fun SettingsScreen(
    model: ManagementViewModel,
    demo: DemoDataStore?,
    gps: GpsRuntime?,
    summary: DailySummaryRuntime?,
    onTimetable: () -> Unit,
    onGps: (() -> Unit)?,
    onImportTimetable: (() -> Unit)?,
    onDailySummary: (() -> Unit)?,
    onBackup: (() -> Unit)?,
) {
    val demoState = demo?.state?.collectAsStateWithLifecycle()?.value
    val gpsConfig = gps?.settings?.state?.collectAsStateWithLifecycle()?.value
    val notificationConfig = summary?.settings?.collectAsStateWithLifecycle()?.value
    val now by model.now.collectAsStateWithLifecycle()
    val semesterStream = remember(model) { model.semesters.catch { emit(emptyList()) } }
    val semesters by semesterStream.collectAsStateWithLifecycle(initialValue = emptyList())
    val semester = semesters.displayedSemester(now)
    val colors = MaterialTheme.colorScheme
    Screen {
        Text(if (demoState?.workspace == null) "Personal preferences" else "Demo preferences", style = MaterialTheme.typography.titleLarge)
        StatusPill("Overall target · 75%", colors.primaryContainer, colors.onPrimaryContainer)
        SettingsGroup("Timetable") {
            SettingsLink(Icons.Filled.DateRange, "Open timetable setup",
                semester?.let { "${it.name} · Weekly periods and revisions" } ?: "Set semester dates and add weekly periods", onTimetable)
            if (onImportTimetable != null) {
                HorizontalDivider()
                SettingsLink(Icons.Filled.DateRange, "Import timetable", "Review periods extracted from a photo or screenshot", onImportTimetable)
            }
        }
        if (onGps != null || onDailySummary != null) {
            SettingsGroup("Automation and alerts") {
                if (onGps != null) {
                    val campus = gpsConfig?.let {
                        if (it.centre == null) "Campus location needed"
                        else "${it.radiusMetres} m radius · Automatic checks ${if (it.enabled) "on" else "off"}"
                    }
                    SettingsLink(Icons.Filled.LocationOn, "GPS verification", campus, onGps)
                }
                if (onGps != null && onDailySummary != null) HorizontalDivider()
                if (onDailySummary != null) {
                    val detail = notificationConfig?.let { if (it.enabled) "${it.time} · Semester time" else "Off" }
                    SettingsLink(Icons.Filled.Notifications, "Daily summary notifications", detail, onDailySummary)
                }
            }
        }
        if (onBackup != null) {
            SettingsGroup("Data and backup") {
                SettingsLink(Icons.Filled.Lock, "Backup and restore", "Password-encrypted workspace file", onBackup)
            }
        }
        if (demo != null) DemoSettings(demo)
        Text("Your timetable and attendance are stored on this device.", style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant)
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            color = MaterialTheme.colorScheme.surface,
        ) { Column(content = content) }
    }
}

@Composable
private fun SettingsLink(icon: ImageVector, title: String, detail: String?, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    ListItem(
        modifier = Modifier.clickable(role = Role.Button, onClick = open),
        headlineContent = { Text(title, style = MaterialTheme.typography.titleSmall) },
        supportingContent = detail?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
        leadingContent = {
            Surface(shape = MaterialTheme.shapes.small, color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
                Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
        },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
