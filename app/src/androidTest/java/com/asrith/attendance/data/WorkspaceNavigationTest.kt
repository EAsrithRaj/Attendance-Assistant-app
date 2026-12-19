package com.asrith.attendance.data

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.AttendanceApplication
import com.asrith.attendance.AttendanceWorkspaceHost
import com.asrith.attendance.data.demo.DEMO_DATABASE_NAME
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.data.repository.*
import com.asrith.attendance.domain.model.*
import com.asrith.attendance.domain.repository.AttendanceRepository
import com.asrith.attendance.ui.*
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceNavigationTest : PersistenceFixture(composeTest = true) {
    @get:Rule val compose = createComposeRule()
    private val calendar = AttendanceViewModel(SavedStateHandle())
    private val model by lazy {
        ManagementViewModel(subjects, calendars, timetable, sessions, sessions,
            RoomAttendanceSummaryRepository(db.sessions()), clock(now),
            AttendanceIntelligence(RoomAttendanceForecastRepository(db), TimetableCoverageStore(), clock(now)))
    }

    private fun launch() {
        compose.setContent { AttendanceTheme { AttendanceApp(calendar, model) } }
    }

    private fun await(label: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(label: String) {
        await(label)
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    private fun openTab(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).performClick()
    }

    @Test fun dateReflectsCommittedCorrectionEvenWhenLiveInvalidationIsDelayed() {
        val session = recurringSession()
        runBlocking {
            seedSchedule()
            sessions.saveManualAttendance(UUID.randomUUID(), session, null, AttendanceStatus.PRESENT)
        }
        val snapshotOnly = object : AttendanceRepository by sessions {
            override fun observeAttendance(semesterId: UUID, from: LocalDate, through: LocalDate) =
                sessions.observeAttendance(semesterId, from, through).take(1)
        }
        val management = ManagementViewModel(subjects, calendars, timetable, sessions, snapshotOnly,
            RoomAttendanceSummaryRepository(db.sessions()), clock(now))
        compose.setContent { AttendanceTheme { DateDetailsScreen(management, date, {}) } }
        tap("Correct attendance")
        compose.onNodeWithText("Absent").performClick()
        compose.onNodeWithText("Confirm and save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Confirm and save").fetchSemanticsNodes().isEmpty() }
        assertEquals(AttendanceStatus.ABSENT, runBlocking { sessions.attendance(session.id)?.status })
        await("Absent")
    }

    @Test fun savingAsClassEndsRefreshesHomeBeforeTheNextClockTick() {
        val classToday = recurringSession(date.plusDays(1)).copy(periodId = null,
            startTime = LocalTime.of(14, 30), endTime = LocalTime.of(15, 30))
        runBlocking { seedSchedule(); sessions.createSession(UUID.randomUUID(), classToday) }
        val changingClock = object : Clock() {
            @Volatile var at = now.minusSeconds(1)
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: ZoneId) = Clock.fixed(at, zone)
            override fun instant() = at
        }
        val management = ManagementViewModel(subjects, calendars, timetable, sessions, sessions,
            RoomAttendanceSummaryRepository(db.sessions()), changingClock)
        compose.setContent { AttendanceTheme { AttendanceApp(calendar, management) } }
        await("No confirmed attendance yet.")
        tap("Present")
        changingClock.at = now
        compose.onNodeWithText("Confirm and save").performClick()
        await("Correct attendance")
        await("1 of 1 confirmed periods attended")
    }

    @Test fun createSemesterInsideImportKeepsTheSelectedImportMode() {
        val importer = RoomTimetableImportRepository(db, subjects, timetable, clock(now))
        compose.setContent { AttendanceTheme { AttendanceApp(calendar, model, timetableImport = importer) } }
        openTab("Settings")
        tap("Import timetable")
        tap("Enter periods manually")
        tap("Add to existing timetable")
        tap("Add semester")
        compose.onNodeWithText("Semester name").performTextReplacement("New term")
        compose.onNodeWithText("Start date").performTextReplacement(date.toString())
        compose.onNodeWithText("Last instructional date").performTextReplacement(semester.lastInstructionalDate.toString())
        compose.onNodeWithText("End date").performTextReplacement(semester.endDate.toString())
        compose.onNodeWithText("Save").performClick()
        await("New term")
        compose.onNodeWithText("Add to existing timetable").assertIsSelected()
        assertEquals("New term", runBlocking { calendars.observeSemesters().first().single().name })
        compose.onNodeWithContentDescription("Back").performClick()
        await("Discard this draft?")
        compose.onNodeWithText("Keep reviewing").performClick()
        await("New term")
    }

    @Test fun timetableCanCreateFirstSubjectAndUseItImmediately() {
        runBlocking { calendars.saveSemester(semester) }
        launch()
        tap("View timetable setup")
        tap("Add subject")
        compose.onNodeWithText("Name").performTextInput("Numerical methods")
        compose.onNodeWithText("Save").performClick()
        tap("Add period")
        tap("Choose subject")
        await("Numerical methods")
        assertEquals("Numerical methods", runBlocking { subjects.observeSubjects().first().single().name })
    }

    @Test fun missingPastAttendanceOpensItsOwnDateFromHome() {
        runBlocking { seedSchedule() }
        launch()
        tap("Review missing attendance")
        await(date.dayLabel())
        tap("Mark attendance")
        compose.onNodeWithText("Present").performClick()
        compose.onNodeWithText("Confirm and save").performClick()
        await("Correct attendance")
        compose.onNodeWithContentDescription("Back").performClick()
        await("1 of 1 confirmed periods attended")
        await("View next class")
        compose.onNodeWithText("Review missing attendance").assertDoesNotExist()
    }

    @Test fun demoPlanSurvivesActivityStateRestorationAndStaysOutOfPersonalData() {
        val app = ApplicationProvider.getApplicationContext<AttendanceApplication>()
        val folder = File(app.cacheDir, UUID.randomUUID().toString()).apply { check(mkdir()) }
        val demo = DemoDataStore(app, clock(now), ZoneOffset.UTC, File(folder, DEMO_DATABASE_NAME))
        try {
            runBlocking { demo.open() }
            val restoration = StateRestorationTester(compose)
            restoration.setContent { AttendanceTheme { AttendanceWorkspaceHost(demo, calendar, model) } }
            openTab("Planner")
            tap("Miss all available periods")
            await("Hypothetical absences · 3 across the semester")
            restoration.emulateSavedInstanceStateRestore()
            await("Hypothetical absences · 3 across the semester")
            compose.onNodeWithText("My data").performClick()
            await("Set up your semester")
            assertNull(model.plan.value.scenario)
        } finally {
            runBlocking { demo.exit(); demo.remove() }
            folder.delete()
        }
    }

    @Test fun plannerTabLeadsToSetupWithoutASemester() {
        launch()
        openTab("Planner")
        tap("Open timetable setup")
        await("Add semester")
    }

    @Test fun previewChoicesSurviveVisitingOtherTabsAndNeverBecomeResults() {
        val future = recurringSession(date.plusDays(2)).copy(periodId = null)
        runBlocking { seedSchedule(); sessions.createSession(UUID.randomUUID(), future) }
        launch()
        openTab("Planner")
        tap("Miss")
        await("Hypothetical absences · 1 across the semester")
        openTab("Subjects")
        await(subject.name)
        openTab("Planner")
        await("Hypothetical absences · 1 across the semester")
        compose.onNodeWithText("Miss").assertIsSelected()
        assertNull(runBlocking { sessions.attendance(future.id) })
    }

    @Test fun upcomingClassOpensTheCorrectFutureDateWithMarkingRestricted() {
        runBlocking { seedSchedule() }
        launch()
        tap("View next class")
        await(date.plusWeeks(1).dayLabel())
        await("Present and absent can be marked starting on the class date.")
        compose.onNodeWithText("Present").assertDoesNotExist()
    }

    @Test fun subjectRecordOpensCorrectionForItsDate() {
        val row = recurringSession()
        runBlocking {
            seedSchedule()
            sessions.saveManualAttendance(UUID.randomUUID(), row, null, AttendanceStatus.PRESENT)
        }
        launch()
        openTab("Subjects")
        tap("View records")
        tap(date.dayLabel())
        tap("Correct attendance")
        compose.onNodeWithText("Absent").performClick()
        compose.onNodeWithText("Confirm and save").performClick()
        await("Absent")
        assertEquals(AttendanceStatus.ABSENT, runBlocking { sessions.attendance(row.id)?.status })
    }

    @Test fun calendarDistinguishesUnmarkedWeeklyOccurrencesFromFreeDays() {
        runBlocking { seedSchedule() }
        launch()
        openTab("Calendar")
        val cell = date.dayLabel() + ", no saved attendance"
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription(cell).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(cell).assert(hasStateDescription("1 unmarked"))
            .performScrollTo().performClick()
        await("1 scheduled · 0 recorded · 1 unmarked")
        await(subject.name)
        tap("Open day")
        tap("Mark attendance")
        compose.onNodeWithText("Unverified").performClick()
        compose.onNodeWithText("Confirm and save").performClick()
        await("Correct attendance")
        tap("Change day type")
        compose.onNodeWithText("Holiday").performClick()
        compose.onNodeWithText("Save").performClick()
        await("Reconcile saved sessions before changing the calendar on $date")
        assertTrue(runBlocking { calendars.observeDayOverrides(semester.id, date, date).first().isEmpty() })
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        await("1 scheduled · 1 recorded · 0 unmarked")
        compose.onNodeWithContentDescription(date.dayLabel() + ", attendance recorded")
            .assert(hasStateDescription("1 unverified"))
    }

    @Test fun calendarAppliesAlternateTimetableHolidayThenReturnsToWeeklySchedule() {
        runBlocking { seedSchedule() }
        launch()
        openTab("Calendar")
        tap("Open day")
        tap("Change day type")
        compose.onNodeWithText("Special working day").performClick()
        compose.onNodeWithText("Follow Tuesday").performClick()
        compose.onNodeWithText("Monday").performClick()
        compose.onNodeWithText("Save").performClick()
        await("1 scheduled")
        val today = date.plusDays(1)
        fun saved() = runBlocking { calendars.observeDayOverrides(semester.id, today, today).first().singleOrNull() }
        assertEquals(date.dayOfWeek, saved()?.followWeekday)
        tap("Change day type")
        compose.onNodeWithText("Holiday").performClick()
        compose.onNodeWithText("Save").performClick()
        await("0 scheduled")
        assertEquals(SemesterDayKind.HOLIDAY, saved()?.kind)
        compose.onNodeWithContentDescription("Back").performClick()
        await("Holiday")
        tap("Open day")
        tap("Change day type")
        compose.onNodeWithText("Regular timetable").performClick()
        compose.onNodeWithText("Save").performClick()
        await("Regular timetable")
        assertNull(saved())
    }

    @Test fun gpsReviewLeavesDemoAndOpensThePersonalDate() {
        runBlocking { seedSchedule() }
        val app = ApplicationProvider.getApplicationContext<AttendanceApplication>()
        val folder = File(app.cacheDir, UUID.randomUUID().toString()).apply { check(mkdir()) }
        val demo = DemoDataStore(app, clock(now), ZoneOffset.UTC, File(folder, DEMO_DATABASE_NAME))
        try {
            runBlocking { demo.open() }
            compose.setContent { AttendanceTheme {
                AttendanceWorkspaceHost(demo, calendar, model, gps = app.gps, reviewDate = date)
            } }
            await("Date details")
            await(subject.name)
            assertNull(demo.state.value.workspace)
        } finally {
            runBlocking { demo.exit(); demo.remove() }
            folder.delete()
        }
    }

    @Test fun backupExplainsMismatchedPasswordsBeforePickerAndClearsOnCancel() {
        val app = ApplicationProvider.getApplicationContext<AttendanceApplication>()
        compose.setContent { AttendanceTheme { AttendanceApp(calendar, model, backup = app.backup) } }
        openTab("Settings")
        tap("Backup and restore")
        tap("Create backup")
        compose.onNodeWithText("Backup password").performTextInput("first-example")
        compose.onNodeWithText("Confirm password").performTextInput("second-example")
        await("Passwords do not match.")
        compose.onNodeWithText("Choose destination").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        tap("Create backup")
        compose.onNodeWithText("Passwords do not match.").assertDoesNotExist()
        compose.onNodeWithText("Choose destination").assertIsNotEnabled()
    }
}
