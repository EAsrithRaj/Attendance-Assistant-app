package com.asrith.attendance.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.demo.DEMO_DATABASE_NAME
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.data.repository.RoomTimetableImportRepository
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.repository.AttendanceDecision
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.timetable.*
import java.io.File
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimetableImportPersistenceTest : PersistenceFixture() {
    private val importer get() = RoomTimetableImportRepository(db, subjects, timetable, clock(now))
    private val effective get() = date.plusWeeks(1)
    private val newSubject = ImportSubject.New("Circuit Design", "EE201")

    @Test fun addIsReadOnlyUntilConfirmationAndConcurrentDuplicateSavesAreIdempotent() = runBlocking<Unit> {
        seedSchedule()
        val first = row(10, 11, newSubject)
        val second = row(11, 12, ImportSubject.New("Circuit Design", null))
        val request = command(TimetableImportMode.ADD, first, second, first.copy(id = UUID.randomUUID()))
        val review = importer.review(request)
        assertEquals(2, review.written.size)
        assertEquals(1, review.newSubjects.size)
        assertEquals(1, review.alreadyScheduled)
        assertEquals(listOf(subject), subjects.observeSubjects().first())
        assertEquals(listOf(revision), timetable.scheduledRevisions(semester.id, effective))
        val saves = listOf(async { importer.save(review) }, async { importer.save(review) }).map { it.await() }
        assertEquals(listOf(false, true), saves.sorted())
        assertEquals(2, subjects.observeSubjects().first().size)
        assertEquals(3, timetable.scheduledRevisions(semester.id, effective).size)
        assertFalse(importer.review(request).hasChanges)
    }

    @Test fun replacementShowsLaterChangesAndKeepsPastCoverageSnapshotsAndAttendanceHistory() = runBlocking<Unit> {
        seedSchedule()
        val historical = recurringSession()
        sessions.createSession(UUID.randomUUID(), historical)
        sessions.recordAttendance(UUID.randomUUID(), historical.id, AttendanceDecision(AttendanceStatus.ABSENT, VerificationMethod.MANUAL))
        sessions.correctAttendance(UUID.randomUUID(), historical.id, 1L, AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL))
        val attendance = requireNotNull(sessions.attendance(historical.id))
        val history = sessions.history(attendance.id)
        timetable.revisePeriod(revision.copy(
            effectiveFrom = date.plusWeeks(2), effectiveUntilExclusive = semester.lastInstructionalDate.plusDays(1),
            startTime = LocalTime.of(10, 0), endTime = LocalTime.of(11, 0),
        ))
        val replacement = row(13, 14, ImportSubject.Existing(subject.id))
        val preview = importer.review(command(TimetableImportMode.REPLACE, replacement))
        assertEquals(2, preview.before.size)
        assertEquals(2, preview.ended.size)
        assertEquals(period.id, preview.after.single().revision.periodId)
        assertEquals(revision.roomNumber, preview.after.single().revision.roomNumber)
        assertTrue(importer.save(preview))
        assertFalse(importer.save(preview))
        assertEquals(revision.copy(effectiveUntilExclusive = effective), timetable.scheduledRevisions(semester.id, date).single())
        assertEquals(LocalTime.of(13, 0), timetable.scheduledRevisions(semester.id, effective).single().startTime)
        assertEquals(historical, sessions.session(historical.id))
        assertEquals(attendance, sessions.attendance(historical.id))
        assertEquals(history, sessions.history(attendance.id))
    }

    @Test fun staleReplacementWithNewSavedSessionWritesNothing() = runBlocking<Unit> {
        seedSchedule()
        val request = command(TimetableImportMode.REPLACE, row(13, 14, newSubject))
        val preview = importer.review(request)
        val saved = recurringSession(effective)
        sessions.createSession(UUID.randomUUID(), saved)
        sessions.cancelSession(UUID.randomUUID(), saved.id, null)
        dbRejects<PersistenceConflict> { importer.save(preview) }
        assertEquals(listOf(subject), subjects.observeSubjects().first())
        assertEquals(listOf(revision), timetable.scheduledRevisions(semester.id, effective))
        assertEquals(saved, sessions.session(saved.id))
        assertEquals(AttendanceStatus.CANCELLED, sessions.attendance(saved.id)?.status)
    }

    @Test fun addRevalidatesConcurrentTimetableEditsAndDetectsOverlaps() = runBlocking<Unit> {
        seedSchedule()
        val request = command(TimetableImportMode.ADD, row(10, 11, newSubject))
        val review = importer.review(request)
        val extra = period.copy(id = UUID.randomUUID())
        timetable.createPeriod(extra, revision.copy(
            periodId = extra.id, effectiveFrom = effective, startTime = LocalTime.of(10, 30), endTime = LocalTime.of(11, 30),
        ))
        dbRejects<PersistenceConflict> { importer.save(review) }
        assertEquals(listOf(subject), subjects.observeSubjects().first())
        val allowed = request.copy(rows = request.rows.map { it.copy(allowOverlap = true) })
        assertTrue(importer.save(importer.review(allowed)))
        assertEquals(3, timetable.scheduledRevisions(semester.id, effective).size)
    }

    @Test fun lateRoomFailureRollsBackNewSubjectsEndedRevisionsAndInsertedPeriods() = runBlocking<Unit> {
        seedSchedule()
        val preview = importer.review(command(TimetableImportMode.REPLACE, row(13, 14, newSubject),
            row(14, 15, ImportSubject.New("Design Studio", "DS201"))))
        db.openHelper.writableDatabase.execSQL("""
            CREATE TRIGGER reject_import_test BEFORE INSERT ON timetable_period_revisions
            WHEN NEW.startTime = 840 BEGIN SELECT RAISE(ABORT, 'test rollback'); END
        """.trimIndent())
        dbRejects<SQLiteConstraintException> { importer.save(preview) }
        assertEquals(listOf(subject), subjects.observeSubjects().first())
        assertEquals(listOf(period), timetable.observePeriods(semester.id).first())
        assertEquals(listOf(revision), timetable.scheduledRevisions(semester.id, effective))
    }

    @Test fun reviewedSubjectAssignmentIsRevalidatedAfterCatalogChanges() = runBlocking<Unit> {
        seedSchedule()
        val preview = importer.review(command(TimetableImportMode.ADD, row(10, 11, ImportSubject.Existing(subject.id))))
        subjects.deactivateSubject(subject.id)
        dbRejects<PersistenceConflict> { importer.save(preview) }
        assertEquals(listOf(revision), timetable.scheduledRevisions(semester.id, effective))
    }

    @Test fun personalImportLeavesThePopulatedDemoDatabaseIsolated() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "import-isolation-${UUID.randomUUID()}").apply { check(mkdir()) }
        val personalFile = File(directory, "attendance.db")
        val demoFile = File(directory, DEMO_DATABASE_NAME)
        val personalDb = AttendanceDatabase.open(context, personalFile.absolutePath)
        val demo = DemoDataStore(context, clock(now), ZoneOffset.UTC, demoFile)
        try {
            val personal = AttendanceWorkspace(personalDb, clock(now))
            personal.calendar.saveSemester(semester)
            demo.open()
            val sample = requireNotNull(demo.state.value.workspace)
            val demoTerm = sample.calendar.observeSemesters().first().single()
            val demoSubjects = sample.subjects.observeSubjects().first()
            val oldDemoPeriods = sample.timetable.observePeriods(demoTerm.id).first()
            val demoAttendance = sample.sessions.observeAttendance(demoTerm.id, demoTerm.startDate, demoTerm.endDate).first()
            assertTrue(demoAttendance.isNotEmpty())
            val personalImport = personal.timetableImport
            val review = personalImport.review(command(TimetableImportMode.ADD, row(10, 11, newSubject)))
            assertTrue(personalImport.save(review))
            assertEquals(listOf("Circuit Design"), personal.subjects.observeSubjects().first().map { it.name })
            assertEquals(demoSubjects, sample.subjects.observeSubjects().first())
            assertEquals(oldDemoPeriods, sample.timetable.observePeriods(demoTerm.id).first())
            assertEquals(demoAttendance, sample.sessions.observeAttendance(demoTerm.id, demoTerm.startDate, demoTerm.endDate).first())
        } finally {
            demo.exit()
            demo.remove()
            personalDb.close()
            SQLiteDatabase.deleteDatabase(personalFile)
            directory.delete()
        }
    }

    private fun row(start: Int, end: Int, selected: ImportSubject) = TimetableImportRow(
        UUID.randomUUID(), selected, DayOfWeek.MONDAY, LocalTime.of(start, 0), LocalTime.of(end, 0),
    )

    private fun command(mode: TimetableImportMode, vararg rows: TimetableImportRow) =
        TimetableImportRequest(UUID.randomUUID(), semester.id, effective, mode, rows.toList())
}
