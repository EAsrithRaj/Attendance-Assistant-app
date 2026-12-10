package com.asrith.attendance.data.repository

import androidx.room.withTransaction
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.mapper.toDomain
import com.asrith.attendance.domain.repository.AttendanceForecastRepository
import com.asrith.attendance.domain.repository.AttendanceForecastSnapshot
import com.asrith.attendance.domain.scheduling.PeriodPlan
import java.util.UUID
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal class RoomAttendanceForecastRepository(private val db: AttendanceDatabase) : AttendanceForecastRepository {
    override fun observe(semesterId: UUID) = db.invalidationTracker.createFlow(
        "semesters", "timetable_periods", "timetable_period_revisions", "semester_day_overrides",
        "class_sessions", "attendance_records", "schedule_day_revisions",
    ).map { read(semesterId) }.distinctUntilChanged()

    override suspend fun read(semesterId: UUID): AttendanceForecastSnapshot? = db.withTransaction {
        val semester = db.semesters().get(semesterId)?.toDomain() ?: return@withTransaction null
        val from = semester.startDate
        val until = semester.lastInstructionalDate.plusDays(1)
        val revisions = db.timetable().futureRevisions(semesterId, from).groupBy { it.periodId }
        AttendanceForecastSnapshot(
            semester,
            db.timetable().periodsInSemester(semesterId).map { period ->
                PeriodPlan(period.toDomain(), revisions[period.id].orEmpty().map { it.toDomain() })
            },
            db.dayOverrides().inRange(semesterId, from, until).map { it.toDomain() },
            db.sessions().inRange(semesterId, from, until).map { it.toDomain() },
            db.attendance().inRange(semesterId, from, until).map { it.toDomain() },
            db.scheduleRevisions().forSemester(semesterId).associate { it.date to it.revision },
        )
    }
}
