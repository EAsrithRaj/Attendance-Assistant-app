package com.asrith.attendance.domain.attendance

import com.asrith.attendance.domain.model.AttendanceRecord
import com.asrith.attendance.domain.model.AttendanceStatus.*
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.VerificationMethod.*
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class GpsVerificationPolicyTest {
    @Test fun insideRequiresTheEntireAccuracyCircleAndExplicitAutoPresent() {
        val inside = GpsVerificationPolicy.evaluate(100, GpsMeasurement(80.0, 20.0, 30_000))
        assertTrue(inside.inside)
        assertEquals(PRESENT, inside.attendance(true))
        assertEquals(UNVERIFIED, inside.attendance(false))
        assertEquals(GpsReason.BOUNDARY, GpsVerificationPolicy.evaluate(100, GpsMeasurement(81.0, 20.0, 0)).reason)
        assertEquals(GpsReason.OUTSIDE, GpsVerificationPolicy.evaluate(100, GpsMeasurement(121.0, 20.0, 0)).reason)
    }

    @Test fun inaccurateStaleMissingOrSimulatedFixesFailSafely() {
        val fix = GpsMeasurement(20.4, 51.0, 1000)
        val cases = listOf(
            fix to GpsReason.POOR_ACCURACY,
            fix.copy(accuracyMetres = null) to GpsReason.POOR_ACCURACY,
            fix.copy(accuracyMetres = 5.5, ageMillis = 30_001) to GpsReason.STALE_FIX,
            fix.copy(accuracyMetres = 5.0, ageMillis = -1) to GpsReason.STALE_FIX,
            fix.copy(distanceMetres = Double.NaN) to GpsReason.NO_FIX,
            fix.copy(mock = true) to GpsReason.MOCK_FIX,
        )
        cases.forEach { (measurement, reason) ->
            val result = GpsVerificationPolicy.evaluate(100, measurement)
            assertEquals(reason, result.reason)
            assertEquals(UNVERIFIED, result.attendance(true))
        }
        assertEquals(20, GpsVerificationPolicy.evaluate(100, fix).distanceMetres)
        GpsReason.entries.forEach { assertEquals(UNVERIFIED, GpsVerdict(it).attendance(true)) }
    }

    @Test fun onlyUnmarkedAndGpsUnverifiedAreEligible() {
        val id = UUID.randomUUID()
        val row = AttendanceRecord(id, id, UNVERIFIED, GPS, Instant.EPOCH, Instant.EPOCH, 1, null)
        assertFalse(GpsVerificationPolicy.isProtected(null))
        assertFalse(GpsVerificationPolicy.isProtected(row))
        assertTrue(GpsVerificationPolicy.isProtected(row.copy(method = MANUAL)))
        assertTrue(GpsVerificationPolicy.isProtected(row.copy(method = IMPORT)))
        listOf(PRESENT, ABSENT, CANCELLED).forEach { assertTrue(GpsVerificationPolicy.isProtected(row.copy(status = it))) }
    }

    @Test fun usesSemesterZoneAndExclusiveEndAndNeverStartsBeforeClass() {
        val id = UUID.randomUUID()
        val session = ClassSession(id, id, id, null, LocalDate.of(2027, 1, 4), LocalTime.of(9, 0), LocalTime.of(10, 0), null)
        val zone = ZoneId.of("Asia/Kolkata")
        val window = GpsWindow.forSession(session, zone)
        assertEquals(Instant.parse("2027-01-04T04:20:00Z"), window.start)
        assertTrue(window.contains(window.start))
        assertFalse(window.contains(window.start.minusMillis(1)))
        assertFalse(window.contains(window.end))
        assertEquals(Instant.parse("2027-01-04T04:25:00Z"),
            GpsWindow.forSession(session.copy(startTime = LocalTime.of(9, 55)), zone).start)
    }

    @Test fun nonexistentClassTimesNeverCreateAnAutomaticVerificationWindow() {
        val id = UUID.randomUUID()
        val zone = ZoneId.of("America/New_York")
        val session = ClassSession(id, id, id, null, LocalDate.of(2027, 3, 14),
            LocalTime.of(1, 30), LocalTime.of(2, 15), null)
        val gapAtStart = session.copy(startTime = LocalTime.of(2, 15), endTime = LocalTime.of(4, 0))
        for (invalid in listOf(session, gapAtStart)) {
            val window = GpsWindow.forSession(invalid, zone)
            assertFalse(window.start < window.end)
            assertFalse(window.contains(window.start))
        }
        val valid = GpsWindow.forSession(session.copy(endTime = LocalTime.of(3, 15)), zone)
        assertEquals(Instant.parse("2027-03-14T07:05:00Z"), valid.start)
        assertEquals(Instant.parse("2027-03-14T07:15:00Z"), valid.end)
    }
}
