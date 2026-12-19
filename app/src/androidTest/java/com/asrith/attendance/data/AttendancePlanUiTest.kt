package com.asrith.attendance.data

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.repository.AttendanceIntelligence
import com.asrith.attendance.data.repository.RoomAttendanceForecastRepository
import com.asrith.attendance.data.repository.RoomAttendanceSummaryRepository
import com.asrith.attendance.data.repository.TimetableCoverageStore
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.repository.AttendanceDecision
import com.asrith.attendance.domain.repository.AttendanceForecastRepository
import com.asrith.attendance.domain.repository.AttendanceForecastSnapshot
import com.asrith.attendance.ui.AttendanceApp
import com.asrith.attendance.ui.AttendanceTheme
import com.asrith.attendance.ui.AttendanceViewModel
import com.asrith.attendance.ui.ManagementViewModel
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AttendancePlanUiTest : PersistenceFixture(composeTest = true) {
    @get:Rule val compose = createComposeRule()

    @Test fun homeShowsAndUpdatesConfirmedAttendanceWhenForecastFails() {
        val missed = recurringSession().copy(periodId = null)
        runBlocking {
            seedSchedule()
            val completed = listOf(
                missed to AttendanceStatus.ABSENT,
                missed.copy(id = UUID.randomUUID(), startTime = LocalTime.of(10, 0), endTime = LocalTime.of(11, 0)) to AttendanceStatus.PRESENT,
                missed.copy(id = UUID.randomUUID(), startTime = LocalTime.of(11, 0), endTime = LocalTime.of(12, 0)) to AttendanceStatus.UNVERIFIED,
            )
            val inProgress = missed.copy(id = UUID.randomUUID(), date = date.plusDays(1),
                startTime = LocalTime.of(15, 0), endTime = LocalTime.of(16, 0))
            for ((session, status) in completed + (inProgress to AttendanceStatus.PRESENT)) {
                sessions.createSession(UUID.randomUUID(), session)
                sessions.recordAttendance(UUID.randomUUID(), session.id, AttendanceDecision(status, VerificationMethod.MANUAL))
            }
        }
        val unavailableForecast = object : AttendanceForecastRepository {
            override fun observe(semesterId: UUID) = flow<AttendanceForecastSnapshot?> {
                error("Forecast unavailable")
            }
            override suspend fun read(semesterId: UUID): AttendanceForecastSnapshot? = error("Forecast unavailable")
        }
        val engine = AttendanceIntelligence(unavailableForecast, TimetableCoverageStore(), clock(now))
        val model = ManagementViewModel(subjects, calendars, timetable, sessions, sessions,
            RoomAttendanceSummaryRepository(db.sessions()), clock(now), engine)
        compose.setContent { AttendanceTheme { AttendanceApp(AttendanceViewModel(SavedStateHandle()), model) } }

        awaitText("50%")
        awaitText("1 of 2 confirmed periods attended")
        awaitText("1 unverified")
        awaitText("Could not load the attendance forecast.")
        runBlocking {
            sessions.correctAttendance(UUID.randomUUID(), missed.id, 1,
                AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL), "Corrected")
        }
        awaitText("100%")
        awaitText("2 of 2 confirmed periods attended")
    }

    @Test fun homeAndPlannerUpdateSubsetRecommendationsWithoutRecordingAttendance() {
        val tomorrow = date.plusDays(2)
        val early = recurringSession(tomorrow).copy(periodId = null)
        val late = early.copy(id = UUID.randomUUID(), startTime = LocalTime.of(10, 0), endTime = LocalTime.of(11, 0))
        runBlocking {
            seedSchedule()
            val first = recurringSession()
            val second = first.copy(id = UUID.randomUUID(), periodId = null, startTime = LocalTime.of(11, 0), endTime = LocalTime.of(12, 0))
            val third = second.copy(id = UUID.randomUUID(), startTime = LocalTime.of(12, 0), endTime = LocalTime.of(13, 0))
            for (session in listOf(first, second, third)) {
                sessions.createSession(UUID.randomUUID(), session)
                sessions.recordAttendance(UUID.randomUUID(), session.id, AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL))
            }
            sessions.createSession(UUID.randomUUID(), early)
            sessions.createSession(UUID.randomUUID(), late)
        }
        val engine = AttendanceIntelligence(RoomAttendanceForecastRepository(db), TimetableCoverageStore(), clock(now))
        val model = ManagementViewModel(subjects, calendars, timetable, sessions, sessions,
            RoomAttendanceSummaryRepository(db.sessions()), clock(now), engine)
        compose.setContent { AttendanceTheme { AttendanceApp(AttendanceViewModel(SavedStateHandle()), model) } }

        awaitText("Review your timetable to get a recommendation.")
        compose.onNodeWithText("You can skip", substring = true).assertDoesNotExist()
        click("Review timetable")
        awaitText("Confirm timetable coverage")
        compose.onNode(hasText("Confirm coverage") and hasAnyAncestor(isDialog())).performClick()
        awaitText("You can skip 1 period tomorrow.")
        awaitText("10:00–11:00. Attend the rest.")
        compose.onNodeWithText("Review timetable").assertDoesNotExist()
        compose.onNodeWithText("Timetable confirmed through", substring = true).assertDoesNotExist()
        click("Plan attendance")
        awaitText("Timetable confirmed through", substring = true)

        compose.onAllNodesWithText("Miss")[1].performScrollTo().performClick()
        awaitText("Hypothetical absences · 1 across the semester")
        awaitText("80% · 4/5 attended · At or above 75%")
        click("Next")
        awaitText("Plan a day")
        awaitText("Hypothetical absences · 1 across the semester")
        click("Previous")
        awaitText("Tomorrow")
        compose.onAllNodesWithText("Miss")[1].performScrollTo().performClick()
        awaitText("Hypothetical absences · 0 across the semester")

        compose.onAllNodesWithText("Miss")[1].performScrollTo().performClick()
        click("Clear plan")
        awaitText("Clear this plan?")
        compose.onNodeWithText("Keep planning").performClick()
        awaitText("Hypothetical absences · 1 across the semester")
        click("Clear plan")
        compose.onNodeWithText("Clear choices").performClick()
        awaitText("Hypothetical absences · 0 across the semester")
        assertNull(runBlocking { sessions.attendance(early.id) })
        assertNull(runBlocking { sessions.attendance(late.id) })

        compose.onNodeWithText("Home").performClick()
        awaitText("You can skip 1 period tomorrow.")
        val newPeriod = late.copy(id = UUID.randomUUID(), startTime = LocalTime.of(12, 0), endTime = LocalTime.of(13, 0))
        runBlocking { sessions.createSession(UUID.randomUUID(), newPeriod) }
        awaitText("Review your timetable to get a recommendation.")
        awaitText("Review timetable")
        compose.onNodeWithText("You can skip", substring = true).assertDoesNotExist()
    }

    @Test fun coverageDialogRejectsAScheduleChangeWhileOpen() {
        runBlocking { seedSchedule() }
        val repo = RoomAttendanceForecastRepository(db)
        val store = TimetableCoverageStore()
        val engine = AttendanceIntelligence(repo, store, clock(now))
        val model = ManagementViewModel(subjects, calendars, timetable, sessions, sessions,
            RoomAttendanceSummaryRepository(db.sessions()), clock(now), engine)
        compose.setContent { AttendanceTheme { AttendanceApp(AttendanceViewModel(SavedStateHandle()), model) } }

        click("Plan attendance")
        click("Confirm coverage")
        runBlocking { sessions.createSession(UUID.randomUUID(), recurringSession(date.plusDays(2)).copy(periodId = null)) }
        awaitText("Expected future periods 2", substring = true)
        compose.onNode(hasText("Confirm coverage") and hasAnyAncestor(isDialog())).performClick()
        awaitText("The timetable changed. Review the dates again before confirming coverage.")
        compose.onNode(hasText("Cancel") and hasAnyAncestor(isDialog())).performClick()
        click("Confirm coverage")
        compose.onNode(hasText("Confirm coverage") and hasAnyAncestor(isDialog())).performClick()
        awaitText("Timetable confirmed through", substring = true)
    }

    @Test fun homeOpensPlanAndCoverageAndCancellationAreReflectedWithoutAnAttendanceWrite() {
        val tomorrow = date.plusDays(2)
        val future = recurringSession(tomorrow).copy(periodId = null)
        runBlocking {
            seedSchedule()
            val historical = recurringSession()
            sessions.createSession(UUID.randomUUID(), historical)
            sessions.recordAttendance(UUID.randomUUID(), historical.id, AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL))
            sessions.createSession(UUID.randomUUID(), future)
        }
        val engine = AttendanceIntelligence(RoomAttendanceForecastRepository(db), TimetableCoverageStore(), clock(now))
        val model = ManagementViewModel(subjects, calendars, timetable, sessions, sessions,
            RoomAttendanceSummaryRepository(db.sessions()), clock(now), engine)
        val calendar = AttendanceViewModel(SavedStateHandle())
        compose.setContent { AttendanceTheme { AttendanceApp(calendar, model) } }

        click("Plan attendance")
        awaitText("Timetable coverage unconfirmed")
        awaitText("Conditional", substring = true)
        click("Confirm coverage")
        compose.onNode(hasText("Confirm coverage") and hasAnyAncestor(isDialog())).performClick()
        awaitText("Timetable confirmed through", substring = true)
        click("Miss all available periods")
        awaitText("Selected attendance plan")
        awaitText("50% · 1/2 attended · Below 75%")
        assertNull(runBlocking { sessions.attendance(future.id) })

        runBlocking { sessions.cancelSession(UUID.randomUUID(), future.id, null) }
        awaitText("Schedule changed on", substring = true)
        click("Review schedule changes")
        awaitText("No upcoming periods are known for this date.")
        assertEquals(AttendanceStatus.CANCELLED, runBlocking { sessions.attendance(future.id)?.status })
    }

    private fun awaitText(label: String, substring: Boolean = false) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(label, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun click(label: String) {
        awaitText(label)
        compose.onNodeWithText(label).performScrollTo().performClick()
    }
}
