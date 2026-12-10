package com.asrith.attendance.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.asrith.attendance.data.demo.DEMO_DATABASE_NAME
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.local.DatabaseConstraints
import com.asrith.attendance.domain.model.AttendanceStatus
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GpsMigrationTest {
    @Test fun migratesPopulatedPersonalV1File() = runBlocking<Unit> { migrate("attendance.db", "Personal", 3) }
    @Test fun migratesPopulatedDemoV1File() = runBlocking<Unit> { migrate(DEMO_DATABASE_NAME, "Demo", 7) }
    @Test fun migratesV2WithExistingGpsAttempt() = runBlocking<Unit> { migrate("attendance.db", "Personal", 3, from = 2) }

    private suspend fun migrate(name: String, label: String, count: Int, from: Int = 1) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.cacheDir, "gps-v1-${UUID.randomUUID()}").apply { check(mkdir()) }
        val file = File(directory, name)
        val semester = UUID.randomUUID()
        val subject = UUID.randomUUID()
        val period = UUID.randomUUID()
        val sessions = List(count) { UUID.randomUUID() }
        val records = List(count) { UUID.randomUUID() }
        val receipts = List(count) { UUID.randomUUID() }
        val gps = UUID.randomUUID()
        val date = LocalDate.of(2027, 1, 4)
        val day = date.toEpochDay()
        val created = 1_799_048_400_000L
        val changed = created + 1_000
        try {
            val originalTriggers = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context).name(file.absolutePath).callback(
                    object : SupportSQLiteOpenHelper.Callback(from) {
                        override fun onConfigure(db: SupportSQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            installSchema(db, from)
                            db.execSQL("INSERT INTO subjects VALUES (?, ?, ?, 1)", arrayOf(subject.toString(), "$label Algorithms", "CS101"))
                            db.execSQL("INSERT INTO semesters VALUES (?, ?, ?, ?, ?, 'Asia/Kolkata')",
                                arrayOf(semester.toString(), label, day, day + 28, day + 35))
                            db.execSQL("INSERT INTO timetable_periods VALUES (?, ?, ?)",
                                arrayOf(period.toString(), semester.toString(), subject.toString()))
                            db.execSQL("INSERT INTO timetable_period_revisions VALUES (?, ?, ?, 1, 540, 600, '101')",
                                arrayOf(period.toString(), day, day + 28))
                            db.execSQL("INSERT INTO semester_day_overrides VALUES (?, ?, 'HOLIDAY', NULL, 'Holiday')",
                                arrayOf(semester.toString(), day + 10))
                            sessions.forEachIndexed { i, session ->
                                db.execSQL("INSERT INTO class_sessions VALUES (?, ?, ?, ?, ?, 540, 600, '101')", arrayOf(
                                    session.toString(), semester.toString(), subject.toString(),
                                    period.toString().takeIf { i == 0 }, day + i,
                                ))
                                db.execSQL("INSERT INTO attendance_records VALUES (?, ?, ?, 'MANUAL', ?, ?, 1, NULL)", arrayOf(
                                    records[i].toString(), session.toString(),
                                    listOf("ABSENT", "UNVERIFIED", "CANCELLED")[i % 3], created, created,
                                ))
                                db.execSQL("INSERT INTO write_receipts VALUES (?, 'SAVE_MANUAL_ATTENDANCE', 'v1', ?, NULL, ?, 1)",
                                    arrayOf(receipts[i].toString(), session.toString(), records[i].toString()))
                            }
                            db.execSQL("INSERT INTO attendance_revisions VALUES (?, 1, 'ABSENT', 'MANUAL', ?, NULL, ?, 'Reviewed')",
                                arrayOf(records.first().toString(), created, changed))
                            db.execSQL("UPDATE attendance_records SET status = 'PRESENT', recordedAt = ?, revisionNumber = 2 WHERE id = ?",
                                arrayOf(changed, records.first().toString()))
                            if (from == 2) db.execSQL("""
                                INSERT INTO gps_verification_attempts (
                                    id, semesterId, date, plannedSessionId, planVersion, settingsVersion, targetAt, deadlineAt,
                                    plannedAt, plannedElapsedMillis, radiusMetres, state, alertState
                                ) VALUES (?, ?, ?, ?, 'plan', 'settings', ?, ?, ?, 0, 100, 'PENDING', 'NONE')
                            """.trimIndent(), arrayOf(gps.toString(), semester.toString(), day, sessions.first().toString(),
                                created + 60_000, created + 120_000, created))
                        }
                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Expected a v$from fixture")
                    },
                ).build(),
            ).use { helper ->
                assertEquals(from, helper.writableDatabase.version)
                triggerDefinitions(helper.writableDatabase)
            }
            assertTrue(originalTriggers.isNotEmpty())
            val migrated = AttendanceDatabase.open(context, file.absolutePath)
            try {
                val sql = migrated.openHelper.writableDatabase
                assertEquals(3, sql.version)
                assertTrue(migrated.scheduleRevisions().forSemester(semester).isEmpty())
                assertEquals(originalTriggers, triggerDefinitions(sql))
                assertEquals(label, migrated.semesters().get(semester)?.name)
                assertEquals("101", migrated.timetable().revisionOn(period, date)?.roomNumber)
                assertEquals("Holiday", migrated.dayOverrides().get(semester, date.plusDays(10))?.label)
                sessions.forEachIndexed { i, session ->
                    assertEquals(session, migrated.sessions().get(session)?.id)
                    assertEquals(records[i], migrated.attendance().get(session)?.id)
                    assertEquals(session, migrated.receipts().get(receipts[i])?.sessionId)
                }
                val current = requireNotNull(migrated.attendance().get(sessions.first()))
                assertEquals(AttendanceStatus.PRESENT, current.status)
                assertEquals(created, current.createdAt.toEpochMilli())
                assertEquals(changed, current.recordedAt.toEpochMilli())
                val prior = migrated.attendance().history(current.id).single()
                assertEquals(AttendanceStatus.ABSENT, prior.previousStatus)
                assertEquals(changed, prior.changedAt.toEpochMilli())
                val unfinished = migrated.gpsAttempts().unfinished()
                if (from == 2) assertEquals(gps, unfinished.single().id)
                else assertTrue(unfinished.isEmpty())
                dbRejects<SQLiteConstraintException> {
                    sql.execSQL("DELETE FROM attendance_revisions WHERE recordId = ?", arrayOf(current.id.toString()))
                }
            } finally {
                migrated.close()
            }
        } finally {
            SQLiteDatabase.deleteDatabase(file)
            directory.delete()
        }
    }

    private fun installSchema(db: SupportSQLiteDatabase, version: Int) {
        val path = "com.asrith.attendance.data.local.AttendanceDatabase/$version.json"
        val stream = javaClass.classLoader?.getResourceAsStream(path)
            ?: InstrumentationRegistry.getInstrumentation().context.assets.open(path)
        val schema = JSONObject(stream.bufferedReader().use { it.readText() }).getJSONObject("database")
        val entities = schema.getJSONArray("entities")
        val indexSql = mutableListOf<String>()
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("${'$'}{TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                indexSql += indices.getJSONObject(j).getString("createSql").replace("${'$'}{TABLE_NAME}", table)
            }
        }
        indexSql.forEach { db.execSQL(it) }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        DatabaseConstraints.onCreate(db)
    }

    private fun triggerDefinitions(db: SupportSQLiteDatabase): List<String> =
        db.query("SELECT sql FROM sqlite_master WHERE type = 'trigger' ORDER BY name").use { rows ->
            buildList { while (rows.moveToNext()) add(rows.getString(0)) }
        }
}
