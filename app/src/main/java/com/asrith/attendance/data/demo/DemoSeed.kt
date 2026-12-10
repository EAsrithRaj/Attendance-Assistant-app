package com.asrith.attendance.data.demo

import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.model.TimetablePeriod
import com.asrith.attendance.domain.model.TimetablePeriodRevision
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

internal object DemoSeed {
    val semesterId = id("semester")

    suspend fun populate(workspace: AttendanceWorkspace, clock: Clock, requestedZone: ZoneId) {
        val zone = requestedZone.takeIf { it.id in ZoneId.getAvailableZoneIds() } ?: ZoneId.of("UTC")
        val today = LocalDate.now(clock.withZone(zone))
        val first = today.minusWeeks(4)
        val last = today.plusWeeks(6)
        val subjects = listOf(
            "CS201" to "Data Structures",
            "CS220" to "Database Systems",
            "MA204" to "Discrete Mathematics",
            "CS230" to "Computer Networks",
            "CS240" to "Operating Systems",
            "CS250" to "Software Engineering",
            "CS221" to "Database Lab",
        ).map { (code, name) -> Subject(id(code), name, code, isActive = true) }
        subjects.forEach { workspace.subjects.saveSubject(it) }
        workspace.calendar.saveSemester(Semester(semesterId, "Demo · Computing Semester", first, last, last.plusDays(7), zone))

        val slots = (1..5).flatMap { weekday ->
            (0..2).map { slot ->
                val index = (weekday - 1) * 3 + slot
                val subject = subjects[index % subjects.size]
                val period = TimetablePeriod(id("period-$index"), semesterId, subject.id)
                val start = LocalTime.of(9 + slot, 0)
                val room = if (subject.code == "CS221") "Lab 2" else "${201 + index % 4}"
                val revision = TimetablePeriodRevision(period.id, first, last.plusDays(1), DayOfWeek.of(weekday), start, start.plusMinutes(50), room)
                workspace.timetable.createPeriod(period, revision)
                period to revision
            }
        }
        var historicalIndex = 0
        for (offset in 0L until 28L) {
            val day = first.plusDays(offset)
            slots.filter { (_, revision) -> revision.weekday == day.dayOfWeek }.forEach { (period, revision) ->
                val session = ClassSession(id("${period.id}/$day"), semesterId, period.subjectId, period.id, day,
                    revision.startTime, revision.endTime, revision.roomNumber)
                val status = when (historicalIndex++ % 13) {
                    3, 8 -> AttendanceStatus.ABSENT
                    11 -> AttendanceStatus.UNVERIFIED
                    else -> AttendanceStatus.PRESENT
                }
                workspace.sessions.saveManualAttendance(id("attendance/${session.id}"), session, null, status)
            }
        }
    }

    private fun id(value: String): UUID = UUID.nameUUIDFromBytes("attendance-demo-v1:$value".toByteArray(Charsets.UTF_8))
}
