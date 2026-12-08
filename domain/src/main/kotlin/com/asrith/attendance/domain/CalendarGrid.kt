package com.asrith.attendance.domain

import java.time.LocalDate
import java.time.YearMonth

/** Monday-first month grid. Null cells are outside the displayed month. */
object CalendarGrid {
    fun days(month: YearMonth): List<LocalDate?> {
        val leading = month.atDay(1).dayOfWeek.value - 1
        val count = month.lengthOfMonth()
        val trailing = (7 - (leading + count) % 7) % 7
        return List(leading) { null } +
            (1..count).map(month::atDay) + List(trailing) { null }
    }
}
