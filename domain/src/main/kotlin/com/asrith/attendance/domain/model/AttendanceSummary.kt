package com.asrith.attendance.domain.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** Class dates are inclusive. The cutoff applies to class end times, using current results. */
data class AttendanceSummaryScope(
    val semesterId: UUID,
    val zoneId: ZoneId,
    val from: LocalDate,
    val through: LocalDate,
    val asOf: Instant,
) {
    init {
        require(from <= through) { "Attendance summary dates must be in order" }
    }
}

data class SavedSessionAttendance(
    val sessionId: UUID,
    val semesterId: UUID,
    val subjectId: UUID,
    val date: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val status: AttendanceStatus?,
)

data class ConfirmedAttendanceRatio(val numerator: Int, val denominator: Long) {
    val percentage: Double get() = numerator * 100.0 / denominator
}

data class AttendanceCounts(
    val present: Int = 0,
    val absent: Int = 0,
    val unverified: Int = 0,
    val unmarked: Int = 0,
    val cancelled: Int = 0,
) {
    val confirmedPeriods: Long get() = present.toLong() + absent
    val confirmedRatio: ConfirmedAttendanceRatio?
        get() = if (confirmedPeriods == 0L) null else ConfirmedAttendanceRatio(present, confirmedPeriods)
}

data class AttendanceSummary(
    val overall: AttendanceCounts,
    val bySubject: Map<UUID, AttendanceCounts>,
    val invalidIntervals: Set<UUID> = emptySet(),
) {
    /** The three-quarter target applies to the overall confirmed ratio. */
    val meetsOverallTarget: Boolean?
        get() = overall.confirmedRatio?.let { 4L * it.numerator >= 3L * it.denominator }
}
