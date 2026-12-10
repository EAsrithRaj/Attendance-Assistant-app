package com.asrith.attendance.domain.scheduling

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class SessionInterval private constructor(val start: Instant, val end: Instant) {
    companion object {
        /** Gap times do not exist. An ambiguous overlap time uses the later instant. */
        fun resolve(date: LocalDate, start: LocalTime, end: LocalTime, zone: ZoneId): SessionInterval? {
            fun resolveTime(time: LocalTime): Instant? {
                val local = date.atTime(time)
                return zone.rules.getValidOffsets(local).lastOrNull()?.let(local::toInstant)
            }
            val resolvedStart = resolveTime(start) ?: return null
            val resolvedEnd = resolveTime(end) ?: return null
            return if (resolvedEnd > resolvedStart) SessionInterval(resolvedStart, resolvedEnd) else null
        }
    }
}
