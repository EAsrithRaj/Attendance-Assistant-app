package com.asrith.attendance.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.data.local.entity.GpsAttemptEntity
import com.asrith.attendance.domain.attendance.GpsReason
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.scheduling.DatedClass
import com.asrith.attendance.gps.GpsRuntime
import java.time.LocalDate

@Composable
internal fun gpsAttemptsForDate(gps: GpsRuntime?, date: LocalDate): List<GpsAttemptEntity> {
    if (gps == null) return emptyList()
    val flow = remember(gps, date) { gps.attempts.observeDate(date) }
    val rows by flow.collectAsStateWithLifecycle(emptyList())
    return rows
}

@Composable
internal fun GpsSessionStatus(row: DatedClass, attempts: List<GpsAttemptEntity>) {
    val attempt = attempts.firstOrNull {
        if (it.sessionId != null) it.sessionId == row.session.id else it.plannedSessionId == row.session.id
    } ?: return
    val current = row.attendance
    val message = when (attempt.state) {
        "PENDING" -> "GPS check scheduled".takeIf { current == null }
        "RUNNING" -> "Checking campus proximity…".takeIf { current == null }
        "INSIDE" -> when {
            current?.method != VerificationMethod.GPS || current.revisionNumber != attempt.appliedRevision -> null
            current.status == AttendanceStatus.PRESENT -> "Campus proximity verified"
            else -> "Campus proximity verified · confirm attendance manually"
        }
        "UNVERIFIED" -> if (current?.method == VerificationMethod.GPS && current.revisionNumber == attempt.appliedRevision) {
            attempt.reason?.let { "GPS · ${GpsReason.valueOf(it).label}" }
        } else null
        "SKIPPED" -> if (current == null && attempt.reason == GpsReason.AMBIGUOUS_SESSION.name) GpsReason.AMBIGUOUS_SESSION.label else null
        else -> null
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}
