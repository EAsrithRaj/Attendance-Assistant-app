package com.asrith.attendance.domain.attendance

import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

data class TimetableCoverage(
    val reviewedDays: Map<LocalDate, String> = emptyMap(),
    val invalidatedOn: LocalDate? = null,
) {
    fun reconcile(forecast: AttendanceForecast): TimetableCoverage {
        val days = forecast.days.associateBy { it.date }
        val changed = reviewedDays.keys.filter { date ->
            date >= forecast.planningStart && days[date]?.coverageSignature(forecast.semester.zoneId) != reviewedDays[date]
        }
        val firstChanged = changed.minOrNull() ?: return this
        val previous = invalidatedOn?.takeIf { it >= forecast.planningStart }
        return TimetableCoverage(reviewedDays - changed.toSet(), minOf(previous ?: firstChanged, firstChanged))
    }

    fun confirmedThrough(forecast: AttendanceForecast): LocalDate? {
        val reviewed = reconcile(forecast).reviewedDays
        return forecast.days.takeWhile { it.date in reviewed }.lastOrNull()?.date
    }

    companion object {
        /** Confirmation covers the entire continuous window from planning start through the chosen date. */
        fun confirm(forecast: AttendanceForecast, through: LocalDate): TimetableCoverage {
            require(through in forecast.planningStart..forecast.semester.lastInstructionalDate) {
                "Choose a date within the remaining instructional days."
            }
            return TimetableCoverage(forecast.days.takeWhile { it.date <= through }
                .associate { it.date to it.coverageSignature(forecast.semester.zoneId) })
        }
    }
}

fun ForecastDay.coverageFields(zone: ZoneId): List<String?> = buildList {
    add(date.toString())
    add(zone.id)
    add(override?.kind?.name)
    add(override?.followWeekday?.name)
    for (period in periods.sortedWith(compareBy({ it.key.periodId }, { it.key.oneOffId }))) {
        add(period.key.periodId?.toString())
        add(period.key.oneOffId?.toString())
        add(period.subjectId.toString())
        add(period.startTime.toString())
        add(period.endTime.toString())
        add(period.room)
    }
    for (period in invalidPeriods.sortedWith(compareBy({ it.key.periodId }, { it.key.oneOffId }))) {
        add("invalid interval")
        add(period.key.periodId?.toString())
        add(period.key.oneOffId?.toString())
        add(period.subjectId.toString())
        add(period.startTime.toString())
        add(period.endTime.toString())
        add(period.room)
    }
    // Keep existing confirmations compatible on dates that have not changed since migration.
    if (scheduleRevision != 0L) add("schedule revision $scheduleRevision")
}

private fun ForecastDay.coverageSignature(zone: ZoneId): String {
    val framed = coverageFields(zone).joinToString("") { field -> field?.let { "${it.length}:$it" } ?: "-1:" }
    return MessageDigest.getInstance("SHA-256").digest(framed.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}
