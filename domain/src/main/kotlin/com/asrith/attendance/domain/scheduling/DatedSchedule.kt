package com.asrith.attendance.domain.scheduling

import com.asrith.attendance.domain.model.AttendanceRecord
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.SemesterDayOverride
import java.time.LocalDate
import java.util.UUID

data class DatedClass(val session: ClassSession, val attendance: AttendanceRecord?, val persisted: Boolean)

object DatedSchedule {
    fun resolve(
        semester: Semester,
        date: LocalDate,
        override: SemesterDayOverride?,
        plans: List<PeriodPlan>,
        saved: List<ClassSession>,
        attendance: List<AttendanceRecord>,
    ): List<DatedClass> {
        val savedForDate = saved.filter { it.semesterId == semester.id && it.date == date }
        val results = attendance.associateBy(AttendanceRecord::sessionId)
        val occupied = savedForDate.mapNotNullTo(mutableSetOf(), ClassSession::periodId)
        val weekday = ScheduleRules.timetableWeekday(date, override)
        val previews = if (weekday == null || date !in semester.startDate..semester.lastInstructionalDate) emptyList() else {
            plans.mapNotNull { (period, revisions) ->
                if (period.semesterId != semester.id || period.id in occupied) return@mapNotNull null
                val matching = revisions.find {
                    it.weekday == weekday && date >= it.effectiveFrom && date < it.effectiveUntilExclusive
                } ?: return@mapNotNull null
                val identity = UUID.nameUUIDFromBytes("attendance:recurring:${period.id}:$date".toByteArray(Charsets.UTF_8))
                DatedClass(
                    ClassSession(identity, semester.id, period.subjectId, period.id, date, matching.startTime, matching.endTime, matching.roomNumber),
                    attendance = null,
                    persisted = false,
                )
            }
        }
        return (savedForDate.map { DatedClass(it, results[it.id], true) } + previews)
            .sortedWith(compareBy({ it.session.startTime }, { it.session.endTime }, { it.session.id }))
    }
}
