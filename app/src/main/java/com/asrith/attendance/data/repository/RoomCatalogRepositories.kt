package com.asrith.attendance.data.repository

import androidx.room.withTransaction
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.mapper.toDomain
import com.asrith.attendance.data.mapper.toEntity
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.SemesterDayOverride
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.repository.SemesterCalendarRepository
import com.asrith.attendance.domain.repository.SubjectRepository
import com.asrith.attendance.domain.scheduling.ScheduleRules
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.map

internal class RoomSubjectRepository(private val db: AttendanceDatabase) : SubjectRepository {
    private val dao = db.subjects()
    override fun observeSubjects(activeOnly: Boolean) = dao.observe(activeOnly).map { rows -> rows.map { it.toDomain() } }
    override suspend fun subject(id: UUID) = dao.get(id)?.toDomain()

    override suspend fun saveSubject(subject: Subject) = db.withTransaction {
        require(subject.name.isNotBlank()) { "Subject name is required" }
        if (dao.get(subject.id) == null) dao.insert(subject.toEntity()) else dao.update(subject.toEntity())
    }

    override suspend fun deactivateSubject(id: UUID) = dao.deactivate(id)
}

internal class RoomSemesterCalendarRepository(private val db: AttendanceDatabase) : SemesterCalendarRepository {
    private val semesters = db.semesters()
    private val days = db.dayOverrides()

    override fun observeSemesters() = semesters.observe().map { rows -> rows.map { it.toDomain() } }
    override suspend fun semester(id: UUID) = semesters.get(id)?.toDomain()

    override suspend fun saveSemester(semester: Semester) = db.withTransaction {
        require(semester.name.isNotBlank()) { "Semester name is required" }
        ScheduleRules.requireSemester(semester)
        if (semesters.get(semester.id) == null) semesters.insert(semester.toEntity())
        else db.trackScheduleChanges(semester.id) { semesters.update(semester.toEntity()) }
    }

    override fun observeDayOverrides(semesterId: UUID, from: LocalDate, through: LocalDate) =
        days.observe(semesterId, from, through).map { rows -> rows.map { it.toDomain() } }

    override suspend fun saveDayOverride(day: SemesterDayOverride) = db.withTransaction {
        val semester = requireNotNull(semesters.get(day.semesterId)) { "Unknown semester" }.toDomain()
        ScheduleRules.requireDayOverride(semester, day)
        val previous = days.get(day.semesterId, day.date)
        requireCompatibleDayEdit(day.semesterId, day.date, previous?.toDomain(), day)
        db.trackScheduleChanges(day.semesterId) {
            if (previous == null) days.insert(day.toEntity()) else days.update(day.toEntity())
        }
    }

    override suspend fun removeDayOverride(semesterId: UUID, date: LocalDate) = db.withTransaction {
        val previous = days.get(semesterId, date) ?: return@withTransaction
        requireCompatibleDayEdit(semesterId, date, previous.toDomain(), null)
        db.trackScheduleChanges(semesterId) { days.remove(semesterId, date) }
    }

    private suspend fun requireCompatibleDayEdit(
        semesterId: UUID,
        date: LocalDate,
        previous: SemesterDayOverride?,
        next: SemesterDayOverride?,
    ) {
        val previousWeekday = ScheduleRules.timetableWeekday(date, previous)
        val nextWeekday = ScheduleRules.timetableWeekday(date, next)
        if (previousWeekday == nextWeekday) return
        val affected = days.activeSessionPeriodIds(semesterId, date).filter { periodId ->
            db.timetable().revisionOn(periodId, date)?.weekday != nextWeekday || nextWeekday == null
        }
        if (affected.isNotEmpty()) {
            throw PersistenceConflict("Reconcile saved sessions before changing the calendar on $date")
        }
    }
}
