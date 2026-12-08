package com.asrith.attendance.domain

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class CalendarGridTest {
    @Test fun mondayFirstMonth() {
        val days = CalendarGrid.days(YearMonth.of(2027, 2))
        assertEquals(28, days.size)
        assertEquals(LocalDate.of(2027, 2, 1), days.first())
        assertEquals(LocalDate.of(2027, 2, 28), days.last())
    }
    @Test fun leapYearAndPadding() {
        val days = CalendarGrid.days(YearMonth.of(2028, 2))
        assertEquals(35, days.size)
        assertNull(days.first())
        assertEquals(29, days.count { it != null })
        assertTrue(days.contains(LocalDate.of(2028, 2, 29)))
    }
    @Test fun sundayStartNeedsSixLeadingCells() {
        val days = CalendarGrid.days(YearMonth.of(2026, 11))
        assertEquals(42, days.size)
        assertTrue(days.take(6).all { it == null })
        assertEquals(LocalDate.of(2026, 11, 1), days[6])
    }
    @Test fun everyDateAppearsOnceAndRowsHaveSevenDays() {
        for (year in 2026..2028) for (month in 1..12) {
            val ym = YearMonth.of(year, month)
            val grid = CalendarGrid.days(ym)
            assertEquals(0, grid.size % 7)
            assertEquals((1..ym.lengthOfMonth()).map(ym::atDay), grid.filterNotNull())
        }
    }
}
