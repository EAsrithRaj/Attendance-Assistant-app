package com.asrith.attendance.domain.repository

import com.asrith.attendance.domain.model.AttendanceSummary
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import kotlinx.coroutines.flow.Flow

interface AttendanceSummaryRepository {
    /** Observe the current results of saved sessions for a fixed class-end cutoff. */
    fun observeSummary(scope: AttendanceSummaryScope): Flow<AttendanceSummary>
}
