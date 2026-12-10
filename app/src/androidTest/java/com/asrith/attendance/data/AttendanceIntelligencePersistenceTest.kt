package com.asrith.attendance.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.repository.AttendanceIntelligence
import com.asrith.attendance.data.repository.ForecastState
import com.asrith.attendance.data.repository.RoomAttendanceForecastRepository
import com.asrith.attendance.data.repository.RoomTimetableImportRepository
import com.asrith.attendance.data.repository.TimetableCoverageStore
import com.asrith.attendance.domain.attendance.AttendanceProjection
import com.asrith.attendance.domain.attendance.AttendanceScenario
import com.asrith.attendance.domain.attendance.PlannedAttendance
import com.asrith.attendance.domain.attendance.TimetableCoverage
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.SemesterDayKind
import com.asrith.attendance.domain.model.SemesterDayOverride
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.repository.AttendanceDecision
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.timetable.*
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AttendanceIntelligencePersistenceTest : PersistenceFixture() {
    private val repository get() = RoomAttendanceForecastRepository(db)

    @Test fun editThenReverseBetweenObservationsInvalidatesOnlyItsDateAndStalesThePlan() = runBlocking<Unit> {
        seedSchedule()
        val target = date.plusWeeks(1)
        val store = TimetableCoverageStore()
        val engine = AttendanceIntelligence(repository, store, clock(now))
        val reviewed = requireNotNull(engine.observe(semester.id, flowOf(now)).first()).forecast
        engine.confirm(reviewed, target.plusDays(1))
        val plan = AttendanceScenario.forDate(reviewed, target).chooseDay(target, PlannedAttendance.MISS)
        calendars.saveDayOverride(SemesterDayOverride(semester.id, target, SemesterDayKind.HOLIDAY, null, null))
        calendars.removeDayOverride(semester.id, target)
        val changed = requireNotNull(engine.observe(semester.id, flowOf(now)).first())
        assertEquals(reviewed.remaining, changed.forecast.remaining)
        assertTrue(plan.isStale(changed.forecast))
        assertEquals(target, changed.invalidatedOn)
        assertEquals(target.minusDays(1), changed.confirmedThrough)
        val validDays = store.observe(semester.id).first().reconcile(changed.forecast).reviewedDays
        assertTrue(target.minusDays(1) in validDays)
        assertTrue(target.plusDays(1) in validDays)
        assertFalse(target in validDays)
    }

    @Test fun importInvalidatesOneDateAndARollbackPreservesScheduleAndCoverage() = runBlocking<Unit> {
        seedSchedule()
        val target = semester.lastInstructionalDate.minusDays(1)
        val importer = RoomTimetableImportRepository(db, subjects, timetable, clock(now))
        val engine = AttendanceIntelligence(repository, TimetableCoverageStore(), clock(now))
        val initial = requireNotNull(engine.observe(semester.id, flowOf(now)).first()).forecast
        val coverage = TimetableCoverage.confirm(initial, target.plusDays(1))
        engine.confirm(initial, target.plusDays(1))
        fun row(day: LocalDate) = TimetableImportRow(UUID.randomUUID(), ImportSubject.Existing(subject.id), day.dayOfWeek,
            LocalTime.of(13, 0), LocalTime.of(14, 0))
        fun request(vararg days: LocalDate) = TimetableImportRequest(UUID.randomUUID(), semester.id, target,
            TimetableImportMode.ADD, days.map(::row))

        val failed = importer.review(request(target, target.plusDays(1)))
        db.openHelper.writableDatabase.execSQL("""
            CREATE TRIGGER reject_second_coverage_day BEFORE INSERT ON schedule_day_revisions
            WHEN NEW.date = ${target.plusDays(1).toEpochDay()} BEGIN SELECT RAISE(ABORT, 'coverage failure'); END
        """.trimIndent())
        val before = repository.read(semester.id)
        dbRejects<SQLiteConstraintException> { importer.save(failed) }
        assertEquals(before, repository.read(semester.id))
        assertEquals(target.plusDays(1), engine.observe(semester.id, flowOf(now)).first()?.confirmedThrough)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_second_coverage_day")

        assertTrue(importer.save(importer.review(request(target))))
        val changed = requireNotNull(engine.observe(semester.id, flowOf(now)).first())
        assertEquals(target, changed.invalidatedOn)
        assertEquals(coverage.reviewedDays - target, coverage.reconcile(changed.forecast).reviewedDays)
        assertEquals(target.minusDays(1), changed.confirmedThrough)
    }

    @Test fun liveClockCrossesStartEndAndSemesterLocalMidnight() = runBlocking<Unit> {
        seedSchedule()
        val day = date.plusDays(1)
        val scheduled = recurringSession(day).copy(periodId = null, startTime = LocalTime.of(18, 0), endTime = LocalTime.of(19, 0))
        val recorded = scheduled.copy(id = UUID.randomUUID(), startTime = LocalTime.of(20, 0), endTime = LocalTime.of(21, 0))
        sessions.createSession(UUID.randomUUID(), scheduled)
        sessions.createSession(UUID.randomUUID(), recorded)
        sessions.recordAttendance(UUID.randomUUID(), recorded.id, AttendanceDecision(AttendanceStatus.ABSENT, VerificationMethod.MANUAL))
        val ticks = MutableStateFlow(now)
        val engine = AttendanceIntelligence(repository, TimetableCoverageStore(), clock(now))
        val events = Channel<ForecastState>(Channel.UNLIMITED)
        val job = launch { engine.observe(semester.id, ticks).collect { if (it != null) events.send(it) } }
        try {
            val initial = events.await { it.forecast.premarked == 1 }
            val plan = AttendanceScenario.forDate(initial.forecast, day)
            assertEquals(0L, initial.forecast.current.absent)
            ticks.value = day.atTime(18, 0).atZone(semester.zoneId).toInstant()
            val started = events.await { it.forecast.inProgress == 1 }
            assertTrue(plan.isStale(started.forecast))
            ticks.value = day.atTime(21, 0).atZone(semester.zoneId).toInstant()
            val ended = events.await { it.forecast.current.absent == 1L }
            assertEquals(0, ended.forecast.premarked)
            assertEquals(1, ended.forecast.savedUnmarked)
            ticks.value = day.plusDays(1).atStartOfDay(semester.zoneId).toInstant()
            assertEquals(day.plusDays(1), events.await { it.forecast.today > day }.forecast.planningStart)
        } finally {
            job.cancel()
        }
    }

    @Test fun correctionsUpdateForecastAndCancellationInvalidatesCoverageAndPlan() = runBlocking<Unit> {
        seedSchedule()
        val historical = recurringSession()
        sessions.createSession(UUID.randomUUID(), historical)
        sessions.recordAttendance(UUID.randomUUID(), historical.id, AttendanceDecision(AttendanceStatus.UNVERIFIED, VerificationMethod.MANUAL))
        val target = date.plusWeeks(1)
        val store = TimetableCoverageStore()
        val engine = AttendanceIntelligence(repository, store, clock(now))
        val events = Channel<ForecastState>(Channel.UNLIMITED)
        val job = launch { engine.observe(semester.id, flowOf(now)).collect { if (it != null) events.send(it) } }
        try {
            val initial = events.await { it.forecast.unverified == 1 }
            assertNull(initial.confirmedThrough)
            assertNull(initial.forecast.current.meetsTarget)
            engine.confirm(initial.forecast, target.plusDays(1))
            val covered = events.await { it.confirmedThrough == target.plusDays(1) }
            val scenario = AttendanceScenario.forDate(covered.forecast, target).chooseDay(target, PlannedAttendance.MISS)
            assertEquals(AttendanceProjection(0, 2), scenario.evaluate(covered.forecast, covered.confirmedThrough)?.conservative)
            assertEquals(AttendanceStatus.UNVERIFIED, sessions.attendance(historical.id)?.status)

            sessions.correctAttendance(UUID.randomUUID(), historical.id, 1,
                AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL))
            val corrected = events.await { it.forecast.current.present == 1L }
            assertEquals(target.plusDays(1), corrected.confirmedThrough)
            assertFalse(scenario.isStale(corrected.forecast))

            val saved = recurringSession(target)
            sessions.createSession(UUID.randomUUID(), saved)
            sessions.cancelSession(UUID.randomUUID(), saved.id, null)
            val cancelled = events.await { it.invalidatedOn == target }
            assertEquals(target.minusDays(1), cancelled.confirmedThrough)
            assertNull(scenario.evaluate(cancelled.forecast, cancelled.confirmedThrough))
            assertTrue(scenario.rebase(cancelled.forecast).choices.isEmpty())
            assertEquals(AttendanceStatus.CANCELLED, sessions.attendance(saved.id)?.status)
        } finally {
            job.cancel()
        }
    }

    @Test fun personalCoveragePersistsAndDoesNotLeakIntoAnotherSemesterOrDemo() = runBlocking<Unit> {
        seedSchedule()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "test-coverage-${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            val engine = AttendanceIntelligence(repository, TimetableCoverageStore(prefs), clock(now))
            val state = requireNotNull(engine.observe(semester.id, flowOf(now)).first())
            val horizon = date.plusWeeks(1)
            engine.confirm(state.forecast, horizon)
            val restarted = AttendanceIntelligence(repository, TimetableCoverageStore(prefs), clock(now))
            assertEquals(horizon, restarted.observe(semester.id, flowOf(now)).first()?.confirmedThrough)
            assertTrue(TimetableCoverageStore(prefs).observe(UUID.randomUUID()).first().reviewedDays.isEmpty())
            val demo = AttendanceIntelligence(repository, TimetableCoverageStore(), clock(now))
            assertNull(demo.observe(semester.id, flowOf(now)).first()?.confirmedThrough)
            assertEquals(horizon, restarted.observe(semester.id, flowOf(now)).first()?.confirmedThrough)
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test fun confirmationRevalidatesAfterTheUserReviewsAnEarlierSnapshot() = runBlocking<Unit> {
        seedSchedule()
        val store = TimetableCoverageStore()
        val engine = AttendanceIntelligence(repository, store, clock(now))
        val review = requireNotNull(engine.observe(semester.id, flowOf(now)).first())
        val target = date.plusDays(2)
        sessions.createSession(UUID.randomUUID(), recurringSession(target).copy(periodId = null,
            startTime = LocalTime.of(8, 0), endTime = LocalTime.of(9, 0)))
        dbRejects<PersistenceConflict> { engine.confirm(review.forecast, target) }
        assertTrue(store.observe(semester.id).first().reviewedDays.isEmpty())
    }

    private suspend fun Channel<ForecastState>.await(condition: (ForecastState) -> Boolean): ForecastState =
        withTimeout(10_000) {
            var state = receive()
            while (!condition(state)) state = receive()
            state
        }
}
