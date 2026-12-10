package com.asrith.attendance.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.asrith.attendance.data.local.entity.*
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.VerificationMethod
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.flow.Flow

internal data class SavedAttendanceRow(
    val sessionId: UUID,
    val semesterId: UUID,
    val subjectId: UUID,
    val date: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val currentStatus: AttendanceStatus?,
)

@Dao
internal interface ClassSessionDao {
    @Query("SELECT * FROM class_sessions WHERE semesterId = :semesterId AND date >= :from AND date < :until")
    suspend fun inRange(semesterId: UUID, from: LocalDate, until: LocalDate): List<ClassSessionEntity>
    @Query("SELECT * FROM class_sessions WHERE semesterId = :semesterId AND date = :date")
    suspend fun onDate(semesterId: UUID, date: LocalDate): List<ClassSessionEntity>
    @Query("SELECT * FROM class_sessions WHERE id = :id")
    suspend fun get(id: UUID): ClassSessionEntity?
    @Query("SELECT * FROM class_sessions WHERE periodId = :periodId AND date = :date")
    suspend fun recurring(periodId: UUID, date: LocalDate): ClassSessionEntity?
    @Query("""
        SELECT * FROM class_sessions WHERE semesterId = :semesterId AND date BETWEEN :from AND :through
        ORDER BY date, startTime, id
    """)
    fun observe(semesterId: UUID, from: LocalDate, through: LocalDate): Flow<List<ClassSessionEntity>>
    @Query("""
        SELECT s.id AS sessionId, s.semesterId, s.subjectId, s.date, s.startTime, s.endTime, a.status AS currentStatus
        FROM class_sessions s
        LEFT JOIN attendance_records a ON a.sessionId = s.id
        WHERE s.semesterId = :semesterId AND s.date BETWEEN :from AND :through
        ORDER BY s.date, s.startTime, s.id
    """)
    fun observeSavedAttendance(semesterId: UUID, from: LocalDate, through: LocalDate): Flow<List<SavedAttendanceRow>>
    @Query("""
        SELECT * FROM class_sessions
        WHERE semesterId = :semesterId AND date = :date AND subjectId = :subjectId AND startTime = :startTime
        ORDER BY id
    """)
    suspend fun sameTime(semesterId: UUID, date: LocalDate, subjectId: UUID, startTime: LocalTime): List<ClassSessionEntity>
    @Insert suspend fun insert(session: ClassSessionEntity)
}

@Dao
internal interface AttendanceDao {
    @Query("""
        SELECT a.* FROM attendance_records a JOIN class_sessions s ON s.id = a.sessionId
        WHERE s.semesterId = :semesterId AND s.date >= :from AND s.date < :until
    """)
    suspend fun inRange(semesterId: UUID, from: LocalDate, until: LocalDate): List<AttendanceRecordEntity>
    @Query("SELECT * FROM attendance_records WHERE sessionId = :sessionId")
    suspend fun get(sessionId: UUID): AttendanceRecordEntity?
    @Query("""
        SELECT a.* FROM attendance_records a JOIN class_sessions s ON s.id = a.sessionId
        WHERE s.semesterId = :semesterId AND s.date BETWEEN :from AND :through
        ORDER BY s.date, s.startTime, s.id
    """)
    fun observe(semesterId: UUID, from: LocalDate, through: LocalDate): Flow<List<AttendanceRecordEntity>>
    @Query("SELECT * FROM attendance_revisions WHERE recordId = :recordId ORDER BY revisionNumber")
    suspend fun history(recordId: UUID): List<AttendanceRevisionEntity>
    @Insert suspend fun insert(record: AttendanceRecordEntity)
    @Insert suspend fun archive(revision: AttendanceRevisionEntity)
    @Query("""
        UPDATE attendance_records SET status = :status, method = :method, recordedAt = :recordedAt,
            revisionNumber = revisionNumber + 1, note = :note
        WHERE id = :id AND revisionNumber = :expectedRevision
    """)
    suspend fun advance(
        id: UUID,
        expectedRevision: Long,
        status: AttendanceStatus,
        method: VerificationMethod,
        recordedAt: Instant,
        note: String?,
    ): Int
}

@Dao
internal interface WriteReceiptDao {
    @Query("SELECT * FROM write_receipts WHERE operationId = :operationId")
    suspend fun get(operationId: UUID): WriteReceiptEntity?
    @Query("SELECT EXISTS(SELECT 1 FROM write_receipts WHERE sessionId = :sessionId AND replacementSessionId IS NOT NULL)")
    suspend fun hasReplacement(sessionId: UUID): Boolean
    @Insert suspend fun insert(receipt: WriteReceiptEntity)
}
