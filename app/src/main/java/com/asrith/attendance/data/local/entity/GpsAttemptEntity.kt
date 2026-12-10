package com.asrith.attendance.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate
import java.util.UUID

@Entity(
    tableName = "gps_verification_attempts",
    foreignKeys = [ForeignKey(
        entity = ClassSessionEntity::class, parentColumns = ["id"],
        childColumns = ["sessionId"], onDelete = ForeignKey.RESTRICT,
    )],
    indices = [Index(value = ["sessionId"], unique = true), Index(value = ["state", "targetAt"]),
        Index(value = ["date"]), Index(value = ["alertState"])],
)
internal data class GpsAttemptEntity(
    @PrimaryKey val id: UUID,
    val semesterId: UUID,
    val date: LocalDate,
    val periodId: UUID?,
    val plannedSessionId: UUID,
    val sessionId: UUID? = null,
    val planVersion: String,
    val settingsVersion: String,
    val targetAt: Long,
    val deadlineAt: Long,
    val plannedAt: Long,
    val plannedElapsedMillis: Long,
    val plannedBootCount: Int?,
    val radiusMetres: Int,
    val state: String = "PENDING",
    val runToken: UUID? = null,
    val leaseUntil: Long? = null,
    val startedAt: Long? = null,
    val startedElapsedMillis: Long? = null,
    val bootCount: Int? = null,
    val expectedRevision: Long? = null,
    val finishedAt: Long? = null,
    val reason: String? = null,
    val distanceMetres: Int? = null,
    val accuracyMetres: Int? = null,
    val fixAgeSeconds: Int? = null,
    val appliedRevision: Long? = null,
    val alertState: String = "NONE",
)
