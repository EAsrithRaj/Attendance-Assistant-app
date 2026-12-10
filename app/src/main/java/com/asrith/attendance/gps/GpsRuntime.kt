package com.asrith.attendance.gps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.room.InvalidationTracker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.asrith.attendance.AttendanceApplication
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.repository.RoomSessionAttendanceRepository
import com.asrith.attendance.domain.attendance.GpsReason
import com.asrith.attendance.domain.attendance.GpsVerdict
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal class GpsRuntime(
    private val context: Context,
    db: AttendanceDatabase,
    sessions: RoomSessionAttendanceRepository,
) {
    val settings = GpsSettingsStore(context)
    val location = ForegroundLocation(context)
    val alerts = GpsFailureAlerts(context)
    val attempts = GpsAttempts(db, sessions, ::now)
    private val jobs get() = WorkManager.getInstance(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var retired = false
    private val bootCount by lazy {
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }
            .getOrDefault(-1).takeUnless { it < 0 }
    }

    init {
        // Only changes to personal schedule/attendance can cause automatic work to be reconciled.
        scope.launch {
            val observer = object : InvalidationTracker.Observer(
                "semesters", "semester_day_overrides", "timetable_periods", "timetable_period_revisions",
                "class_sessions", "attendance_records",
            ) {
                override fun onInvalidated(tables: Set<String>) {
                    if (settings.state.value.enabled) refresh()
                }
            }
            db.invalidationTracker.addObserver(observer)
            try {
                awaitCancellation()
            } finally {
                db.invalidationTracker.removeObserver(observer)
            }
        }
        scope.launch {
            var wasEnabled = false
            settings.state.collect { config ->
                if (config.enabled) {
                    jobs.enqueueUniquePeriodicWork(
                        MAINTENANCE, ExistingPeriodicWorkPolicy.KEEP,
                        PeriodicWorkRequestBuilder<GpsReconcileWorker>(6, TimeUnit.HOURS).build(),
                    )
                    refresh()
                } else if (wasEnabled) {
                    jobs.cancelUniqueWork(MAINTENANCE)
                    jobs.cancelAllWorkByTag(ATTEMPT_TAG)
                    refresh()
                }
                wasEnabled = config.enabled
            }
        }
    }

    fun refresh() {
        if (retired) return
        jobs.enqueueUniqueWork(RECONCILE, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<GpsReconcileWorker>().build())
    }

    suspend fun reconcile() {
        val plans = settings.locked { if (retired) emptyList() else attempts.reconcile(it) }
        if (retired) return
        for (plan in plans) {
            jobs.enqueueUniqueWork(
                "gps-${plan.id}-${plan.planVersion}", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<GpsAttemptWorker>()
                    .addTag(ATTEMPT_TAG)
                    .setInputData(workDataOf("id" to plan.id.toString(), "plan" to plan.planVersion))
                    .setInitialDelay((plan.targetAt - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                    .build(),
            ).await()
        }
        attempts.pendingAlerts().forEach { notifyFailure(it) }
    }

    suspend fun verify(id: UUID, version: String): Boolean {
        val claim = settings.locked { if (retired) GpsClaim.Finished else attempts.claim(id, version, it) }
        when (claim) {
            GpsClaim.Wait -> return false
            GpsClaim.Finished -> Unit
            is GpsClaim.Sample -> {
                val row = claim.row
                val centre = settings.state.value.centre
                val verdict = claim.verdict ?: if (centre == null) GpsVerdict(GpsReason.DISABLED) else location.verify(
                    centre, row.radiusMetres, background = true, minimumFixElapsedNanos = claim.freshAfter,
                ) {
                    val config = settings.state.value
                    if (retired || !config.enabled || config.version != row.settingsVersion) 0 else now().remaining(row)
                }
                settings.locked { if (!retired) attempts.complete(claim, verdict, it) }
            }
        }
        notifyFailure(id)
        return true
    }

    private suspend fun notifyFailure(id: UUID) {
        settings.locked { config ->
            if (retired) return@locked
            val row = attempts.takeAlert(id, config, alerts.permitted()) ?: return@locked
            attempts.finishAlert(id, alerts.post(row))
        }
    }

    suspend fun retireAfter(switch: () -> Unit) = settings.locked {
        switch()
        retired = true
        scope.cancel()
    }

    private fun now(): GpsTime {
        val boot = bootCount
        return GpsTime(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot)
    }

    companion object {
        private const val ATTEMPT_TAG = "personal-gps-attempt"
        private const val RECONCILE = "personal-gps-reconcile"
        private const val MAINTENANCE = "personal-gps-maintenance"
    }
}

class GpsAttemptWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val id = inputData.getString("id")?.let(UUID::fromString) ?: return Result.failure()
        val version = inputData.getString("plan") ?: return Result.failure()
        return if ((applicationContext as AttendanceApplication).gps.verify(id, version)) Result.success() else Result.retry()
    }
}

class GpsReconcileWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        (applicationContext as AttendanceApplication).gps.reconcile()
        return Result.success()
    }
}

class GpsClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val runtime = (context.applicationContext as AttendanceApplication).gps
        if (runtime.settings.state.value.enabled) runtime.refresh()
    }
}
