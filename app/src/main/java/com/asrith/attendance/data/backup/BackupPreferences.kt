package com.asrith.attendance.data.backup

import android.content.SharedPreferences
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.repository.RoomAttendanceForecastRepository
import com.asrith.attendance.data.repository.decodeCoverage
import com.asrith.attendance.data.repository.encodeCoverage
import com.asrith.attendance.domain.attendance.AttendanceForecast
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.json.JSONObject

internal object BackupPreferences {
    private val coverageHash = Regex("[0-9a-f]{64}")

    fun export(files: WorkspaceFiles): JSONObject {
        val gps = files.preferences(GPS_PREFERENCES).all
        val daily = files.preferences(DAILY_PREFERENCES).all
        val coverage = JSONObject()
        for ((id, value) in files.preferences(COVERAGE_PREFERENCES).all) {
            coverage.put(id, JSONObject(value as String))
        }
        return JSONObject()
            .put("gps", JSONObject()
                .put("latitudeE5", gps["college_lat_e5"] ?: JSONObject.NULL)
                .put("longitudeE5", gps["college_lon_e5"] ?: JSONObject.NULL)
                .put("radiusMetres", gps["radius_m"] ?: 150)
                .put("enabled", gps["enabled"] ?: false)
                .put("autoPresent", gps["auto_present"] ?: false))
            .put("dailySummary", JSONObject()
                .put("enabled", daily["enabled"] ?: false)
                .put("minute", daily["minute"] ?: 1230))
            .put("coverage", coverage)
    }

    suspend fun restore(settings: JSONObject, schema: Int, files: WorkspaceFiles, db: AttendanceDatabase, now: Instant) {
        require(settings.keys().asSequence().all { it in setOf("gps", "dailySummary", "coverage") })
        if (schema >= 2 || settings.has("gps")) {
            val gps = settings.getJSONObject("gps")
            require(gps.keys().asSequence().toSet() == setOf("latitudeE5", "longitudeE5", "radiusMetres", "enabled", "autoPresent"))
            val latitude = gps.get("latitudeE5").let { if (it == JSONObject.NULL) null else gps.strictLong("latitudeE5") }
            val longitude = gps.get("longitudeE5").let { if (it == JSONObject.NULL) null else gps.strictLong("longitudeE5") }
            val radius = gps.strictLong("radiusMetres")
            val enabled = gps.strictBoolean("enabled")
            val autoPresent = gps.strictBoolean("autoPresent")
            require((latitude == null) == (longitude == null) && (latitude == null || latitude in -9_000_000..9_000_000) &&
                (longitude == null || longitude in -18_000_000..18_000_000))
            require(radius in 25..1000 && (!enabled || latitude != null) && (!autoPresent || enabled))
            val change = files.preferences(GPS_PREFERENCES).edit()
                .putInt("radius_m", radius.toInt()).putBoolean("enabled", enabled).putBoolean("auto_present", autoPresent)
                .putString("version", UUID.randomUUID().toString()).putLong("enabled_since", if (enabled) now.toEpochMilli() else 0L)
            if (latitude != null && longitude != null) {
                change.putInt("college_lat_e5", latitude.toInt()).putInt("college_lon_e5", longitude.toInt())
            }
            change.commitOrFail()
        }
        if (schema == BackupFormat.SCHEMA || settings.has("dailySummary")) {
            val daily = settings.getJSONObject("dailySummary")
            require(daily.keys().asSequence().toSet() == setOf("enabled", "minute"))
            val minute = daily.strictLong("minute")
            require(minute in 0..1439)
            files.preferences(DAILY_PREFERENCES).edit().putInt("minute", minute.toInt())
                .putBoolean("enabled", daily.strictBoolean("enabled")).commitOrFail()
        }
        if (schema == BackupFormat.SCHEMA || settings.has("coverage")) {
            val coverage = settings.getJSONObject("coverage")
            val repository = RoomAttendanceForecastRepository(db)
            val change = files.preferences(COVERAGE_PREFERENCES).edit()
            for (key in coverage.keys()) {
                val id = UUID.fromString(key)
                require(id.toString() == key)
                val data = coverage.getJSONObject(key)
                require(data.keys().asSequence().all { it in setOf("days", "invalidated") })
                val stored = decodeCoverage(data)
                require(stored.reviewedDays.values.all(coverageHash::matches))
                val snapshot = requireNotNull(repository.read(id))
                val checked = stored.reconcile(AttendanceForecast.resolve(snapshot, now))
                change.putString(key, encodeCoverage(checked).toString())
            }
            change.commitOrFail()
        }
    }

    fun keepLocalDeliveryHistory(source: WorkspaceFiles, destination: WorkspaceFiles) {
        val change = destination.preferences(DAILY_PREFERENCES).edit()
        for ((key, value) in source.preferences(DAILY_PREFERENCES).all) {
            if (value == true && key.startsWith("handled-") &&
                runCatching { LocalDate.parse(key.removePrefix("handled-")) }.isSuccess
            ) change.putBoolean(key, true)
        }
        change.commitOrFail()
    }

    private fun SharedPreferences.Editor.commitOrFail() {
        if (!commit()) throw IOException("Could not save the restored settings. Check available storage and try again.")
    }
}
