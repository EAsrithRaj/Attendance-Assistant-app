package com.asrith.attendance.domain.repository

import com.asrith.attendance.domain.model.*
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow

class PersistenceConflict(message: String) : IllegalStateException(message)

interface SubjectRepository {
    fun observeSubjects(activeOnly: Boolean = false): Flow<List<Subject>>
    suspend fun subject(id: UUID): Subject?
    suspend fun saveSubject(subject: Subject)
    suspend fun deactivateSubject(id: UUID)
}

interface SemesterCalendarRepository {
    fun observeSemesters(): Flow<List<Semester>>
    suspend fun semester(id: UUID): Semester?
    suspend fun saveSemester(semester: Semester)
    fun observeDayOverrides(semesterId: UUID, from: LocalDate, through: LocalDate): Flow<List<SemesterDayOverride>>
    suspend fun saveDayOverride(day: SemesterDayOverride)
    suspend fun removeDayOverride(semesterId: UUID, date: LocalDate)
}

interface TimetableRepository {
    fun observePeriods(semesterId: UUID): Flow<List<TimetablePeriod>>
    fun observeRevisions(periodId: UUID): Flow<List<TimetablePeriodRevision>>
    suspend fun createPeriod(period: TimetablePeriod, firstRevision: TimetablePeriodRevision)
    suspend fun revisePeriod(revision: TimetablePeriodRevision)
    /** End coverage on [from]; a wholly future revision can be withdrawn at its start. */
    suspend fun endRevision(periodId: UUID, from: LocalDate)
    suspend fun scheduledRevisions(semesterId: UUID, date: LocalDate): List<TimetablePeriodRevision>
}
