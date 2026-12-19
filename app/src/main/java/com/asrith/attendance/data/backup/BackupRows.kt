package com.asrith.attendance.data.backup

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.asrith.attendance.domain.attendance.GpsReason
import com.asrith.attendance.domain.scheduling.ScheduleRules
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal object BackupRows {
    private const val MAX_ROWS = 100_000
    private const val RECORDS = "attendance_records"
    private const val AUDIT = "attendance_revisions"
    private const val RECEIPTS = "write_receipts"
    private const val GPS = "gps_verification_attempts"
    private const val COVERAGE_REVISIONS = "schedule_day_revisions"
    private val catalog = listOf("subjects", "semesters", "timetable_periods", "timetable_period_revisions",
        "semester_day_overrides", "class_sessions")
    private val tables = catalog + listOf(RECORDS, AUDIT, RECEIPTS, GPS, COVERAGE_REVISIONS)
    private val dateColumns = setOf("date", "startDate", "lastInstructionalDate", "endDate", "effectiveFrom", "effectiveUntilExclusive")
    private val sha256 = Regex("[0-9a-f]{64}")

    fun export(db: SupportSQLiteDatabase): JSONObject = JSONObject().also { result ->
        val count = tables.joinToString(" + ") { "(SELECT COUNT(*) FROM $it)" }
        db.query("SELECT $count").use {
            if (it.moveToFirst() && it.getLong(0) > MAX_ROWS) {
                throw BackupException("This workspace exceeds the backup limit of 100,000 records.")
            }
        }
        db.query("SELECT 1 FROM semesters WHERE endDate - startDate > ${ScheduleRules.MAX_SEMESTER_SPAN_DAYS} LIMIT 1").use {
            if (it.moveToFirst()) throw BackupException("Check your semester dates. A semester exceeds the backup limit of 3,660 days.")
        }
        for (table in tables) {
            val rows = JSONArray()
            db.query("SELECT * FROM $table").use { cursor ->
                while (cursor.moveToNext()) {
                    val row = JSONObject()
                    for ((index, column) in cursor.columnNames.withIndex()) {
                        row.put(column, when (cursor.getType(index)) {
                            Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                            Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
                            else -> error("Unexpected field in $table")
                        })
                    }
                    rows.put(row)
                }
            }
            result.put(table, rows)
        }
    }

    fun load(db: SupportSQLiteDatabase, payload: JSONObject, schema: Int, restoredAt: Long): Map<String, Int> {
        val expected = tables.dropLast(BackupFormat.SCHEMA - schema)
        require(payload.keys().asSequence().toSet() == expected.toSet())
        var total = 0
        fun rows(table: String): List<ContentValues> {
            if (table !in expected) return emptyList()
            val array = payload.getJSONArray(table)
            total += array.length()
            require(total <= MAX_ROWS)
            val columns = db.query("PRAGMA table_info($table)").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(Column(cursor.getString(1), cursor.getString(2), cursor.getInt(3) != 0))
                }
            }
            return List(array.length()) { index -> readRow(array.getJSONObject(index), columns) }
        }
        val contents = tables.associateWith(::rows)
        for (table in catalog) for (row in contents.getValue(table)) {
            when (table) {
                "subjects" -> require(row.text("name").isNotBlank() && row.number("isActive") in 0..1)
                "semesters" -> {
                    val zone = row.text("zoneId")
                    require(row.text("name").isNotBlank() && (zone == "UTC" || zone in ZoneId.getAvailableZoneIds()))
                    require(row.number("endDate") - row.number("startDate") <= ScheduleRules.MAX_SEMESTER_SPAN_DAYS)
                }
            }
            db.insertStrict(table, row)
        }
        restoreAttendance(db, contents)
        for (row in contents.getValue(GPS)) {
            val state = row.text("state")
            require(state in setOf("PENDING", "RUNNING", "SKIPPED", "INSIDE", "UNVERIFIED"))
            require(row.text("alertState") in setOf("NONE", "PENDING", "CLAIMED", "POSTED", "SUPPRESSED"))
            require(row.number("radiusMetres") in 25..1000)
            row.getAsString("reason")?.let(GpsReason::valueOf)
            for (field in listOf("distanceMetres", "accuracyMetres", "fixAgeSeconds")) {
                row.getAsLong(field)?.let { require(it in 0..Int.MAX_VALUE) }
            }
            if (state == "PENDING" || state == "RUNNING") {
                row.put("state", "SKIPPED")
                row.put("reason", if (state == "PENDING") GpsReason.SCHEDULE_CHANGED.name else GpsReason.TIMING_UNCERTAIN.name)
                row.put("finishedAt", restoredAt)
                row.putNull("runToken")
                row.putNull("leaseUntil")
            }
            if (row.text("alertState") in setOf("PENDING", "CLAIMED")) row.put("alertState", "SUPPRESSED")
            db.insertStrict(GPS, row)
        }
        for (row in contents.getValue(COVERAGE_REVISIONS)) {
            require(row.number("revision") in 1 until Long.MAX_VALUE)
            db.insertStrict(COVERAGE_REVISIONS, row)
        }
        db.query("PRAGMA foreign_key_check").use { require(!it.moveToFirst()) }
        db.query("PRAGMA quick_check").use { require(it.moveToFirst() && it.getString(0) == "ok") }
        return contents.mapValues { it.value.size }
    }

    private fun restoreAttendance(db: SupportSQLiteDatabase, rows: Map<String, List<ContentValues>>) {
        val history = rows.getValue(AUDIT).groupBy { it.text("recordId") }.toMutableMap()
        val receipts = rows.getValue(RECEIPTS).groupBy { it.getAsString("attendanceRecordId") }.toMutableMap()
        fun insertReceipt(row: ContentValues) {
            require(row.text("commandType") in setOf("GPS_VERIFY", "CREATE_SESSION", "RECORD_ATTENDANCE", "SAVE_MANUAL_ATTENDANCE",
                "CORRECT_ATTENDANCE", "CANCEL_SESSION", "RESCHEDULE_SESSION", "EDIT_DATED_SESSION"))
            require(sha256.matches(row.text("requestFingerprint")))
            require(row.getAsString("replacementSessionId") != row.text("sessionId"))
            db.insertStrict(RECEIPTS, row)
        }
        receipts.remove(null).orEmpty().forEach(::insertReceipt)
        for (record in rows.getValue(RECORDS)) {
            val id = record.text("id")
            val revisions = history.remove(id).orEmpty().sortedBy { it.number("revisionNumber") }
            require(record.number("revisionNumber") == revisions.size + 1L)
            val commands = receipts.remove(id).orEmpty().groupBy { it.number("appliedRevisionNumber") }.toMutableMap()
            fun state(index: Int) = ContentValues(record).also { value ->
                val previous = revisions.getOrNull(index)
                value.put("revisionNumber", index + 1L)
                if (previous != null) {
                    require(previous.number("revisionNumber") == index + 1L)
                    value.put("status", previous.text("previousStatus"))
                    value.put("method", previous.text("previousMethod"))
                    value.put("recordedAt", previous.number("previousRecordedAt"))
                    value.put("note", previous.getAsString("previousNote"))
                }
            }
            db.insertStrict(RECORDS, state(0))
            for (index in 0..revisions.size) {
                commands.remove(index + 1L).orEmpty().forEach(::insertReceipt)
                if (index < revisions.size) {
                    db.insertStrict(AUDIT, revisions[index])
                    check(db.update(RECORDS, SQLiteDatabase.CONFLICT_ABORT, state(index + 1), "id = ?", arrayOf(id)) == 1)
                }
            }
            require(commands.isEmpty())
        }
        require(history.isEmpty() && receipts.isEmpty())
    }

    private data class Column(val name: String, val type: String, val required: Boolean)

    private fun readRow(row: JSONObject, columns: List<Column>): ContentValues {
        require(row.keys().asSequence().toSet() == columns.map { it.name }.toSet())
        return ContentValues(columns.size).apply {
            for ((name, type, required) in columns) {
                if (row.isNull(name)) {
                    require(!required)
                    putNull(name)
                } else if (type == "INTEGER") {
                    val number = row.strictLong(name)
                    if (name in dateColumns) LocalDate.ofEpochDay(number)
                    put(name, number)
                } else {
                    require(type == "TEXT")
                    val value = row.strictString(name)
                    if (name != "zoneId" && (name == "id" || name.endsWith("Id") || name == "runToken")) {
                        require(UUID.fromString(value).toString() == value)
                    }
                    put(name, value)
                }
            }
        }
    }

    private fun SupportSQLiteDatabase.insertStrict(table: String, data: ContentValues) {
        insert(table, SQLiteDatabase.CONFLICT_ABORT, data)
    }

    private fun ContentValues.text(name: String) = requireNotNull(getAsString(name))
    private fun ContentValues.number(name: String) = requireNotNull(getAsLong(name))
}
