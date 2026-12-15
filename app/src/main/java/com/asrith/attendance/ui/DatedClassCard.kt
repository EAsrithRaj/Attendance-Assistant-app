package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
        Text(subjectName, style = MaterialTheme.typography.titleMedium)
        val room = row.session.roomNumber?.let { " · Room $it" }.orEmpty()
        Text("${row.session.startTime}–${row.session.endTime}$room", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        AttendanceStateLabel(row.attendance?.status, currentLabel)
        content()
    }
}

@Composable private fun AttendanceStateLabel(status: AttendanceStatus?, label: String) {
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when (status) {
        AttendanceStatus.PRESENT -> colors.primaryContainer to colors.onPrimaryContainer
        AttendanceStatus.ABSENT -> colors.errorContainer to colors.onErrorContainer
        AttendanceStatus.UNVERIFIED -> colors.tertiaryContainer to colors.onTertiaryContainer
        AttendanceStatus.CANCELLED, null -> colors.surfaceVariant to colors.onSurfaceVariant
    }
    StatusPill(label, background, foreground)
}
