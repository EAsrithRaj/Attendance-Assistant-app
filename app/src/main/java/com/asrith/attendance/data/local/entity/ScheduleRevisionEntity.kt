package com.asrith.attendance.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import java.time.LocalDate
import java.util.UUID

@Entity(
    tableName = "schedule_day_revisions",
    primaryKeys = ["semesterId", "date"],
    foreignKeys = [ForeignKey(SemesterEntity::class, ["id"], ["semesterId"], onDelete = ForeignKey.CASCADE)],
)
internal data class ScheduleRevisionEntity(val semesterId: UUID, val date: LocalDate, val revision: Long)
