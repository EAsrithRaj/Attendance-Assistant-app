package com.asrith.attendance.data

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteConstraintException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.backup.*
import com.asrith.attendance.data.demo.DEMO_DATABASE_NAME
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.local.entity.GpsAttemptEntity
import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.SemesterDayKind
import com.asrith.attendance.domain.model.SemesterDayOverride
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.repository.AttendanceDecision
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceBackupTest : PersistenceFixture() {
    private val password = "curriculum-forecast".toCharArray()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val directory = File(context.cacheDir, "backup-test-${UUID.randomUUID()}")
    private val prefix = directory.name
    private val names = mutableSetOf<String>()
    private val testContext = object : ContextWrapper(context) {
        override fun getSharedPreferences(name: String, mode: Int) =
            context.getSharedPreferences("$prefix-$name".also { names.add(it) }, mode)

        override fun deleteSharedPreferences(name: String) = context.deleteSharedPreferences("$prefix-$name")
    }
    private val generations = PersonalWorkspaceFiles(testContext, File(directory, "personal"))
    private val original get() = generations.active()
    private var failSwitch = false
    private var demoOpen = false
    private var activations = 0
    private val service = WorkspaceBackup(generations, { generations.active() to db }, { demoOpen }, {
        if (failSwitch) throw IOException("Simulated failure before activation")
        BackupPreferences.keepLocalDeliveryHistory(generations.active(), it)
        generations.activate(it)
        activations++
    }, clock(now))

    @After fun cleanupBackups() {
        for (name in names) context.deleteSharedPreferences(name)
        directory.deleteRecursively()
        password.fill('\u0000')
    }

    @Test fun populatedBackupRestoresAuditGpsScheduleAndValidatedSettingsAndLeavesDemoAlone() = runBlocking<Unit> {
        seedSchedule()
        val origin = original
        val personal = AttendanceWorkspace(db, clock(now), origin.preferences(COVERAGE_PREFERENCES))
        val session = recurringSession()
        val initial = UUID.randomUUID()
        val marked = AttendanceDecision(AttendanceStatus.UNVERIFIED, VerificationMethod.GPS)
        sessions.createSession(UUID.randomUUID(), session)
        val receipt = sessions.recordAttendance(initial, session.id, marked)
        val recordId = requireNotNull(receipt.attendanceRecordId)
        sessions.correctAttendance(UUID.randomUUID(), session.id, 1,
            AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL), "Reviewed")
        val historical = gps(session.id, "INSIDE")
        val interrupted = gps(null, "RUNNING")
        db.gpsAttempts().insert(historical)
        db.gpsAttempts().insert(interrupted)
        val horizon = date.plusDays(4)
        val reviewed = requireNotNull(personal.intelligence.observe(semester.id, flowOf(now)).first()).forecast
        personal.intelligence.confirm(reviewed, horizon)
        calendars.saveDayOverride(SemesterDayOverride(semester.id, horizon, SemesterDayKind.HOLIDAY, null, "College closed"))
        val originalSnapshot = personal.forecasts.read(semester.id)
        val history = sessions.history(recordId)
        origin.preferences(GPS_PREFERENCES).edit().putInt("college_lat_e5", 1_750_000).putInt("college_lon_e5", 7_850_000)
            .putInt("radius_m", 200).putBoolean("enabled", true).putBoolean("auto_present", true)
            .putString("version", "previous-plan").commit()
        origin.preferences(DAILY_PREFERENCES).edit().putBoolean("enabled", true).putInt("minute", 1110)
            .putBoolean("handled-${date.plusDays(1)}", true).commit()
        check(directory.exists() || directory.mkdirs())
        val demo = DemoDataStore(context, clock(now), semester.zoneId, File(directory, DEMO_DATABASE_NAME))
        try {
            demo.open()
            val demoRepositories = requireNotNull(demo.state.value.workspace)
            val demoSem = demoRepositories.calendar.observeSemesters().first().single()
            val demoBefore = demoRepositories.forecasts.read(demoSem.id)
            val saved = export()
            val preview = service.prepare({ saved.inputStream() }, password)
            assertEquals(1, preview.counts["attendance_revisions"])
            assertEquals(2, preview.counts["gps_verification_attempts"])
            assertEquals(now, preview.createdAt)
            assertNull(generations.active().id)
            demoOpen = true
            dbRejects<BackupException> { service.restore(preview) }
            demoOpen = false
            service.restore(preview)
            assertEquals(1, activations)
            assertEquals(demoBefore, demoRepositories.forecasts.read(demoSem.id))
            val reopened = PersonalWorkspaceFiles(testContext, File(directory, "personal")).active()
            assertEquals(preview.staged.id, reopened.id)
            val restoredDb = AttendanceDatabase.open(testContext, reopened.database)
            try {
                val restored = AttendanceWorkspace(restoredDb, clock(now), reopened.preferences(COVERAGE_PREFERENCES))
                assertEquals(originalSnapshot, restored.forecasts.read(semester.id))
                assertEquals(history, restored.sessions.history(recordId))
                assertEquals(receipt, restored.sessions.recordAttendance(initial, session.id, marked))
                assertEquals(historical, restoredDb.gpsAttempts().get(historical.id))
                assertEquals("SKIPPED", restoredDb.gpsAttempts().get(interrupted.id)?.state)
                assertEquals("SUPPRESSED", restoredDb.gpsAttempts().get(interrupted.id)?.alertState)
                val settings = reopened.preferences(GPS_PREFERENCES)
                assertEquals(1_750_000, settings.getInt("college_lat_e5", 0))
                assertTrue(settings.getBoolean("auto_present", false))
                assertNotEquals("previous-plan", settings.getString("version", null))
                assertEquals(1110, reopened.preferences(DAILY_PREFERENCES).getInt("minute", 0))
                assertTrue(reopened.preferences(DAILY_PREFERENCES).getBoolean("enabled", false))
                assertTrue(reopened.preferences(DAILY_PREFERENCES).getBoolean("handled-${date.plusDays(1)}", false))
                val coverage = requireNotNull(restored.intelligence.observe(semester.id, flowOf(now)).first())
                assertEquals(horizon.minusDays(1), coverage.confirmedThrough)
                assertEquals(horizon, coverage.invalidatedOn)
                dbRejects<SQLiteConstraintException> {
                    restoredDb.openHelper.writableDatabase.execSQL("DELETE FROM attendance_revisions")
                }
            } finally {
                restoredDb.close()
            }
        } finally {
            demo.exit()
            demo.remove()
        }
    }

    @Test fun invalidExportPasswordDoesNotOpenATruncatingDestination() = runBlocking<Unit> {
        var opened = false
        dbRejects<BackupException> {
            service.export({ opened = true; ByteArrayOutputStream() }, CharArray(7))
        }
        assertFalse(opened)
    }

    @Test fun oldOversizedSemesterCannotProduceAnUnrestorableBackup() = runBlocking<Unit> {
        seedSchedule()
        // Older builds allowed terms that exceed the backup format's date limit.
        db.openHelper.writableDatabase.execSQL("UPDATE semesters SET endDate = startDate + 3661")
        var opened = false
        dbRejects<BackupException> {
            service.export({ opened = true; ByteArrayOutputStream() }, password)
        }
        assertFalse(opened)
        assertEquals(date.plusDays(3661), calendars.semester(semester.id)?.endDate)
    }

    @Test fun exportEnforcesTheRestoreRowLimitAcrossTables() = runBlocking<Unit> {
        calendars.saveSemester(semester)
        db.openHelper.writableDatabase.execSQL("""
            WITH RECURSIVE ids(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM ids WHERE n < 100000)
            INSERT INTO subjects (id, name, isActive)
            SELECT printf('00000000-0000-0000-0000-%012d', n), 'Subject', 1 FROM ids
        """.trimIndent())
        var opened = false
        dbRejects<BackupException> {
            service.export({ opened = true; ByteArrayOutputStream() }, password)
        }
        assertFalse(opened)
    }

    @Test fun rejectsCorruptionWrongPasswordAndUnsupportedFormatOrSchema() = runBlocking<Unit> {
        seedSchedule()
        val saved = export()
        dbRejects<BackupException> { service.prepare({ saved.inputStream() }, "wrong-password".toCharArray()) }
        val damaged = saved.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        dbRejects<BackupException> { service.prepare({ damaged.inputStream() }, password) }
        val futureFormat = saved.copyOf().apply { this[4] = 2 }
        dbRejects<BackupException> { service.prepare({ futureFormat.inputStream() }, password) }
        val futureSchema = decode(saved).put("schemaVersion", 4)
        dbRejects<BackupException> { prepare(futureSchema) }
        assertNull(generations.active().id)
        assertEquals(0, activations)
    }

    @Test fun rejectsMissingFieldsDuplicatesAndAuditGapsBeforeActivation() = runBlocking<Unit> {
        seedSchedule()
        val session = recurringSession()
        sessions.createSession(UUID.randomUUID(), session)
        sessions.recordAttendance(UUID.randomUUID(), session.id, AttendanceDecision(AttendanceStatus.ABSENT, VerificationMethod.MANUAL))
        val saved = export()
        val missing = decode(saved)
        missing.getJSONObject("tables").getJSONArray("subjects").getJSONObject(0).remove("name")
        dbRejects<BackupException> { prepare(missing) }
        val repeated = decode(saved)
        val periods = repeated.getJSONObject("tables").getJSONArray("class_sessions")
        val sameOccurrence = JSONObject(periods.getJSONObject(0).toString()).put("id", UUID.randomUUID().toString())
        periods.put(sameOccurrence)
        dbRejects<BackupException> { prepare(repeated) }
        val gap = decode(saved)
        gap.getJSONObject("tables").getJSONArray("attendance_records").getJSONObject(0).put("revisionNumber", 2)
        dbRejects<BackupException> { prepare(gap) }
        assertNull(generations.active().id)
        assertEquals(AttendanceStatus.ABSENT, sessions.attendance(session.id)?.status)
    }

    @Test fun olderSchemasAndInterruptedActivationLeaveOriginalRecoverable() = runBlocking<Unit> {
        seedSchedule()
        val saved = export()
        val v1 = decode(saved).put("schemaVersion", 1).put("settings", JSONObject())
        v1.getJSONObject("tables").apply {
            remove("gps_verification_attempts")
            remove("schedule_day_revisions")
        }
        val old = prepare(v1)
        assertEquals(1, old.schemaVersion)
        service.discard(old)
        assertFalse(File(old.staged.database).exists())
        val v2 = decode(saved).put("schemaVersion", 2)
        v2.getJSONObject("tables").remove("schedule_day_revisions")
        val preview = prepare(v2)
        failSwitch = true
        dbRejects<IOException> { service.restore(preview) }
        assertNull(generations.active().id)
        assertEquals(listOf(subject), subjects.observeSubjects().first())
        failSwitch = false
        service.restore(preview)
        assertEquals(preview.staged.id, generations.active().id)
        dbRejects<BackupException> { service.restore(preview) }
    }

    private fun gps(sessionId: UUID?, state: String) = GpsAttemptEntity(
        UUID.randomUUID(), semester.id, date, period.id, sessionId ?: UUID.randomUUID(), sessionId,
        "plan", "setup", now.toEpochMilli(), now.plusSeconds(600).toEpochMilli(), now.minusSeconds(600).toEpochMilli(),
        8, 1, 150, state = state, startedAt = now.toEpochMilli(), startedElapsedMillis = 12,
        finishedAt = now.takeIf { state == "INSIDE" }?.let(Instant::toEpochMilli), distanceMetres = 23,
        accuracyMetres = 5, fixAgeSeconds = 1, alertState = if (state == "INSIDE") "NONE" else "CLAIMED",
    )

    private suspend fun export() = ByteArrayOutputStream().also { output -> service.export({ output }, password) }.toByteArray()
    private fun decode(bytes: ByteArray) = BackupFormat.read(bytes.inputStream(), password)
    private suspend fun prepare(document: JSONObject) = service.prepare({
        ByteArrayOutputStream().also { BackupFormat.write({ it }, password, document) }.toByteArray().inputStream()
    }, password)
}
