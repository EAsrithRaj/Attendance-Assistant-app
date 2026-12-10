package com.asrith.attendance.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.VerificationMethod
import java.time.Instant
import java.util.UUID

@Entity(
    tableName = "attendance_records",
    foreignKeys = [ForeignKey(ClassSessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("sessionId", unique = true)],
)
internal data class AttendanceRecordEntity(
    @PrimaryKey val id: UUID,
    val sessionId: UUID,
    val status: AttendanceStatus,
    val method: VerificationMethod,
    val createdAt: Instant,
    val recordedAt: Instant,
    val revisionNumber: Long,
    val note: String?,
)

@Entity(
    tableName = "attendance_revisions",
    primaryKeys = ["recordId", "revisionNumber"],
    foreignKeys = [ForeignKey(
        AttendanceRecordEntity::class, ["id"], ["recordId"], onDelete = ForeignKey.RESTRICT,
    )],
)
internal data class AttendanceRevisionEntity(
    val recordId: UUID,
    val revisionNumber: Long,
    val previousStatus: AttendanceStatus,
    val previousMethod: VerificationMethod,
    val previousRecordedAt: Instant,
    val previousNote: String?,
    val changedAt: Instant,
    val changeReason: String?,
)

@Entity(
    tableName = "write_receipts",
    foreignKeys = [
        ForeignKey(ClassSessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(ClassSessionEntity::class, ["id"], ["replacementSessionId"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(AttendanceRecordEntity::class, ["id"], ["attendanceRecordId"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("sessionId"), Index("replacementSessionId"), Index("attendanceRecordId")],
)
internal data class WriteReceiptEntity(
    @PrimaryKey val operationId: UUID,
    val commandType: String,
    val requestFingerprint: String,
    val sessionId: UUID,
    val replacementSessionId: UUID?,
    val attendanceRecordId: UUID?,
    val appliedRevisionNumber: Long?,
)
