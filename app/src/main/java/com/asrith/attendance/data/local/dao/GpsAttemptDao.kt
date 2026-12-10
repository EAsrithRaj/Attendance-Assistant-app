package com.asrith.attendance.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asrith.attendance.data.local.entity.GpsAttemptEntity
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow

@Dao
internal interface GpsAttemptDao {
    @Query("SELECT * FROM gps_verification_attempts WHERE id = :id")
    suspend fun get(id: UUID): GpsAttemptEntity?
    @Query("SELECT * FROM gps_verification_attempts WHERE state IN ('PENDING', 'RUNNING') ORDER BY targetAt")
    suspend fun unfinished(): List<GpsAttemptEntity>
    @Query("SELECT id FROM gps_verification_attempts WHERE alertState = 'PENDING'")
    suspend fun pendingAlerts(): List<UUID>
    @Query("SELECT * FROM gps_verification_attempts WHERE date = :date")
    fun observeDate(date: LocalDate): Flow<List<GpsAttemptEntity>>
    @Insert suspend fun insert(attempt: GpsAttemptEntity)
    @Update suspend fun update(attempt: GpsAttemptEntity)
}
