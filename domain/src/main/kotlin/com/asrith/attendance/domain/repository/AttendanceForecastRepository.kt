package com.asrith.attendance.domain.repository

import com.asrith.attendance.domain.model.AttendanceRecord
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.SemesterDayOverride
import com.asrith.attendance.domain.scheduling.PeriodPlan
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow

data class AttendanceForecastSnapshot(
    val semester: Semester,
    val plans: List<PeriodPlan>,
    val overrides: List<SemesterDayOverride>,
    val sessions: List<ClassSession>,
    val attendance: List<AttendanceRecord>,
    val scheduleRevisions: Map<LocalDate, Long> = emptyMap(),
)

interface AttendanceForecastRepository {
    fun observe(semesterId: UUID): Flow<AttendanceForecastSnapshot?>
    suspend fun read(semesterId: UUID): AttendanceForecastSnapshot?
}
