package com.asrith.attendance.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.local.DatabaseConstraints
import com.asrith.attendance.data.repository.RoomSemesterCalendarRepository
import com.asrith.attendance.data.repository.RoomSessionAttendanceRepository
import com.asrith.attendance.data.repository.RoomSubjectRepository
import com.asrith.attendance.data.repository.RoomTimetableRepository
import com.asrith.attendance.domain.model.*
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import org.junit.After
import org.junit.Before

abstract class PersistenceFixture(private val composeTest: Boolean = false) {
    internal lateinit var db: AttendanceDatabase
    internal lateinit var subjects: RoomSubjectRepository
    internal lateinit var calendars: RoomSemesterCalendarRepository
    internal lateinit var timetable: RoomTimetableRepository
    internal lateinit var sessions: RoomSessionAttendanceRepository
    internal val now: Instant = Instant.parse("2027-01-05T10:00:00Z")
    internal val date: LocalDate = LocalDate.of(2027, 1, 4)
    internal val subject = Subject(UUID.randomUUID(), "Algorithms", null, true)
    internal val semester = Semester(UUID.randomUUID(), "Spring", date, date.plusWeeks(4), date.plusWeeks(5), ZoneId.of("Asia/Kolkata"))
    internal val period = TimetablePeriod(UUID.randomUUID(), semester.id, subject.id)
    internal val revision = TimetablePeriodRevision(
        period.id, date, date.plusWeeks(2), DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(10, 0), "101",
    )

    @Before fun openDatabase() {
        db = Room.inMemoryDatabaseBuilder<AttendanceDatabase>(ApplicationProvider.getApplicationContext())
            .addCallback(DatabaseConstraints)
            .allowMainThreadQueries()
            .apply {
                // Robolectric's paused UI clock does not track Room's query pool.
                // Keep real asynchronous dispatch on Android and in the repository race tests.
                if (composeTest && System.getProperty("java.vm.name") != "Dalvik") {
                    setQueryExecutor { it.run() }
                }
            }
            .build()
        subjects = RoomSubjectRepository(db)
        calendars = RoomSemesterCalendarRepository(db)
        timetable = RoomTimetableRepository(db, clock(now))
        sessions = RoomSessionAttendanceRepository(db, clock(now))
    }

    @After fun closeDatabase() {
        db.close()
    }

    internal fun clock(at: Instant): Clock = Clock.fixed(at, ZoneOffset.UTC)

    internal suspend fun seedSchedule() {
        subjects.saveSubject(subject)
        calendars.saveSemester(semester)
        timetable.createPeriod(period, revision)
    }

    internal fun recurringSession(on: LocalDate = date) = ClassSession(
        UUID.randomUUID(), semester.id, subject.id, period.id, on, revision.startTime, revision.endTime, revision.roomNumber,
    )
}

internal suspend inline fun <reified T : Throwable> dbRejects(noinline action: suspend () -> Unit) {
    try {
        action()
    } catch (failure: Throwable) {
        if (failure is T) return
        throw failure
    }
    throw AssertionError("Expected ${T::class.java.simpleName}")
}
