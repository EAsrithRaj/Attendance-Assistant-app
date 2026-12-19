package com.asrith.attendance.domain.scheduling

import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.SemesterDayKind
import com.asrith.attendance.domain.model.SemesterDayOverride
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ScheduleRulesTest {
    private val start = LocalDate.of(2027, 1, 4)
    private val last = start.plusDays(4)
    private val semester = Semester(UUID.randomUUID(), "Spring", start, last, last.plusDays(7), ZoneId.of("Asia/Kolkata"))

    @Test fun aSemesterCannotExceedTheRestorableSpan() {
        ScheduleRules.requireSemester(semester.copy(endDate = start.plusDays(3_660)))
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleRules.requireSemester(semester.copy(endDate = start.plusDays(3_661)))
        }
    }

    @Test fun timeRangesRequireIncreasingMinutePrecision() {
        val nine = LocalTime.of(9, 0)
        ScheduleRules.requireTimeRange(nine, nine.plusMinutes(1))
        assertThrows(IllegalArgumentException::class.java) { ScheduleRules.requireTimeRange(nine, nine) }
        assertThrows(IllegalArgumentException::class.java) { ScheduleRules.requireTimeRange(nine, nine.minusMinutes(1)) }
        assertThrows(IllegalArgumentException::class.java) { ScheduleRules.requireTimeRange(nine, nine.plusSeconds(1)) }
    }

    @Test fun revisionRangesAreHalfOpenAndBoundedByTeachingDates() {
        ScheduleRules.requireRevisionRange(semester, start, last.plusDays(1))
        ScheduleRules.requireRevisionRange(semester, start, last)
        ScheduleRules.requireRevisionRange(semester, last, last.plusDays(1))
        assertThrows(IllegalArgumentException::class.java) { ScheduleRules.requireRevisionRange(semester, last, last) }
        assertThrows(IllegalArgumentException::class.java) { ScheduleRules.requireRevisionRange(semester, start, last.plusDays(2)) }
        assertThrows(IllegalArgumentException::class.java) { ScheduleRules.requireRevisionRange(semester, start.minusDays(1), last) }
    }

    @Test fun specialDaysCanFollowAnotherWeekdayOrHaveOnlyExplicitSessions() {
        val saturday = last.plusDays(1)
        val special = SemesterDayOverride(semester.id, saturday, SemesterDayKind.SPECIAL_WORKING, DayOfWeek.FRIDAY, null)
        assertEquals(DayOfWeek.SATURDAY, ScheduleRules.timetableWeekday(saturday, null))
        assertEquals(DayOfWeek.FRIDAY, ScheduleRules.timetableWeekday(saturday, special))
        assertNull(ScheduleRules.timetableWeekday(saturday, special.copy(followWeekday = null)))
        assertNull(ScheduleRules.timetableWeekday(saturday, special.copy(kind = SemesterDayKind.EXAM, followWeekday = null)))
        assertNull(ScheduleRules.timetableWeekday(saturday, special.copy(kind = SemesterDayKind.HOLIDAY, followWeekday = null)))
    }

    @Test fun examsCanFollowTeachingButSpecialWorkingDaysCannot() {
        val exam = SemesterDayOverride(semester.id, last.plusDays(1), SemesterDayKind.EXAM, null, null)
        ScheduleRules.requireDayOverride(semester, exam)
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleRules.requireDayOverride(semester, exam.copy(kind = SemesterDayKind.SPECIAL_WORKING))
        }
    }
}
