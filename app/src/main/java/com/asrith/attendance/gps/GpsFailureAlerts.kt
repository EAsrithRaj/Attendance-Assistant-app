package com.asrith.attendance.gps

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.asrith.attendance.MainActivity
import com.asrith.attendance.R
import com.asrith.attendance.data.local.entity.GpsAttemptEntity
import com.asrith.attendance.domain.attendance.GpsReason

internal class GpsFailureAlerts(private val context: Context) {
    private val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))

    fun permitted(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "GPS verification", NotificationManager.IMPORTANCE_DEFAULT))
        return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    @SuppressLint("MissingPermission") // Checked immediately before posting, including channel settings.
    fun post(row: GpsAttemptEntity): Boolean {
        if (!permitted()) return false
        val intent = Intent(context, MainActivity::class.java)
            .setData(Uri.parse("attendance://gps/${row.id}"))
            .putExtra(DATE_EXTRA, row.date.toString())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body = "${row.reason?.let(GpsReason::valueOf)?.label ?: "No campus verification"}. Review ${row.date}."
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_gps_alert)
            .setContentTitle("Attendance needs review")
            .setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOnlyAlertOnce(true).setAutoCancel(true).setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        return try {
            NotificationManagerCompat.from(context).notify(row.id.toString(), 1, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    companion object {
        const val DATE_EXTRA = "gps_review_date"
        private const val CHANNEL = "gps_verification"
    }
}
