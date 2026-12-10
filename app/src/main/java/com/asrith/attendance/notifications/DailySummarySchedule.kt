package com.asrith.attendance.notifications

import com.asrith.attendance.domain.model.Semester
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

internal data class DailySummaryPreferences(
    val enabled: Boolean = false,
    val time: LocalTime = LocalTime.of(20, 30),
) {
    init {
        require(time.second == 0 && time.nano == 0) { "Use hours and minutes for the notification time." }
    }
}

internal data class DailySummarySlot(val semesterId: UUID, val date: LocalDate, val cutoff: Instant) {
    val workName get() = "personal-daily-summary-$semesterId-$date-${cutoff.toEpochMilli()}"
}

internal fun nextDailySummary(
    semesters: List<Semester>,
    now: Instant,
    preferences: DailySummaryPreferences,
    handled: (LocalDate) -> Boolean,
): DailySummarySlot? {
    if (!preferences.enabled) return null
    fun active(at: Instant) = semesters.lastOrNull { at.atZone(it.zoneId).toLocalDate() in it.startDate..it.endDate }

    return semesters.mapNotNull { semester ->
        var date = maxOf(semester.startDate, now.atZone(semester.zoneId).toLocalDate())
        while (date <= semester.endDate) {
            // Shift forward by the gap on spring transitions and pick the later instant on fall overlaps.
            val local = date.atTime(preferences.time).atZone(semester.zoneId).withLaterOffsetAtOverlap()
            val cutoff = local.toInstant()
            if (local.toLocalDate() == date && active(maxOf(now, cutoff))?.id == semester.id && !handled(date)) {
                return@mapNotNull DailySummarySlot(semester.id, date, cutoff)
            }
            if (date == semester.endDate) break
            date = date.plusDays(1)
        }
        null
    }.minByOrNull { it.cutoff }
}
