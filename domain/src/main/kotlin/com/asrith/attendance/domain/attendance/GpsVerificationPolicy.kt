package com.asrith.attendance.domain.attendance

import com.asrith.attendance.domain.model.AttendanceRecord
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.scheduling.SessionInterval
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

enum class GpsReason(val label: String) {
    OUTSIDE("Outside the campus radius"),
    BOUNDARY("Location overlaps the campus boundary"),
    POOR_ACCURACY("Location accuracy was too low"),
    STALE_FIX("Location fix was too old"),
    NO_FIX("No fresh location fix"),
    MOCK_FIX("Simulated location cannot verify attendance"),
    PERMISSION("Precise or background location permission is missing"),
    SERVICES_DISABLED("Device location is off"),
    PROVIDER_UNAVAILABLE("Google Play services location is unavailable"),
    MISSED_WINDOW("Verification window expired"),
    TIMING_UNCERTAIN("Verification timing changed"),
    PROTECTED_RESULT("A saved attendance result was kept"),
    SCHEDULE_CHANGED("The original class changed or was replaced"),
    AMBIGUOUS_SESSION("Review the matching periods on this date"),
    DISABLED("Automatic verification is off"),
}

data class GpsMeasurement(val distanceMetres: Double, val accuracyMetres: Double?, val ageMillis: Long, val mock: Boolean = false)

data class GpsVerdict(
    val reason: GpsReason? = null,
    val distanceMetres: Int? = null,
    val accuracyMetres: Int? = null,
    val fixAgeSeconds: Int? = null,
) {
    val inside: Boolean get() = reason == null
    fun attendance(autoPresent: Boolean): AttendanceStatus =
        if (inside && autoPresent) AttendanceStatus.PRESENT else AttendanceStatus.UNVERIFIED
}

data class GpsWindow(val start: Instant, val end: Instant) {
    fun contains(at: Instant): Boolean = at >= start && at < end

    companion object {
        fun forSession(session: ClassSession, zone: ZoneId): GpsWindow {
            val interval = SessionInterval.resolve(session.date, session.startTime, session.endTime, zone)
                ?: return GpsWindow(Instant.EPOCH, Instant.EPOCH)
            return GpsWindow(maxOf(interval.start, interval.end.minusSeconds(600)), interval.end)
        }
    }
}

object GpsVerificationPolicy {
    const val MAX_AGE_MILLIS = 30_000L
    const val MAX_ACCURACY_METRES = 50.0
    const val MAX_REQUEST_MILLIS = 20_000L

    fun isProtected(record: AttendanceRecord?): Boolean =
        record != null && (record.status != AttendanceStatus.UNVERIFIED || record.method != VerificationMethod.GPS)

    fun evaluate(radiusMetres: Int, measurement: GpsMeasurement): GpsVerdict {
        require(radiusMetres > 0)
        val distance = measurement.distanceMetres.takeIf { it.isFinite() && it >= 0 }
        val accuracy = measurement.accuracyMetres?.takeIf { it.isFinite() && it > 0 }
        val reason = when {
            measurement.mock -> GpsReason.MOCK_FIX
            measurement.ageMillis !in 0..MAX_AGE_MILLIS -> GpsReason.STALE_FIX
            distance == null -> GpsReason.NO_FIX
            accuracy == null || accuracy > MAX_ACCURACY_METRES -> GpsReason.POOR_ACCURACY
            distance + accuracy <= radiusMetres -> null
            distance - accuracy > radiusMetres -> GpsReason.OUTSIDE
            else -> GpsReason.BOUNDARY
        }
        return GpsVerdict(reason, distance?.roundToInt(), accuracy?.roundToInt(),
            measurement.ageMillis.takeIf { it >= 0 }?.let { (it / 1000.0).roundToInt() })
    }
}
