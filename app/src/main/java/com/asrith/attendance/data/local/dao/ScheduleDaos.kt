package com.asrith.attendance.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asrith.attendance.data.local.entity.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow

@Dao
internal interface SubjectDao {
    @Query("SELECT * FROM subjects ORDER BY id")
    suspend fun all(): List<SubjectEntity>
    @Query("SELECT * FROM subjects WHERE NOT :activeOnly OR isActive = 1 ORDER BY name COLLATE NOCASE, id")
    fun observe(activeOnly: Boolean): Flow<List<SubjectEntity>>
    @Query("SELECT * FROM subjects WHERE id = :id")
    suspend fun get(id: UUID): SubjectEntity?
    @Insert suspend fun insert(subject: SubjectEntity)
    @Update suspend fun update(subject: SubjectEntity)
    @Query("UPDATE subjects SET isActive = 0 WHERE id = :id")
    suspend fun deactivate(id: UUID)
}

@Dao
internal interface SemesterDao {
    @Query("SELECT * FROM semesters ORDER BY startDate, id")
    suspend fun all(): List<SemesterEntity>
    @Query("SELECT * FROM semesters ORDER BY startDate, id")
    fun observe(): Flow<List<SemesterEntity>>
    @Query("SELECT * FROM semesters WHERE id = :id")
    suspend fun get(id: UUID): SemesterEntity?
    @Insert suspend fun insert(semester: SemesterEntity)
    @Update suspend fun update(semester: SemesterEntity)
}

@Dao
internal interface SemesterDayOverrideDao {
    @Query("SELECT * FROM semester_day_overrides WHERE semesterId = :semesterId AND date >= :from AND date < :until")
    suspend fun inRange(semesterId: UUID, from: LocalDate, until: LocalDate): List<SemesterDayOverrideEntity>
    @Query("SELECT * FROM semester_day_overrides WHERE semesterId = :semesterId AND date BETWEEN :from AND :through ORDER BY date")
    fun observe(semesterId: UUID, from: LocalDate, through: LocalDate): Flow<List<SemesterDayOverrideEntity>>
    @Query("SELECT * FROM semester_day_overrides WHERE semesterId = :semesterId AND date = :date")
    suspend fun get(semesterId: UUID, date: LocalDate): SemesterDayOverrideEntity?
    @Insert suspend fun insert(day: SemesterDayOverrideEntity)
    @Update suspend fun update(day: SemesterDayOverrideEntity)
    @Query("DELETE FROM semester_day_overrides WHERE semesterId = :semesterId AND date = :date")
    suspend fun remove(semesterId: UUID, date: LocalDate)

    @Query("""
        SELECT DISTINCT p.id FROM class_sessions s
        JOIN timetable_periods p ON p.id = s.periodId
        LEFT JOIN attendance_records a ON a.sessionId = s.id
        WHERE s.semesterId = :semesterId AND s.date = :date AND (a.status IS NULL OR a.status != 'CANCELLED')
    """)
    suspend fun activeSessionPeriodIds(semesterId: UUID, date: LocalDate): List<UUID>
}

@Dao
internal interface TimetableDao {
    @Query("SELECT * FROM timetable_periods WHERE semesterId = :semesterId ORDER BY id")
    suspend fun periodsInSemester(semesterId: UUID): List<TimetablePeriodEntity>
    @Query("""
        SELECT r.* FROM timetable_period_revisions r JOIN timetable_periods p ON p.id = r.periodId
        WHERE p.semesterId = :semesterId AND r.effectiveUntilExclusive > :from
        ORDER BY r.effectiveFrom, r.periodId
    """)
    suspend fun futureRevisions(semesterId: UUID, from: LocalDate): List<TimetablePeriodRevisionEntity>
    @Query("SELECT * FROM timetable_periods WHERE semesterId = :semesterId ORDER BY id")
    fun observePeriods(semesterId: UUID): Flow<List<TimetablePeriodEntity>>
    @Query("SELECT * FROM timetable_periods WHERE id = :id")
    suspend fun period(id: UUID): TimetablePeriodEntity?
    @Query("SELECT * FROM timetable_period_revisions WHERE periodId = :periodId ORDER BY effectiveFrom")
    fun observeRevisions(periodId: UUID): Flow<List<TimetablePeriodRevisionEntity>>
    @Query("""
        SELECT * FROM timetable_period_revisions
        WHERE periodId = :periodId AND effectiveFrom <= :date AND :date < effectiveUntilExclusive
    """)
    suspend fun revisionOn(periodId: UUID, date: LocalDate): TimetablePeriodRevisionEntity?
    @Query("""
        SELECT r.* FROM timetable_period_revisions r JOIN timetable_periods p ON p.id = r.periodId
        WHERE p.semesterId = :semesterId AND r.effectiveFrom <= :date
          AND :date < r.effectiveUntilExclusive AND r.weekday = :weekday
        ORDER BY r.startTime, r.periodId
    """)
    suspend fun scheduled(semesterId: UUID, date: LocalDate, weekday: DayOfWeek): List<TimetablePeriodRevisionEntity>
    @Insert suspend fun insertPeriod(period: TimetablePeriodEntity)
    @Insert suspend fun insertRevision(revision: TimetablePeriodRevisionEntity)
    @Query("""
        UPDATE timetable_period_revisions SET effectiveUntilExclusive = :until
        WHERE periodId = :periodId AND effectiveFrom = :start
    """)
    suspend fun shortenRevision(periodId: UUID, start: LocalDate, until: LocalDate)
    @Query("DELETE FROM timetable_period_revisions WHERE periodId = :periodId AND effectiveFrom = :start")
    suspend fun withdrawRevision(periodId: UUID, start: LocalDate)
    @Query("""
        SELECT EXISTS(
            SELECT 1 FROM class_sessions s LEFT JOIN attendance_records a ON a.sessionId = s.id
            WHERE s.periodId = :periodId AND s.date >= :from AND s.date < :until
              AND (a.status IS NULL OR a.status != 'CANCELLED')
        )
    """)
    suspend fun hasActiveSessions(periodId: UUID, from: LocalDate, until: LocalDate): Boolean
    @Query("SELECT EXISTS(SELECT 1 FROM class_sessions WHERE periodId = :periodId AND date >= :from AND date < :until)")
    suspend fun hasSavedSessions(periodId: UUID, from: LocalDate, until: LocalDate): Boolean
}
