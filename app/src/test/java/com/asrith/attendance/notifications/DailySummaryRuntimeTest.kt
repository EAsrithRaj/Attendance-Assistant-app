package com.asrith.attendance.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import com.asrith.attendance.MainActivity
import com.asrith.attendance.data.PersistenceFixture
import com.asrith.attendance.data.demo.DEMO_DATABASE_NAME
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.data.repository.AttendanceWorkspace
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class DailySummaryRuntimeTest : PersistenceFixture() {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val manager get() = requireNotNull(app.getSystemService(NotificationManager::class.java))
    private val preferenceName = "summary-test-${UUID.randomUUID()}"
    private val context get() = object : ContextWrapper(app) {
        override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(preferenceName, mode)
    }
    private val cutoff get() = date.atTime(20, 30).atZone(semester.zoneId).toInstant()
    private val time = MutableClock(cutoff.minusSeconds(3600))

    @Test fun retryingASavedTimeAfterSchedulerFailureActuallySchedulesIt() = runBlocking<Unit> {
        seedSchedule()
        val jobs = RecordingJobs()
        val runtime = runtime(object : DailySummaryJobs by jobs {
            var first = true
            override suspend fun enqueue(slot: DailySummarySlot, now: Instant, resetDelay: Boolean) {
                if (first) {
                    first = false
                    throw java.io.IOException("Scheduler unavailable")
                }
                jobs.enqueue(slot, now, resetDelay)
            }
        })
        val preferences = DailySummaryPreferences(enabled = true)
        val failed = runCatching { runtime.save(preferences) }.exceptionOrNull()
        assertTrue(failed is java.io.IOException)
        assertEquals(preferences, runtime.settings.value)
        assertTrue(jobs.pending.isEmpty())
        runtime.save(preferences)
        assertEquals(setOf(DailySummarySlot(semester.id, date, cutoff)), jobs.pending)
    }

    @After fun clearSummary() {
        app.deleteSharedPreferences(preferenceName)
        manager.cancelAll()
    }

    @Test fun enableDisableAndTimeChangesReplacePendingWorkAndRejectObsoleteSlots() = runBlocking<Unit> {
        seedSchedule()
        val jobs = RecordingJobs()
        val runtime = runtime(jobs)
        assertFalse(runtime.settings.value.enabled)
        runtime.clockChanged()
        assertTrue(jobs.pending.isEmpty())

        runtime.save(DailySummaryPreferences(enabled = true))
        val old = jobs.pending.single()
        assertEquals(cutoff, old.cutoff)
        assertFalse(runtime.deliver(old))
        runtime.save(DailySummaryPreferences(enabled = true, time = LocalTime.of(21, 0)))
        val new = jobs.pending.single()
        assertEquals(cutoff.plusSeconds(1800), new.cutoff)
        time.value = cutoff
        assertTrue(runtime.deliver(old))
        assertEquals(new, jobs.pending.single())
        runtime.save(runtime.settings.value.copy(enabled = false))
        assertTrue(jobs.pending.isEmpty())
        assertTrue(runtime.deliver(new))
        assertTrue(runtime(jobs).settings.value == DailySummaryPreferences(false, LocalTime.of(21, 0)))
    }

    @Test fun bootAndClockChangeUseStableSlotsAndReanchorPendingDelay() = runBlocking<Unit> {
        seedSchedule()
        val jobs = RecordingJobs()
        runtime(jobs).save(DailySummaryPreferences(enabled = true))
        val original = jobs.pending.single()
        val before = jobs.delays.single()
        val restarted = runtime(jobs)
        time.value = cutoff.minusSeconds(1800)
        for (action in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) {
            val matches = app.packageManager.queryBroadcastReceivers(Intent(action).setPackage(app.packageName), 0)
            assertTrue(matches.any { it.activityInfo.name == DailySummaryClockReceiver::class.java.name })
            // Android's receiver invokes this same reconciliation path.
            restarted.clockChanged()
            assertEquals(original, jobs.pending.single())
            assertEquals(time.value, jobs.delays.last())
        }
        assertNotEquals(before, jobs.delays.last())
        assertTrue(jobs.resets.takeLast(3).all { it })
    }

    @Test fun realWorkManagerKeepsOnePendingRequestForTheSameSlot() = runBlocking<Unit> {
        // AndroidX Startup may already have been supplied by another host lifecycle test.
        try {
            WorkManager.getInstance(app)
        } catch (_: IllegalStateException) {
            WorkManager.initialize(app, Configuration.Builder().build())
        }
        val jobs = WorkManagerSummaryJobs(app)
        val slot = DailySummarySlot(semester.id, date, cutoff)
        val now = cutoff.minusSeconds(3600)
        val work = WorkManager.getInstance(app)
        try {
            jobs.enqueue(slot, now, false)
            val original = work.getWorkInfosForUniqueWork(slot.workName).get(10, SECONDS).single()
            jobs.enqueue(slot, now, false)
            assertEquals(original.id, work.getWorkInfosForUniqueWork(slot.workName).get(10, SECONDS).single().id)
            jobs.enqueue(slot, now.plusSeconds(120), true)
            val replacement = work.getWorkInfosForUniqueWork(slot.workName).get(10, SECONDS).single { !it.state.isFinished }
            assertNotEquals(original.id, replacement.id)
        } finally {
            work.cancelUniqueWork(slot.workName).result.get(10, SECONDS)
        }
    }

    @Test fun permissionDeniedLeavesAttendanceAloneAndSchedulesTheNextDay() = runBlocking<Unit> {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        seedSchedule()
        val jobs = RecordingJobs()
        val runtime = runtime(jobs)
        val repository = AttendanceWorkspace(db, time).forecasts
        val before = repository.read(semester.id)
        assertEquals(SummaryPermission.RUNTIME_PERMISSION, runtime.notifications.permission())
        assertFalse(runtime.notifications.postTest())
        runtime.save(DailySummaryPreferences(enabled = true))
        val current = jobs.pending.single()
        time.value = cutoff
        assertTrue(runtime.deliver(current))
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(jobs.pending.any { it.date == date.plusDays(1) })
        assertEquals(before, repository.read(semester.id))
    }

    @Test fun sameDayReplaysDoNotRepostAfterDismissalAndNotificationLinksToHome() = runBlocking<Unit> {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        seedSchedule()
        val jobs = RecordingJobs()
        val runtime = runtime(jobs)
        assertEquals(SummaryPermission.ALLOWED, runtime.notifications.permission())
        assertTrue(runtime.notifications.postTest())
        runtime.save(DailySummaryPreferences(enabled = true))
        val current = jobs.pending.single()
        time.value = cutoff.plusSeconds(60)
        listOf(async { runtime.deliver(current) }, async { runtime.deliver(current) }).awaitAll()
        val posted = manager.activeNotifications.single { it.id == DailySummaryNotifications.DAILY_ID }
        val route = shadowOf(posted.notification.contentIntent).savedIntent
        assertEquals(DailySummaryNotifications.OPEN_HOME, route.action)
        assertEquals(MainActivity::class.java.name, route.component?.className)
        val planner = shadowOf(posted.notification.actions.single().actionIntent).savedIntent
        assertEquals(DailySummaryNotifications.OPEN_PLANNER, planner.action)
        assertEquals(semester.id.toString(), planner.getStringExtra(DailySummaryNotifications.SEMESTER_EXTRA))
        manager.cancel(DailySummaryNotifications.DAILY_ID)
        assertTrue(runtime(jobs).deliver(current))
        assertTrue(manager.activeNotifications.none { it.id == DailySummaryNotifications.DAILY_ID })
        assertTrue(manager.activeNotifications.any { it.id == DailySummaryNotifications.TEST_ID })
    }

    @Test fun demoOpenCannotScheduleOrPopulatePersonalNotificationAndPriorDayWorkExpires() = runBlocking<Unit> {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val jobs = RecordingJobs()
        val runtime = runtime(jobs)
        val folder = File(app.cacheDir, "summary-demo-${UUID.randomUUID()}").apply { check(mkdir()) }
        val demo = DemoDataStore(app, time, semester.zoneId, File(folder, DEMO_DATABASE_NAME))
        try {
            demo.open()
            assertTrue(requireNotNull(demo.state.value.workspace).calendar.observeSemesters().first().isNotEmpty())
            runtime.save(DailySummaryPreferences(enabled = true))
            assertTrue(jobs.pending.isEmpty())
            seedSchedule()
            runtime.clockChanged()
            val current = jobs.pending.single()
            assertEquals(semester.id, current.semesterId)
            time.value = date.plusDays(1).atStartOfDay(semester.zoneId).toInstant()
            assertTrue(runtime.deliver(current))
            assertTrue(manager.activeNotifications.isEmpty())
            val next = jobs.pending.last()
            assertEquals(date.plusDays(1), next.date)
            time.value = next.cutoff
            assertTrue(runtime.deliver(next))
            val posted = manager.activeNotifications.single().notification
            assertEquals("0 attended · 0 absent · 0 unverified", posted.extras.getCharSequence(Notification.EXTRA_TEXT))
            assertTrue(runtime.settings.value.enabled)
        } finally {
            demo.exit()
            demo.remove()
            folder.delete()
        }
    }

    private fun runtime(jobs: DailySummaryJobs) = DailySummaryRuntime(context, AttendanceWorkspace(db, time), time, jobs)

    private class RecordingJobs : DailySummaryJobs {
        val pending = linkedSetOf<DailySummarySlot>()
        val delays = mutableListOf<Instant>()
        val resets = mutableListOf<Boolean>()
        override suspend fun enqueue(slot: DailySummarySlot, now: Instant, resetDelay: Boolean) {
            pending.add(slot)
            delays.add(now)
            resets.add(resetDelay)
        }
        override suspend fun cancel() { pending.clear() }
    }

    private class MutableClock(var value: Instant) : Clock() {
        override fun instant() = value
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = fixed(value, zone)
    }
}
