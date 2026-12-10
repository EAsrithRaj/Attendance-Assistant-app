package com.asrith.attendance.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.demo.DEMO_DATABASE_NAME
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.Subject
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DemoDataStoreTest {
    @Test fun demoSeedsOnceAndRemovalLeavesPersonalFilesAndResultsIntact() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "demo-test-${UUID.randomUUID()}").apply { check(mkdir()) }
        val demoFile = File(directory, DEMO_DATABASE_NAME)
        val personalFile = File(directory, "attendance.db")
        val now = Instant.parse("2027-01-05T12:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val zone = ZoneId.of("UTC")
        val date = LocalDate.now(clock)
        val demo = DemoDataStore(context, clock, zone, demoFile)
        val personalDB = AttendanceDatabase.open(context, personalFile.absolutePath)
        try {
            val personal = AttendanceWorkspace(personalDB, clock)
            val subject = Subject(UUID.randomUUID(), "My optics class", "PH101", true)
            val term = Semester(UUID.randomUUID(), "My semester", date.minusDays(7), date.plusDays(28), date.plusDays(35), zone)
            personal.subjects.saveSubject(subject)
            personal.calendar.saveSemester(term)
            val classSession = ClassSession(UUID.randomUUID(), term.id, subject.id, null, date.minusDays(1),
                LocalTime.of(9, 0), LocalTime.of(10, 0), null)
            personal.sessions.saveManualAttendance(UUID.randomUUID(), classSession, null, AttendanceStatus.PRESENT)

            assertFalse(demo.state.value.available)
            listOf(async { demo.open() }, async { demo.open() }).awaitAll()
            val sample = requireNotNull(demo.state.value.workspace)
            val sampleSemester = sample.calendar.observeSemesters().first().single()
            val originalSample = sample.sessions.observeAttendance(sampleSemester.id, sampleSemester.startDate, date).first()
            assertEquals(7, sample.subjects.observeSubjects().first().size)
            assertEquals(15, sample.timetable.observePeriods(sampleSemester.id).first().size)
            assertEquals(60, originalSample.size)
            assertEquals(setOf(AttendanceStatus.PRESENT, AttendanceStatus.ABSENT, AttendanceStatus.UNVERIFIED), originalSample.map { it.status }.toSet())
            assertEquals(3, sample.timetable.scheduledRevisions(sampleSemester.id, date.plusDays(1)).size)
            assertEquals(listOf(subject), personal.subjects.observeSubjects().first())
            assertEquals(listOf(term), personal.calendar.observeSemesters().first())

            demo.exit()
            assertNull(demo.state.value.workspace)
            assertTrue(DemoDataStore(context, clock, zone, demoFile).state.value.available)
            val reopened = AttendanceDatabase.open(context, demoFile.absolutePath)
            try {
                val reloaded = AttendanceWorkspace(reopened, clock)
                assertEquals(originalSample, reloaded.sessions.observeAttendance(sampleSemester.id, sampleSemester.startDate, date).first())
            } finally {
                reopened.close()
            }

            demo.open()
            assertEquals(originalSample, requireNotNull(demo.state.value.workspace).sessions
                .observeAttendance(sampleSemester.id, sampleSemester.startDate, date).first())
            demo.exit()
            demo.remove()
            assertFalse(demoFile.exists())
            assertFalse(demo.state.value.available)
            assertEquals(AttendanceStatus.PRESENT, personal.sessions.attendance(classSession.id)?.status)
            assertEquals(listOf(term), personal.calendar.observeSemesters().first())

            val restartedPersonal = AttendanceDatabase.open(context, personalFile.absolutePath)
            try {
                assertEquals(AttendanceStatus.PRESENT, AttendanceWorkspace(restartedPersonal, clock).sessions.attendance(classSession.id)?.status)
            } finally { restartedPersonal.close() }
        } finally {
            demo.exit()
            demo.remove()
            personalDB.close()
            SQLiteDatabase.deleteDatabase(personalFile)
            directory.delete()
        }
    }
}
