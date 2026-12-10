package com.asrith.attendance.data.repository

import android.content.SharedPreferences
import com.asrith.attendance.data.local.AttendanceDatabase
import java.time.Clock

internal class AttendanceWorkspace(
    db: AttendanceDatabase,
    val clock: Clock = Clock.systemUTC(),
    coveragePreferences: SharedPreferences? = null,
) {
    val subjects = RoomSubjectRepository(db)
    val calendar = RoomSemesterCalendarRepository(db)
    val timetable = RoomTimetableRepository(db, clock)
    val timetableImport = RoomTimetableImportRepository(db, subjects, timetable, clock)
    val sessions = RoomSessionAttendanceRepository(db, clock)
    val summaries = RoomAttendanceSummaryRepository(db.sessions())
    val forecasts = RoomAttendanceForecastRepository(db)
    val intelligence = AttendanceIntelligence(forecasts, TimetableCoverageStore(coveragePreferences), clock)
}
