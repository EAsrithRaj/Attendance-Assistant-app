package com.asrith.attendance.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.asrith.attendance.MainActivity
import com.asrith.attendance.R
import com.asrith.attendance.domain.attendance.DailyAttendanceSummary
import com.asrith.attendance.domain.attendance.LeaveConfidence
import com.asrith.attendance.domain.attendance.LeaveRecommendation
import java.text.NumberFormat
import java.util.UUID

internal enum class SummaryPermission { ALLOWED, RUNTIME_PERMISSION, APP_DISABLED, CHANNEL_DISABLED }

internal class DailySummaryNotifications(private val context: Context) {
    private val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))

    fun permission(): SummaryPermission {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return SummaryPermission.RUNTIME_PERMISSION
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return SummaryPermission.APP_DISABLED
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Daily attendance summary", NotificationManager.IMPORTANCE_DEFAULT))
        return if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            SummaryPermission.CHANNEL_DISABLED
        } else SummaryPermission.ALLOWED
    }

    fun settingsIntent(permission: SummaryPermission): Intent =
        (if (permission == SummaryPermission.CHANNEL_DISABLED) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
        } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    fun postDaily(semesterId: UUID, summary: DailyAttendanceSummary, subjects: Map<UUID, String>): Boolean =
        post(DAILY_ID, "Attendance summary · ${summary.date}", summaryText(summary, subjects),
            plannerSemester = semesterId.takeIf { summary.tomorrow != null })

    fun postTest(): Boolean = post(TEST_ID, "Attendance summary test", "Daily attendance summary notifications are enabled on this device.")

    @SuppressLint("MissingPermission") // Check both the runtime permission and Android notification settings.
    private fun post(id: Int, title: String, body: String, plannerSemester: UUID? = null): Boolean {
        if (permission() != SummaryPermission.ALLOWED) return false
        val intent = Intent(context, MainActivity::class.java).setAction(OPEN_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_daily_summary)
            .setContentTitle(title)
            .setContentText(body.substringBefore('\n'))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        if (plannerSemester != null) {
            val plan = Intent(intent).setAction(OPEN_PLANNER).putExtra(SEMESTER_EXTRA, plannerSemester.toString())
            val openPlanner = PendingIntent.getActivity(context, id, plan,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            notification.addAction(0, "Plan attendance", openPlanner)
        }
        return try {
            NotificationManagerCompat.from(context).notify(id, notification.build())
            true
        } catch (_: SecurityException) {
            false
        }
    }

    companion object {
        const val OPEN_HOME = "com.asrith.attendance.OPEN_SUMMARY_HOME"
        const val OPEN_PLANNER = "com.asrith.attendance.OPEN_SUMMARY_PLANNER"
        const val SEMESTER_EXTRA = "summary_semester"
        internal const val CHANNEL = "daily_attendance_summary"
        internal const val DAILY_ID = 7301
        internal const val TEST_ID = 7302
    }
}

internal fun summaryText(summary: DailyAttendanceSummary, subjects: Map<UUID, String>): String {
    val format = NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }
    fun percent(value: Double?) = value?.let { format.format(it / 100) } ?: "unavailable"
    fun describe(leave: LeaveRecommendation): String {
        val label = when {
            !summary.tomorrowCovered -> when (leave.confidence) {
                LeaveConfidence.INSUFFICIENT_DATA -> "Conditional (timetable coverage unconfirmed, insufficient attendance data)"
                LeaveConfidence.BELOW_TARGET -> "Conditional (timetable coverage unconfirmed, projects below 75%)"
                else -> "Conditional (timetable coverage unconfirmed)"
            }
            else -> when (leave.confidence) {
                LeaveConfidence.SAFE -> "Safe"
                LeaveConfidence.CONDITIONAL -> "Conditional"
                LeaveConfidence.BELOW_TARGET -> "Below 75%"
                LeaveConfidence.INSUFFICIENT_DATA -> "Insufficient data"
            }
        }
        val result = leave.result ?: return label
        val totals = result.projected
        val drops = result.selectedTimeline.firstDropBelowTarget != null || result.conservativeTimeline.firstDropBelowTarget != null
        return "$label · ${percent(totals.percentage)} projected (${totals.present}/${totals.conducted})" +
            if (drops) " · Interim drop below 75%" else ""
    }
    val today = summary.completed
    val leave = summary.recommendation
    return buildString {
        appendLine("${today.present} attended · ${today.absent} absent · ${today.unverified} unverified")
        appendLine("${today.unmarked + summary.expectedUnmarked} unmarked · ${summary.cancelled} cancelled · ${summary.unfinished} unfinished")
        if (summary.invalidPeriods > 0) appendLine("${summary.invalidPeriods} unresolved with invalid session times")
        appendLine("Overall confirmed ${percent(summary.overall.percentage)} (${summary.overall.present}/${summary.overall.conducted})")
        summary.absenceBudget?.let { appendLine("Absence budget from confirmed results · $it scheduled periods") }
        appendLine("Tomorrow · ${leave.date}")
        if (leave.eligiblePeriods > 0) {
            val scope = if (leave.unavailablePeriods > 0) "Miss eligible periods" else "Miss whole day"
            appendLine("$scope · ${describe(leave.wholeDay)}")
            leave.subset?.let { appendLine("Miss ${it.hypotheticalAbsences.size} selected · ${describe(it)}") }
            if (leave.unavailablePeriods > 0) appendLine("${leave.unavailablePeriods} unavailable for planning")
        } else if (summary.tomorrow != null) {
            appendLine(if (summary.tomorrowCovered) "No periods available to plan" else "Conditional · timetable coverage unconfirmed")
        }
        val periods = summary.tomorrow?.periods.orEmpty().sortedBy { it.startsAt }
        if (periods.isEmpty()) appendLine("No classes in the saved timetable")
        periods.forEach { period ->
            appendLine("${period.startTime}–${period.endTime} ${subjects[period.subjectId] ?: "Class"}" +
                (period.room?.let { " · $it" } ?: ""))
        }
        summary.tomorrow?.let { day ->
            if (day.cancelledCount > 0) appendLine("${day.cancelledCount} cancelled")
            if (day.invalidPeriods.isNotEmpty()) appendLine("${day.invalidPeriods.size} periods need timetable review")
        }
    }.trimEnd()
}
