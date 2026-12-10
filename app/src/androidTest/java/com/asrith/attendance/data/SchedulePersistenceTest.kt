package com.asrith.attendance.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.local.DatabaseConstraints
import com.asrith.attendance.data.mapper.toEntity
import com.asrith.attendance.data.repository.RoomSubjectRepository
import com.asrith.attendance.domain.model.SemesterDayKind
import com.asrith.attendance.domain.model.SemesterDayOverride
import com.asrith.attendance.domain.repository.PersistenceConflict
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SchedulePersistenceTest : PersistenceFixture() {
    @Test fun versionOneDatabaseRetainsDataWhenReopened() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "room-v1-test-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder<AttendanceDatabase>(context, name).addCallback(DatabaseConstraints).build()
        try {
            val first = open()
            try {
                RoomSubjectRepository(first).saveSubject(subject)
            } finally {
                first.close()
            }
            val reopened = open()
            try {
                assertEquals(subject, RoomSubjectRepository(reopened).subject(subject.id))
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun sqliteRejectsOverlappingAndOutOfBoundsRevisions() = runBlocking<Unit> {
        seedSchedule()
        val adjacent = revision.copy(effectiveFrom = date.plusWeeks(2), effectiveUntilExclusive = date.plusWeeks(3))
        db.timetable().insertRevision(adjacent.toEntity())
        dbRejects<SQLiteConstraintException> { db.timetable().insertRevision(adjacent.copy(effectiveFrom = date.plusDays(1)).toEntity()) }
        dbRejects<SQLiteConstraintException> {
            db.timetable().insertRevision(adjacent.copy(effectiveFrom = date.plusWeeks(3), effectiveUntilExclusive = semester.endDate).toEntity())
        }
        dbRejects<SQLiteConstraintException> {
            db.timetable().insertRevision(adjacent.copy(
                effectiveFrom = date.plusWeeks(3), effectiveUntilExclusive = date.plusWeeks(4), endTime = adjacent.startTime,
            ).toEntity())
        }
        assertEquals(adjacent.toEntity(), db.timetable().revisionOn(period.id, adjacent.effectiveFrom))
    }

    @Test fun semesterExtensionKeepsRevisionBoundsAndConflictingShorteningRollsBack() = runBlocking<Unit> {
        seedSchedule()
        val extended = semester.copy(lastInstructionalDate = semester.lastInstructionalDate.plusDays(2))
        calendars.saveSemester(extended)
        dbRejects<SQLiteConstraintException> { calendars.saveSemester(extended.copy(lastInstructionalDate = date)) }
        dbRejects<SQLiteConstraintException> { calendars.saveSemester(extended.copy(id = UUID.randomUUID())) }
        assertEquals(extended, calendars.semester(semester.id))
        assertNull(db.timetable().revisionOn(period.id, revision.effectiveUntilExclusive))
    }

    @Test fun calendarOverridesSelectWeekdayAndAllowExamsAfterTeaching() = runBlocking<Unit> {
        seedSchedule()
        val saturday = date.plusDays(5)
        val special = SemesterDayOverride(semester.id, saturday, SemesterDayKind.SPECIAL_WORKING, DayOfWeek.MONDAY, null)
        calendars.saveDayOverride(special)
        assertEquals(listOf(revision), timetable.scheduledRevisions(semester.id, saturday))
        calendars.saveDayOverride(special.copy(kind = SemesterDayKind.HOLIDAY, followWeekday = null))
        assertTrue(timetable.scheduledRevisions(semester.id, saturday).isEmpty())
        calendars.saveDayOverride(special.copy(date = semester.endDate, kind = SemesterDayKind.EXAM, followWeekday = null))
        dbRejects<SQLiteConstraintException> { calendars.saveSemester(semester.copy(endDate = semester.endDate.minusDays(1))) }
        calendars.removeDayOverride(semester.id, saturday)
        assertTrue(timetable.scheduledRevisions(semester.id, saturday).isEmpty())
    }

    @Test fun futureTimetableChangesKeepPastSessionsAndLockTheSemesterTimezone() = runBlocking<Unit> {
        seedSchedule()
        calendars.saveSemester(semester.copy(zoneId = ZoneId.of("UTC")))
        val saved = recurringSession()
        sessions.createSession(UUID.randomUUID(), saved)
        val revised = revision.copy(effectiveFrom = date.plusWeeks(1), startTime = LocalTime.of(9, 15))
        timetable.revisePeriod(revised)
        assertEquals(saved, sessions.session(saved.id))
        assertEquals(revised.startTime, timetable.scheduledRevisions(semester.id, revised.effectiveFrom).single().startTime)
        dbRejects<SQLiteConstraintException> { calendars.saveSemester(semester.copy(zoneId = ZoneId.of("Asia/Tokyo"))) }
        dbRejects<SQLiteConstraintException> {
            calendars.saveSemester(semester.copy(zoneId = ZoneId.of("UTC"), startDate = date.plusDays(1)))
        }
        assertEquals(ZoneId.of("UTC"), calendars.semester(semester.id)?.zoneId)
    }

    @Test fun activeFutureSessionsRequireReconciliationBeforeScheduleChanges() = runBlocking<Unit> {
        seedSchedule()
        val future = recurringSession(date.plusWeeks(1))
        sessions.createSession(UUID.randomUUID(), future)
        val change = revision.copy(effectiveFrom = future.date, startTime = LocalTime.of(9, 15))
        dbRejects<PersistenceConflict> { timetable.revisePeriod(change) }
        val holiday = SemesterDayOverride(semester.id, future.date, SemesterDayKind.HOLIDAY, null, null)
        dbRejects<PersistenceConflict> { calendars.saveDayOverride(holiday) }
        sessions.cancelSession(UUID.randomUUID(), future.id, expectedRevision = null)
        dbRejects<PersistenceConflict> { timetable.endRevision(period.id, future.date) }
        calendars.saveDayOverride(holiday)
        timetable.revisePeriod(change)
        assertEquals(future, sessions.session(future.id))
    }

    @Test fun unusedFutureRevisionCanBeWithdrawnBeforeShorteningSemester() = runBlocking<Unit> {
        seedSchedule()
        val futureStart = date.plusWeeks(1)
        val later = revision.copy(effectiveFrom = futureStart, effectiveUntilExclusive = date.plusWeeks(3))
        timetable.revisePeriod(later)
        timetable.endRevision(period.id, futureStart)
        val shortened = semester.copy(lastInstructionalDate = futureStart.minusDays(1))
        calendars.saveSemester(shortened)
        assertEquals(shortened, calendars.semester(semester.id))
        assertEquals(futureStart, db.timetable().revisionOn(period.id, date)?.effectiveUntilExclusive)
        assertNull(db.timetable().revisionOn(period.id, futureStart))
    }
}
