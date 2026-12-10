package com.asrith.attendance.domain.attendance

import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.AttendanceSummary
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import com.asrith.attendance.domain.model.SavedSessionAttendance
import com.asrith.attendance.domain.scheduling.SessionInterval
import java.util.UUID

object AttendanceCalculator {
    fun calculate(scope: AttendanceSummaryScope, sessions: Iterable<SavedSessionAttendance>): AttendanceSummary {
        val overall = MutableCounts()
        val bySubject = mutableMapOf<UUID, MutableCounts>()
        val countedSessions = mutableSetOf<UUID>()
        val invalidIntervals = mutableSetOf<UUID>()
        for (session in sessions) {
            if (session.semesterId != scope.semesterId || session.date < scope.from || session.date > scope.through) continue
            val interval = SessionInterval.resolve(session.date, session.startTime, session.endTime, scope.zoneId)
            if (interval == null) {
                if (session.status != AttendanceStatus.CANCELLED) invalidIntervals.add(session.sessionId)
                continue
            }
            if (interval.end > scope.asOf) continue

            require(countedSessions.add(session.sessionId)) { "Duplicate attendance input for session ${session.sessionId}" }
            overall.add(session.status)
            bySubject.getOrPut(session.subjectId, ::MutableCounts).add(session.status)
        }
        return AttendanceSummary(overall.snapshot(), bySubject.mapValues { it.value.snapshot() }, invalidIntervals)
    }

    private class MutableCounts {
        private var present = 0
        private var absent = 0
        private var unverified = 0
        private var unmarked = 0
        private var cancelled = 0

        fun add(status: AttendanceStatus?) {
            when (status) {
                AttendanceStatus.PRESENT -> present++
                AttendanceStatus.ABSENT -> absent++
                AttendanceStatus.UNVERIFIED -> unverified++
                AttendanceStatus.CANCELLED -> cancelled++
                null -> unmarked++
            }
        }

        fun snapshot() = AttendanceCounts(present, absent, unverified, unmarked, cancelled)
    }
}
