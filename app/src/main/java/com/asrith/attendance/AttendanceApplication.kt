package com.asrith.attendance

import android.app.Application
import com.asrith.attendance.data.backup.BackupPreferences
import com.asrith.attendance.data.backup.COVERAGE_PREFERENCES
import com.asrith.attendance.data.backup.PersonalWorkspaceFiles
import com.asrith.attendance.data.backup.WorkspaceBackup
import com.asrith.attendance.data.backup.WorkspaceFiles
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.domain.repository.AttendanceRepository
import com.asrith.attendance.domain.repository.AttendanceSummaryRepository
import com.asrith.attendance.domain.repository.SemesterCalendarRepository
import com.asrith.attendance.domain.repository.SessionRepository
import com.asrith.attendance.domain.repository.SubjectRepository
import com.asrith.attendance.domain.repository.TimetableRepository
import com.asrith.attendance.gps.GpsRuntime
import com.asrith.attendance.notifications.DailySummaryRuntime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class AttendanceApplication : Application() {
    private val workspaceFiles by lazy { PersonalWorkspaceFiles(this) }
    private val active by lazy { MutableStateFlow(PersonalAttendance(workspaceFiles.active())) }
    internal val workspaces get() = active.asStateFlow()
    private val personal get() = active.value.repositories
    internal val gps get() = active.value.gps
    internal val demo by lazy { DemoDataStore(this) }
    internal val intelligence get() = personal.intelligence
    internal val dailySummary get() = active.value.dailySummary
    internal val backup by lazy {
        WorkspaceBackup(workspaceFiles, { active.value.let { it.files to it.database } },
            { demo.state.value.workspace != null }, ::activate)
    }

    override fun onCreate() {
        super.onCreate()
        workspaceFiles.discardOrphans()
        dailySummary.start()
    }

    private suspend fun activate(files: WorkspaceFiles) {
        val previous = active.value
        val replacement = PersonalAttendance(files)
        try {
            replacement.database.openHelper.writableDatabase
            previous.dailySummary.retireAfter {
                previous.gps.retireAfter {
                    BackupPreferences.keepLocalDeliveryHistory(previous.files, files)
                    workspaceFiles.activate(files)
                }
            }
        } catch (failure: Exception) {
            replacement.database.close()
            throw failure
        }
        active.value = replacement
        replacement.dailySummary.start()
        // The new runtime reconciles against the restored settings and Room database.
        replacement.gps
    }

    val subjects: SubjectRepository get() = personal.subjects
    val calendar: SemesterCalendarRepository get() = personal.calendar
    val timetable: TimetableRepository get() = personal.timetable
    internal val timetableImport get() = personal.timetableImport
    val sessions: SessionRepository get() = personal.sessions
    val attendance: AttendanceRepository get() = personal.sessions
    val attendanceSummaries: AttendanceSummaryRepository get() = personal.summaries
}

internal class PersonalAttendance(val files: WorkspaceFiles) {
    val database = AttendanceDatabase.open(files.context, files.database)
    val repositories = AttendanceWorkspace(database, coveragePreferences = files.preferences(COVERAGE_PREFERENCES))
    val gps by lazy { GpsRuntime(files.context, database, repositories.sessions) }
    val dailySummary by lazy { DailySummaryRuntime(files.context, repositories) }
}
