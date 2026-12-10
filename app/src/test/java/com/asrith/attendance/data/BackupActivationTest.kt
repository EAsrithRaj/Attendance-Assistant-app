package com.asrith.attendance.data

import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import com.asrith.attendance.AttendanceApplication
import com.asrith.attendance.MainActivity
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.notifications.DailySummaryPreferences
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupActivationTest {
    @Test fun appRebindsRepositoriesAndReschedulesSummaryWhenRestored() {
        val app = ApplicationProvider.getApplicationContext<AttendanceApplication>()
        val jobs = try {
            WorkManager.getInstance(app)
        } catch (_: IllegalStateException) {
            WorkManager.initialize(app, Configuration.Builder().build())
            WorkManager.getInstance(app)
        }
        val password = "activation-test-password".toCharArray()
        val subject = Subject(UUID.randomUUID(), "Backed-up subject", null, true)
        val date = LocalDate.now(ZoneOffset.UTC).plusDays(2)
        val term = Semester(UUID.randomUUID(), "Upcoming term", date, date.plusDays(10), date.plusDays(10), ZoneId.of("UTC"))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            runBlocking {
                app.subjects.saveSubject(subject)
                app.calendar.saveSemester(term)
                val settings = DailySummaryPreferences(true, LocalTime.of(18, 15))
                app.dailySummary.save(settings)
                val output = ByteArrayOutputStream()
                app.backup.export({ output }, password)
                app.dailySummary.save(settings.copy(enabled = false))
                app.subjects.saveSubject(Subject(UUID.randomUUID(), "Later addition", null, true))
                val previous = app.workspaces.value
                val preview = app.backup.prepare({ output.toByteArray().inputStream() }, password)
                app.backup.restore(preview)
                assertNotSame(previous, app.workspaces.value)
                assertEquals(listOf(subject), app.subjects.observeSubjects().first())
                assertEquals(settings, app.dailySummary.settings.value)
                // The restored runtime can re-anchor its actual WorkManager request.
                app.dailySummary.clockChanged()
            }
            try {
                val work = jobs.getWorkInfosByTag("personal-daily-summary").get(10, SECONDS)
                assertEquals(1, work.count { !it.state.isFinished })
                scenario.recreate()
                scenario.onActivity { assertFalse(it.isFinishing) }
            } finally {
                jobs.cancelAllWorkByTag("personal-daily-summary").result.get(10, SECONDS)
            }
        }
        password.fill('\u0000')
    }
}
