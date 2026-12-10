package com.asrith.attendance.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asrith.attendance.domain.model.SemesterDayKind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

@Entity(tableName = "subjects")
internal data class SubjectEntity(
    @PrimaryKey val id: UUID,
    val name: String,
    val code: String?,
    val isActive: Boolean,
)

@Entity(tableName = "semesters")
internal data class SemesterEntity(
    @PrimaryKey val id: UUID,
    val name: String,
    val startDate: LocalDate,
    val lastInstructionalDate: LocalDate,
    val endDate: LocalDate,
    val zoneId: ZoneId,
)

@Entity(
    tableName = "timetable_periods",
    foreignKeys = [
        ForeignKey(SemesterEntity::class, ["id"], ["semesterId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(SubjectEntity::class, ["id"], ["subjectId"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [
        Index("semesterId"), Index("subjectId"),
        Index(value = ["id", "semesterId", "subjectId"], unique = true),
    ],
)
internal data class TimetablePeriodEntity(
    @PrimaryKey val id: UUID,
    val semesterId: UUID,
    val subjectId: UUID,
)

@Entity(
    tableName = "timetable_period_revisions",
    primaryKeys = ["periodId", "effectiveFrom"],
    foreignKeys = [ForeignKey(
        TimetablePeriodEntity::class, ["id"], ["periodId"], onDelete = ForeignKey.RESTRICT,
    )],
)
internal data class TimetablePeriodRevisionEntity(
    val periodId: UUID,
    val effectiveFrom: LocalDate,
    val effectiveUntilExclusive: LocalDate,
    val weekday: DayOfWeek,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val roomNumber: String?,
)

@Entity(
    tableName = "semester_day_overrides",
    primaryKeys = ["semesterId", "date"],
    foreignKeys = [ForeignKey(
        SemesterEntity::class, ["id"], ["semesterId"], onDelete = ForeignKey.RESTRICT,
    )],
)
internal data class SemesterDayOverrideEntity(
    val semesterId: UUID,
    val date: LocalDate,
    val kind: SemesterDayKind,
    val followWeekday: DayOfWeek?,
    val label: String?,
)

@Entity(
    tableName = "class_sessions",
    foreignKeys = [
        ForeignKey(SemesterEntity::class, ["id"], ["semesterId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(SubjectEntity::class, ["id"], ["subjectId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(
            TimetablePeriodEntity::class, ["id", "semesterId", "subjectId"],
            ["periodId", "semesterId", "subjectId"], onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["periodId", "date"], unique = true),
        Index(value = ["periodId", "semesterId", "subjectId"]),
        Index(value = ["semesterId", "date", "subjectId", "startTime"]),
        Index(value = ["subjectId", "date"]),
    ],
)
internal data class ClassSessionEntity(
    @PrimaryKey val id: UUID,
    val semesterId: UUID,
    val subjectId: UUID,
    val periodId: UUID?,
    val date: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val roomNumber: String?,
)
