package com.asrith.attendance.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.asrith.attendance.AttendanceApplication
import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.domain.model.Semester
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface DailySummaryJobs {
    suspend fun enqueue(slot: DailySummarySlot, now: Instant, resetDelay: Boolean)
    suspend fun cancel()
}

internal class DailySummaryRuntime(
    context: Context,
    private val personal: AttendanceWorkspace,
    private val clock: Clock = personal.clock,
    private val jobs: DailySummaryJobs = WorkManagerSummaryJobs(context),
) {
    val notifications = DailySummaryNotifications(context)
    private val store = DailySummaryStore(context.getSharedPreferences("personal_daily_summary_v1", Context.MODE_PRIVATE))
    val settings = store.state
    private val writes = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var retired = false

    fun start() {
        scope.launch {
            settings.collectLatest { preferences ->
                if (preferences.enabled) personal.calendar.observeSemesters().distinctUntilChanged().collect { semesters ->
                    try {
                        writes.withLock { reconcile(semesters) }
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        Log.w("DailySummary", "Could not reconcile daily summary work.", failure)
                    }
                }
            }
        }
    }

    suspend fun save(preferences: DailySummaryPreferences) = withContext(Dispatchers.IO) {
        writes.withLock {
            if (retired) return@withLock
            // A previous enqueue can fail after preferences have been committed.
            val changed = preferences != settings.value
            store.save(preferences)
            if (changed || !preferences.enabled) jobs.cancel()
            if (preferences.enabled) reconcile(personal.calendar.observeSemesters().first())
        }
    }

    suspend fun clockChanged() = writes.withLock {
        if (!retired && settings.value.enabled) reconcile(personal.calendar.observeSemesters().first(), resetDelay = true)
    }

    /** Returns false only for an early WorkManager run, which can retry without reading attendance. */
    suspend fun deliver(slot: DailySummarySlot): Boolean = writes.withLock {
        if (retired || !settings.value.enabled) return@withLock true
        val semesters = personal.calendar.observeSemesters().first()
        val now = clock.instant()
        if (nextSlot(semesters, now) != slot) {
            reconcile(semesters)
            return@withLock true
        }
        if (now < slot.cutoff) return@withLock false
        val permission = notifications.permission()
        val summary = if (permission == SummaryPermission.ALLOWED) {
            personal.intelligence.dailySummary(slot.semesterId, slot.cutoff)
        } else null
        val names = if (summary != null) personal.subjects.observeSubjects(activeOnly = false).first()
            .associate { it.id to it.name } else emptyMap()
        // A delayed worker must still be the current slot after loading the snapshot.
        val current = personal.calendar.observeSemesters().first()
        val finishedAt = clock.instant()
        if (nextSlot(current, finishedAt) == slot && finishedAt >= slot.cutoff) {
            // Persist before posting for at-most-once delivery, even if the user dismisses it.
            store.markHandled(slot.date)
            if (summary?.date == slot.date) notifications.postDaily(slot.semesterId, summary, names)
        }
        reconcile(current)
        true
    }

    private fun nextSlot(semesters: List<Semester>, now: Instant) =
        nextDailySummary(semesters, now, settings.value, store::handled)

    private suspend fun reconcile(semesters: List<Semester>, resetDelay: Boolean = false) {
        if (retired) return
        val now = clock.instant()
        val slot = nextSlot(semesters, now) ?: return
        jobs.enqueue(slot, now, resetDelay)
    }

    suspend fun retireAfter(switch: suspend () -> Unit) = writes.withLock {
        switch()
        retired = true
        scope.cancel()
    }
}

private const val DAILY_SUMMARY_TAG = "personal-daily-summary"
private const val SEMESTER = "semester"
private const val DATE = "date"
private const val CUTOFF = "cutoff"

internal class WorkManagerSummaryJobs(private val context: Context) : DailySummaryJobs {
    private val manager get() = WorkManager.getInstance(context)

    override suspend fun cancel() {
        manager.cancelAllWorkByTag(DAILY_SUMMARY_TAG).await()
    }

    override suspend fun enqueue(slot: DailySummarySlot, now: Instant, resetDelay: Boolean) {
        val delay = Duration.between(now, slot.cutoff).toMillis().coerceAtLeast(0)
        val job = OneTimeWorkRequestBuilder<DailyAttendanceSummaryWorker>()
            .addTag(DAILY_SUMMARY_TAG)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(SEMESTER to slot.semesterId.toString(), DATE to slot.date.toString(),
                CUTOFF to slot.cutoff.toEpochMilli()))
            .build()
        manager.enqueueUniqueWork(slot.workName, if (resetDelay) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, job).await()
    }
}

class DailyAttendanceSummaryWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val slot = runCatching {
            DailySummarySlot(
                UUID.fromString(requireNotNull(inputData.getString(SEMESTER))),
                LocalDate.parse(requireNotNull(inputData.getString(DATE))),
                Instant.ofEpochMilli(inputData.getLong(CUTOFF, Long.MIN_VALUE)),
            )
        }.getOrElse { return Result.failure() }
        return try {
            if ((applicationContext as AttendanceApplication).dailySummary.deliver(slot)) Result.success() else Result.retry()
        } catch (_: IOException) {
            Result.retry()
        } catch (_: SQLiteException) {
            Result.retry()
        }
    }
}

class DailySummaryClockWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        (applicationContext as AttendanceApplication).dailySummary.clockChanged()
        Result.success()
    } catch (_: SQLiteException) {
        Result.retry()
    }
}

class DailySummaryClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in CLOCK_EVENTS) return
        val completion = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "personal-daily-summary-clock", ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<DailySummaryClockWorker>().build(),
                ).await()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                Log.w("DailySummary", "Could not enqueue clock reconciliation.", failure)
            } finally {
                completion.finish()
            }
        }
    }

    companion object {
        internal val CLOCK_EVENTS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)
    }
}
