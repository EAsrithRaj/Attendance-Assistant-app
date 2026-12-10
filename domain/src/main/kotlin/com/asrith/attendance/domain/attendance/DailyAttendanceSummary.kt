package com.asrith.attendance.domain.attendance

import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import com.asrith.attendance.domain.repository.AttendanceForecastSnapshot
import java.time.Instant
import java.time.LocalDate

data class DailyAttendanceSummary(
    val date: LocalDate,
    val completed: AttendanceCounts,
    val expectedUnmarked: Int,
    val unfinished: Int,
    val cancelled: Int,
    val invalidPeriods: Int,
    val overall: AttendanceProjection,
    val absenceBudget: Long?,
    val tomorrow: ForecastDay?,
    val recommendation: TomorrowLeave,
    val tomorrowCovered: Boolean,
) {
    companion object {
        fun resolve(
            snapshot: AttendanceForecastSnapshot,
            cutoff: Instant,
            coverage: TimetableCoverage,
        ): DailyAttendanceSummary {
            val forecast = AttendanceForecast.resolve(snapshot, cutoff)
            val confirmedThrough = coverage.confirmedThrough(forecast)
            val date = forecast.today
            val day = forecast.days.firstOrNull { it.date == date }
            val semester = snapshot.semester
            val saved = AttendanceCalculator.calculate(
                AttendanceSummaryScope(semester.id, semester.zoneId, date, date, forecast.asOf),
                snapshot.savedAttendance().filter { it.date == date },
            ).overall
            val periods = day?.periods.orEmpty()
            val completedWithoutResult = periods.count { it.endsAt <= forecast.asOf && it.recordedStatus == null }
            val leave = LeavePlanner.tomorrow(forecast, confirmedThrough)
            return DailyAttendanceSummary(
                date, saved,
                (completedWithoutResult - saved.unmarked).coerceAtLeast(0),
                periods.count { it.endsAt > forecast.asOf }, day?.cancelledCount ?: saved.cancelled,
                day?.invalidPeriods?.size ?: 0,
                forecast.current, forecast.actionableMisses, forecast.days.firstOrNull { it.date == leave.date }, leave,
                confirmedThrough != null && leave.date <= confirmedThrough,
            )
        }
    }
}
