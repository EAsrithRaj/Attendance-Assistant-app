package com.asrith.attendance.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.asrith.attendance.data.local.entity.ScheduleRevisionEntity
import java.time.LocalDate
import java.util.UUID

@Dao
internal interface ScheduleRevisionDao {
    @Query("SELECT * FROM schedule_day_revisions WHERE semesterId = :semesterId")
    suspend fun forSemester(semesterId: UUID): List<ScheduleRevisionEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ScheduleRevisionEntity): Long

    @Query("UPDATE schedule_day_revisions SET revision = revision + 1 WHERE semesterId = :semesterId AND date = :date")
    suspend fun advance(semesterId: UUID, date: LocalDate)
}
