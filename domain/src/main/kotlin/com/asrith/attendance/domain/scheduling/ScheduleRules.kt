package com.asrith.attendance.domain.scheduling

import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.SemesterDayKind
import com.asrith.attendance.domain.model.SemesterDayOverride
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

object ScheduleRules {
    // Match the encrypted backup format so every new semester can be restored.
    const val MAX_SEMESTER_SPAN_DAYS = 3_660L

    fun requireSemester(semester: Semester) {
        require(semester.startDate <= semester.lastInstructionalDate && semester.lastInstructionalDate <= semester.endDate) {
            "Semester dates must be in order"
        }
        require(semester.endDate.toEpochDay() - semester.startDate.toEpochDay() <= MAX_SEMESTER_SPAN_DAYS) {
            "The semester end must be within $MAX_SEMESTER_SPAN_DAYS days of the start."
        }
        require(semester.zoneId.id in ZoneId.getAvailableZoneIds() || semester.zoneId.id == "UTC") {
            "Semester requires a named time zone"
        }
    }

    fun requireTimeRange(start: LocalTime, end: LocalTime) {
        require(start.second == 0 && start.nano == 0 && end.second == 0 && end.nano == 0 && start < end) {
            "Class times must be minute-precision and end after they start"
        }
    }

    fun requireRevisionRange(semester: Semester, from: LocalDate, until: LocalDate) {
        require(from >= semester.startDate && from < until && until <= semester.lastInstructionalDate.plusDays(1)) {
            "Revision must have a nonempty range inside the instructional dates"
        }
    }

    fun requireDayOverride(semester: Semester, day: SemesterDayOverride) {
        require(day.semesterId == semester.id && day.date in semester.startDate..semester.endDate) {
            "Calendar override must be inside the semester"
        }
        if (day.kind == SemesterDayKind.SPECIAL_WORKING) {
            require(day.date <= semester.lastInstructionalDate) { "Special working days must be instructional dates" }
        } else {
            require(day.followWeekday == null) { "Only special working days can follow a weekday timetable" }
        }
    }

    fun timetableWeekday(date: LocalDate, override: SemesterDayOverride?): DayOfWeek? =
        when (override?.kind) {
            null -> date.dayOfWeek
            SemesterDayKind.SPECIAL_WORKING -> override.followWeekday
            SemesterDayKind.HOLIDAY, SemesterDayKind.EXAM -> null
        }
}
