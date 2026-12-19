package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.scheduling.DatedClass
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun AttendanceStatus?.attendanceLabel(): String = when (this) {
    AttendanceStatus.PRESENT -> "Present"
    AttendanceStatus.ABSENT -> "Absent"
    AttendanceStatus.UNVERIFIED -> "Unverified"
    AttendanceStatus.CANCELLED -> "Cancelled"
    null -> "Unmarked"
}

internal fun LocalDate.dayLabel(): String = format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault()))

@Composable
internal fun DatedClassCard(
    row: DatedClass,
    subjectName: String,
    currentLabel: String = row.attendance?.status.attendanceLabel(),
    content: @Composable ColumnScope.() -> Unit = {},
) {
    SectionCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.item),
            verticalAlignment = Alignment.CenterVertically) {
            Text(subjectName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            AttendanceStateLabel(row.attendance?.status, currentLabel)
        }
        val room = row.session.roomNumber?.let { " · Room $it" }.orEmpty()
        Text("${row.session.startTime}–${row.session.endTime}$room", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable internal fun AttendanceStateLabel(status: AttendanceStatus?, label: String = status.attendanceLabel()) {
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when (status) {
        AttendanceStatus.PRESENT -> colors.primaryContainer to colors.onPrimaryContainer
        AttendanceStatus.ABSENT -> colors.errorContainer to colors.onErrorContainer
        AttendanceStatus.UNVERIFIED -> colors.tertiaryContainer to colors.onTertiaryContainer
        AttendanceStatus.CANCELLED, null -> colors.surfaceVariant to colors.onSurfaceVariant
    }
    StatusPill(label, background, foreground)
}
