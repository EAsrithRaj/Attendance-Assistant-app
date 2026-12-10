package com.asrith.attendance.data.repository

import com.asrith.attendance.data.local.dao.ClassSessionDao
import com.asrith.attendance.domain.attendance.AttendanceCalculator
import com.asrith.attendance.domain.model.AttendanceSummary
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import com.asrith.attendance.domain.model.SavedSessionAttendance
import com.asrith.attendance.domain.repository.AttendanceSummaryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal class RoomAttendanceSummaryRepository(private val sessions: ClassSessionDao) : AttendanceSummaryRepository {
    override fun observeSummary(scope: AttendanceSummaryScope): Flow<AttendanceSummary> =
        sessions.observeSavedAttendance(scope.semesterId, scope.from, scope.through)
            .map { rows ->
                val inputs = rows.map { row ->
                    SavedSessionAttendance(row.sessionId, row.semesterId, row.subjectId, row.date, row.startTime, row.endTime, row.currentStatus)
                }
                AttendanceCalculator.calculate(scope, inputs)
            }
            .distinctUntilChanged()
}
