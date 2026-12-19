package com.asrith.attendance.data

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.AttendanceWorkspaceHost
import com.asrith.attendance.data.demo.DEMO_DATABASE_NAME
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.data.repository.RoomAttendanceSummaryRepository
import com.asrith.attendance.data.repository.RoomTimetableImportRepository
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.repository.AttendanceDecision
import com.asrith.attendance.ui.AttendanceApp
import com.asrith.attendance.ui.AttendanceTheme
import com.asrith.attendance.ui.AttendanceViewModel
import com.asrith.attendance.ui.ManagementViewModel
import com.asrith.attendance.ui.dayLabel
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AttendanceManagementUiTest : PersistenceFixture(composeTest = true) {
    @get:Rule val compose = createComposeRule()

    @Test fun settingsSwitchesToTheLabeledDemoAndRemovesOnlyItsData() {
        runBlocking { seedSchedule() }
        val model = ManagementViewModel(subjects, calendars, timetable, sessions, sessions, RoomAttendanceSummaryRepository(db.sessions()), clock(now))
        val calendar = AttendanceViewModel(SavedStateHandle(mapOf("month" to YearMonth.from(date).toString())))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "demo-ui-${UUID.randomUUID()}").apply { check(mkdir()) }
        val demo = DemoDataStore(context, clock(now), ZoneId.of("UTC"), File(directory, DEMO_DATABASE_NAME))
        val importer = RoomTimetableImportRepository(db, subjects, timetable, clock(now))
        try {
            compose.setContent { AttendanceTheme { AttendanceWorkspaceHost(demo, calendar, model, timetableImport = importer) } }
            tap("Settings")
            scrollAndTap("Import timetable")
            awaitText("Choose image")
            scrollAndTap("Cancel import")
            scrollAndTap("Generate and open demo")
            awaitText("My data")
            tap("Subjects")
            awaitText("Data Structures")
            compose.onNodeWithText(subject.name).assertDoesNotExist()
            compose.onNodeWithText("Demo data").assertIsDisplayed()
            tap("Settings")
            compose.onNodeWithText("Import timetable").assertDoesNotExist()

            tap("My data")
            tap("Subjects")
            awaitText(subject.name)
            compose.onNodeWithText("Demo data").assertDoesNotExist()
            compose.onNodeWithText("Data Structures").assertDoesNotExist()
            tap("Settings")
            scrollAndTap("Remove demo data")
            tapInDialog("Remove demo data")
            awaitText("Generate and open demo")
            assertEquals(listOf(subject), runBlocking { subjects.observeSubjects().first() })
        } finally {
            runBlocking { demo.exit(); demo.remove() }
            directory.delete()
        }
    }

    @Test fun calendarDefaultsToTheSemesterMonthAndTodayReturnsToIt() {
        val boundary = Instant.parse("2027-02-01T02:00:00Z")
        runBlocking { calendars.saveSemester(semester.copy(zoneId = ZoneId.of("America/Los_Angeles"))) }
        val calendar = AttendanceViewModel(SavedStateHandle())
        val model = ManagementViewModel(subjects, calendars, timetable, sessions, sessions,
            RoomAttendanceSummaryRepository(db.sessions()), clock(boundary))
        compose.setContent { AttendanceTheme { AttendanceApp(calendar, model) } }

        tap("Calendar")
        val formatter = DateTimeFormatter.ofPattern("MMMM yyyy")
        awaitText(YearMonth.of(2027, 1).format(formatter))
        compose.onNodeWithContentDescription("Previous month").performClick()
        awaitText(YearMonth.of(2026, 12).format(formatter))
        compose.onNode(hasText("Today") and hasClickAction()).performClick()
        awaitText(YearMonth.of(2027, 1).format(formatter))
    }

    @Test fun subjectSummariesUseConfirmedResultsAndKeepUnverifiedSeparate() {
        runBlocking {
            seedSchedule()
            val attended = recurringSession()
            val unresolved = recurringSession(date.plusDays(1)).copy(periodId = null)
            sessions.createSession(UUID.randomUUID(), attended)
            sessions.createSession(UUID.randomUUID(), unresolved)
            sessions.recordAttendance(UUID.randomUUID(), attended.id, AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL))
            sessions.recordAttendance(UUID.randomUUID(), unresolved.id, AttendanceDecision(AttendanceStatus.UNVERIFIED, VerificationMethod.MANUAL))
        }
        val model = ManagementViewModel(subjects, calendars, timetable, sessions, sessions,
            RoomAttendanceSummaryRepository(db.sessions()), clock(now))
        compose.setContent { AttendanceTheme { AttendanceApp(AttendanceViewModel(SavedStateHandle()), model) } }

        tap("Subjects")
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("1 attended · 0 absent · 1 unverified").fetchSemanticsNodes().size == 2
        }
        assertEquals(2, compose.onAllNodesWithText("100% confirmed").fetchSemanticsNodes().size)
    }

    @Test fun quickActionsAndDatedPeriodEditsUpdateHomeAndCalendar() {
        val model = ManagementViewModel(subjects, calendars, timetable, sessions, sessions, RoomAttendanceSummaryRepository(db.sessions()), clock(now))
        val today = now.atZone(ZoneId.of("UTC")).toLocalDate()
        val calendar = AttendanceViewModel(SavedStateHandle(mapOf("month" to today.toString().take(7))))
        compose.setContent { AttendanceTheme { AttendanceApp(calendar, model) } }

        listOf("Home", "Calendar", "Subjects", "Settings").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        tap("Subjects")
        tap("Add subject")
        enter("Name", "Database lab")
        enter("Code (optional)", "DB101")
        tap("Save")
        awaitText("Database lab")

        tap("Settings")
        scrollAndTap("Open timetable setup")
        tap("Add semester")
        enter("Semester name", "Spring term")
        enter("Start date", today.toString())
        enter("Last instructional date", today.plusWeeks(2).toString())
        enter("End date", today.plusWeeks(3).toString())
        enter("Time zone", "UTC")
        tap("Save")
        scrollAndTap("Add period")
        scrollAndTap("Choose subject")
        tap("Database lab")
        enter("Start time", "08:00")
        enter("End time", "09:00")
        enter("Room (optional)", "Lab 2")
        tap("Save")
        awaitText("Database lab")

        tap("Home")
        scrollAndTap("Present")
        compose.onNodeWithText("Proposed: Present").assertIsDisplayed()
        val semesterId = runBlocking { calendars.observeSemesters().first().single().id }
        assertTrue(runBlocking { sessions.observeSessions(semesterId, today, today).first().isEmpty() })
        tapInDialog("Cancel")
        assertTrue(runBlocking { sessions.observeSessions(semesterId, today, today).first().isEmpty() })

        scrollAndTap("Present")
        tap("Confirm and save")
        awaitText("At or above target")
        assertEquals(AttendanceStatus.PRESENT, runBlocking { sessions.observeAttendance(semesterId, today, today).first().single().status })
        scrollAndTap("Correct attendance")
        tap("Absent")
        tap("Confirm and save")
        awaitText("Below target")
        scrollAndTap("Correct attendance")
        tap("Cancel period")
        tap("Confirm cancellation")
        awaitText("No confirmed attendance yet.")

        tap("Calendar")
        val dayDescription = today.dayLabel() + ", today, attendance recorded"
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(dayDescription).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(dayDescription).performScrollTo().performClick()
        compose.onNodeWithContentDescription(dayDescription).assertIsSelected()
        compose.onNodeWithText("Date details").assertDoesNotExist()
        awaitText("0 scheduled · 0 recorded · 0 unmarked")
        scrollAndTap("Open day")
        awaitText("0 scheduled")
        scrollAndTap("Cancelled and removed (1)")
        awaitText("Cancelled manually")
        scrollAndTap("Hide cancelled and removed")
        scrollAndTap("Add period")
        scrollAndTap("Choose subject")
        tap("Database lab")
        enter("Start time (HH:MM)", "10:00")
        enter("End time (HH:MM)", "11:00")
        tapInDialog("Add period")
        awaitText("1 scheduled")
        scrollAndTap("Edit period")
        enter("Start time (HH:MM)", "10:30")
        enter("End time (HH:MM)", "11:30")
        enter("Room (optional)", "Lab 3")
        tap("Save dated edit")
        awaitText("10:30–11:30 · Room Lab 3")
        scrollAndTap("Mark attendance")
        tap("Present")
        tap("Confirm and save")
        awaitText("Correct attendance")
        scrollAndTap("Remove period")
        tapInDialog("Remove period")
        awaitText("0 scheduled")
        val results = runBlocking { sessions.observeAttendance(semesterId, today, today).first() }
        assertEquals(3, results.size)
        assertTrue(results.all { it.status == AttendanceStatus.CANCELLED })
        assertTrue(runBlocking { results.any { report ->
            sessions.history(report.id).map { it.previousStatus } == listOf(AttendanceStatus.PRESENT, AttendanceStatus.ABSENT)
        } })

        tap("Subjects")
        scrollAndTap("Edit")
        enter("Name", "Database workshop")
        tap("Save")
        awaitText("Database workshop")
        scrollAndTap("Deactivate")
        compose.onNode(hasText("Deactivate") and hasAnyAncestor(isDialog())).performClick()
        awaitText("Inactive", substring = true)
        assertFalse(runBlocking { subjects.observeSubjects().first().single().isActive })
        assertEquals(results, runBlocking { sessions.observeAttendance(semesterId, today, today).first() })
    }

    private fun tapInDialog(label: String) {
        compose.onNode(hasText(label) and hasAnyAncestor(isDialog())).performClick()
    }

    private fun awaitText(label: String, substring: Boolean = false) {
        try {
            compose.waitUntil(10_000) { compose.onAllNodesWithText(label, substring = substring).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Expected $label\n${compose.onRoot().printToString()}", failure)
        }
    }

    private fun tap(label: String) {
        awaitText(label)
        compose.onNodeWithText(label).performClick()
    }

    private fun scrollAndTap(label: String) {
        awaitText(label)
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    private fun enter(label: String, value: String) {
        awaitText(label)
        compose.onNodeWithText(label).performScrollTo().performTextReplacement(value)
    }
}
