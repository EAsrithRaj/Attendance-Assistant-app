package com.asrith.attendance.data.repository

import com.asrith.attendance.domain.attendance.AttendanceForecast
import com.asrith.attendance.domain.attendance.DailyAttendanceSummary
import com.asrith.attendance.domain.attendance.TimetableCoverage
import com.asrith.attendance.domain.repository.AttendanceForecastRepository
import com.asrith.attendance.domain.repository.PersistenceConflict
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

internal data class ForecastState(
    val forecast: AttendanceForecast,
    val confirmedThrough: LocalDate?,
    val invalidatedOn: LocalDate?,
)

internal class AttendanceIntelligence(
    private val repository: AttendanceForecastRepository,
    private val coverage: TimetableCoverageStore,
    private val clock: Clock,
) {
    fun observe(semesterId: UUID, now: Flow<Instant>): Flow<ForecastState?> {
        val forecasts = combine(repository.observe(semesterId), now) { snapshot, instant ->
            snapshot?.let { AttendanceForecast.resolve(it, instant) }
        }
        return combine(forecasts, coverage.observe(semesterId)) { forecast, stored ->
            if (forecast == null) return@combine null
            val valid = stored.reconcile(forecast)
            if (valid != stored) {
                // A collector may still be showing an older Room emission when the user confirms a new review.
                val current = repository.read(semesterId)?.let { AttendanceForecast.resolve(it, clock.instant()) }
                if (current != null) coverage.replaceIfCurrent(semesterId, stored, stored.reconcile(current))
            }
            ForecastState(forecast, valid.confirmedThrough(forecast),
                valid.invalidatedOn?.takeIf { it >= forecast.planningStart })
        }.flowOn(Dispatchers.Default)
    }

    suspend fun dailySummary(semesterId: UUID, cutoff: Instant): DailyAttendanceSummary? = withContext(Dispatchers.Default) {
        val snapshot = repository.read(semesterId) ?: return@withContext null
        DailyAttendanceSummary.resolve(snapshot, cutoff, coverage.observe(semesterId).first())
    }

    suspend fun confirm(displayed: AttendanceForecast, through: LocalDate) = withContext(Dispatchers.Default) {
        val id = displayed.semester.id
        val approved = TimetableCoverage.confirm(displayed, through)
        val current = repository.read(id)?.let { AttendanceForecast.resolve(it, clock.instant()) }
        if (current == null || through !in current.planningStart..current.semester.lastInstructionalDate ||
            TimetableCoverage.confirm(current, through) != approved
        ) throw PersistenceConflict("The timetable changed. Review the dates again before confirming coverage.")
        coverage.save(id, approved)
    }
}
