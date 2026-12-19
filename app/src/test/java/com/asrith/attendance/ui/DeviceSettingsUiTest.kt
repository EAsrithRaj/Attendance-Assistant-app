package com.asrith.attendance.ui

import android.Manifest
import android.app.Application
import android.content.ContextWrapper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.PersistenceFixture
import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.domain.attendance.GpsReason
import com.asrith.attendance.gps.CampusCentre
import com.asrith.attendance.gps.ForegroundLocation
import com.asrith.attendance.gps.GpsFailureAlerts
import com.asrith.attendance.gps.GpsSettingsStore
import com.asrith.attendance.notifications.DailySummaryJobs
import com.asrith.attendance.notifications.DailySummaryRuntime
import com.asrith.attendance.notifications.DailySummarySlot
import java.time.Instant
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class DeviceSettingsUiTest : PersistenceFixture() {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val file = "device-settings-test-${UUID.randomUUID()}"
    private val context by lazy {
        object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(file, mode)
        }
    }

    @After fun clearPreferences() {
        app.deleteSharedPreferences(file)
    }

    @Test fun deniedLocationStillAllowsManualCampusSetupButDisablesAutomaticChecks() {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val store = GpsSettingsStore(context)
        compose.setContent { AttendanceTheme {
            GpsSettingsScreen(store, ForegroundLocation(context), GpsFailureAlerts(context))
        } }
        compose.onNodeWithText("Automatic verification").assertIsOff().assertIsNotEnabled()
        compose.onNodeWithText("Automatically mark Present").assertIsOff().assertIsNotEnabled()
        compose.onNodeWithText("Configure college location").performScrollTo().performClick()
        compose.onNodeWithText("Use current location").assertIsNotEnabled()
        compose.onNodeWithText("Latitude").performTextReplacement("17.5")
        compose.onNodeWithText("Longitude").performTextReplacement("78.5")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5000) { store.state.value.centre != null }
        val campus = CampusCentre.rounded(17.5, 78.5)
        assertEquals(campus, GpsSettingsStore(context).state.value.centre)
        val location = ForegroundLocation(context)
        runBlocking {
            assertEquals(GpsReason.PERMISSION, location.verify(campus, 150).reason)
            assertEquals(GpsReason.PERMISSION.label, runCatching { location.captureCollege() }.exceptionOrNull()?.message)
        }
        compose.onNodeWithText("Automatic verification").assertIsNotEnabled()
        compose.onNodeWithText("Allow precise location").assertExists()
    }

    @Test fun blockedNotificationsDisableTestingButPreserveScheduleAndTimeEdits() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val jobs = object : DailySummaryJobs {
            override suspend fun cancel() = Unit
            override suspend fun enqueue(slot: DailySummarySlot, now: Instant, resetDelay: Boolean) = Unit
        }
        fun runtime() = DailySummaryRuntime(context, AttendanceWorkspace(db, clock(now)), jobs = jobs)
        val summary = runtime()
        compose.setContent { AttendanceTheme { DailySummarySettingsScreen(summary) } }
        compose.onNodeWithText("Daily attendance summary").assertIsOff().performClick()
        compose.waitUntil(5000) { summary.settings.value.enabled }
        compose.onNodeWithText("Daily attendance summary").assertIsOn()
        compose.onNodeWithText("Send test notification").assertIsNotEnabled()
        compose.onNodeWithText("Allow notifications").assertExists()
        compose.onNodeWithText("Change summary time").performScrollTo().performClick()
        compose.onNode(hasText("20:30") and hasSetTextAction()).performTextReplacement("17:45")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5000) { summary.settings.value.time == LocalTime.of(17, 45) }
        assertEquals(summary.settings.value, runtime().settings.value)
    }
}
