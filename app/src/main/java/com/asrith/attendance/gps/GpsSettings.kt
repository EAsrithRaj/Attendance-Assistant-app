package com.asrith.attendance.gps

import android.content.Context
import java.time.Clock
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The only stored coordinates are the user-approved college centre, rounded before saving. */
internal data class CampusCentre(val latitudeE5: Int, val longitudeE5: Int) {
    val latitude get() = latitudeE5 / 100_000.0
    val longitude get() = longitudeE5 / 100_000.0

    companion object {
        fun rounded(latitude: Double, longitude: Double): CampusCentre {
            require(latitude in -90.0..90.0 && longitude in -180.0..180.0) { "Enter a valid latitude and longitude." }
            return CampusCentre((latitude * 100_000).roundToInt(), (longitude * 100_000).roundToInt())
        }
    }
}

internal data class GpsSettings(
    val centre: CampusCentre? = null,
    val radiusMetres: Int = 150,
    val enabled: Boolean = false,
    val autoPresent: Boolean = false,
    val enabledSince: Long = 0,
    val version: String = "",
)

internal class GpsSettingsStore(context: Context, private val clock: Clock = Clock.systemUTC()) {
    private val prefs = context.getSharedPreferences("personal_gps_settings", Context.MODE_PRIVATE)
    private val gate = Mutex()
    private val current = MutableStateFlow(GpsSettings(
        centre = if (prefs.contains("college_lat_e5")) CampusCentre(prefs.getInt("college_lat_e5", 0), prefs.getInt("college_lon_e5", 0)) else null,
        radiusMetres = prefs.getInt("radius_m", 150),
        enabled = prefs.getBoolean("enabled", false),
        autoPresent = prefs.getBoolean("auto_present", false),
        enabledSince = prefs.getLong("enabled_since", 0),
        version = prefs.getString("version", "").orEmpty(),
    ))
    val state = current.asStateFlow()

    suspend fun saveCampus(centre: CampusCentre, radiusMetres: Int) {
        require(radiusMetres in 25..1000) { "Choose a radius from 25 to 1000 metres." }
        update { it.copy(centre = centre, radiusMetres = radiusMetres) }
    }

    suspend fun setEnabled(enabled: Boolean) = update {
        require(!enabled || it.centre != null) { "Save the college location first." }
        it.copy(enabled = enabled, autoPresent = enabled && it.autoPresent,
            enabledSince = if (enabled && !it.enabled) clock.millis() else it.enabledSince)
    }

    suspend fun setAutoPresent(enabled: Boolean) = update {
        require(!enabled || it.enabled) { "Enable automatic verification first." }
        it.copy(autoPresent = enabled)
    }

    /** Settings changes and final GPS writes share this gate in the app process. */
    suspend fun <T> locked(block: suspend (GpsSettings) -> T): T = gate.withLock { block(current.value) }

    private suspend fun update(transform: (GpsSettings) -> GpsSettings) = gate.withLock {
        val next = transform(current.value)
        if (next == current.value) return@withLock
        val updated = next.copy(version = UUID.randomUUID().toString())
        withContext(Dispatchers.IO) {
            val change = prefs.edit().putInt("radius_m", updated.radiusMetres)
                .putBoolean("enabled", updated.enabled).putBoolean("auto_present", updated.autoPresent)
                .putLong("enabled_since", updated.enabledSince).putString("version", updated.version)
            updated.centre?.let { change.putInt("college_lat_e5", it.latitudeE5).putInt("college_lon_e5", it.longitudeE5) }
            check(change.commit()) { "Could not save GPS settings." }
            current.value = updated
        }
    }
}
