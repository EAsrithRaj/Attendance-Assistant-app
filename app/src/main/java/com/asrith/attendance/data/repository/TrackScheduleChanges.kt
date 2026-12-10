package com.asrith.attendance.data.repository

import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.local.entity.ScheduleRevisionEntity
import com.asrith.attendance.domain.attendance.AttendanceForecast
import com.asrith.attendance.domain.attendance.coverageFields
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext

private class ScheduleChange(val db: AttendanceDatabase, val semesterId: UUID) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ScheduleChange>
}

/** Run inside the write transaction. Nested import operations are compared as a single commit. */
internal suspend fun <T> AttendanceDatabase.trackScheduleChanges(semesterId: UUID, action: suspend () -> T): T {
    val parent = coroutineContext[ScheduleChange]
    if (parent?.db === this && parent.semesterId == semesterId) return action()
    val before = scheduleSignatures(semesterId)
    val result = withContext(ScheduleChange(this, semesterId)) { action() }
    val after = scheduleSignatures(semesterId)
    for (date in before.keys + after.keys) {
        if (before[date] != after[date]) advanceScheduleDate(semesterId, date)
    }
    return result
}

private suspend fun AttendanceDatabase.scheduleSignatures(semesterId: UUID): Map<LocalDate, List<String?>> {
    val snapshot = RoomAttendanceForecastRepository(this).read(semesterId) ?: return emptyMap()
    val semester = snapshot.semester
    val forecast = AttendanceForecast.resolve(snapshot.copy(scheduleRevisions = emptyMap()),
        semester.startDate.atStartOfDay(semester.zoneId).toInstant().minusSeconds(1))
    return forecast.days.associate { it.date to it.coverageFields(semester.zoneId) }
}

/** A dated cancellation, restoration, or one-off insertion changes the schedule for this date. */
internal suspend fun AttendanceDatabase.advanceScheduleDate(semesterId: UUID, date: LocalDate) {
    val dao = scheduleRevisions()
    if (dao.insert(ScheduleRevisionEntity(semesterId, date, 1)) == -1L) dao.advance(semesterId, date)
}
