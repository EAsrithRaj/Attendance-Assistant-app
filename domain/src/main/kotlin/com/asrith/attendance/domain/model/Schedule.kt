package com.asrith.attendance.domain.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

data class Subject(val id: UUID, val name: String, val code: String?, val isActive: Boolean)

data class Semester(
    val id: UUID,
    val name: String,
    val startDate: LocalDate,
    val lastInstructionalDate: LocalDate,
    val endDate: LocalDate,
    val zoneId: ZoneId,
)

data class TimetablePeriod(val id: UUID, val semesterId: UUID, val subjectId: UUID)

data class TimetablePeriodRevision(
    val periodId: UUID,
    val effectiveFrom: LocalDate,
    val effectiveUntilExclusive: LocalDate,
    val weekday: DayOfWeek,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val roomNumber: String?,
)

enum class SemesterDayKind { HOLIDAY, EXAM, SPECIAL_WORKING }

data class SemesterDayOverride(
    val semesterId: UUID,
    val date: LocalDate,
    val kind: SemesterDayKind,
    val followWeekday: DayOfWeek?,
    val label: String?,
)

data class ClassSession(
    val id: UUID,
    val semesterId: UUID,
    val subjectId: UUID,
    val periodId: UUID?,
    val date: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val roomNumber: String?,
)
