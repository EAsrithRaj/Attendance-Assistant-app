package com.asrith.attendance.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.viewModelScope
import com.asrith.attendance.AttendanceApplication
import com.asrith.attendance.data.repository.AttendanceIntelligence
import com.asrith.attendance.domain.attendance.AttendanceCalculator
import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.SavedSessionAttendance
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.AttendanceRecord
import com.asrith.attendance.domain.model.AttendanceSummary
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.model.TimetablePeriod
import com.asrith.attendance.domain.model.TimetablePeriodRevision
import com.asrith.attendance.domain.repository.AttendanceRepository
import com.asrith.attendance.domain.repository.AttendanceSummaryRepository
import com.asrith.attendance.domain.repository.DATED_REMOVAL_REASON
import com.asrith.attendance.domain.repository.SemesterCalendarRepository
import com.asrith.attendance.domain.repository.SessionRepository
import com.asrith.attendance.domain.repository.SubjectRepository
import com.asrith.attendance.domain.repository.TimetableRepository
import com.asrith.attendance.domain.scheduling.PeriodPlan
import com.asrith.attendance.domain.scheduling.DatedClass
import com.asrith.attendance.domain.scheduling.DatedSchedule
import java.time.Instant
import java.time.LocalDate
import java.time.Clock
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal class ManagementViewModel(
    private val subjectRepository: SubjectRepository,
    private val calendarRepository: SemesterCalendarRepository,
    private val timetableRepository: TimetableRepository,
    private val sessionRepository: SessionRepository,
    private val attendanceRepository: AttendanceRepository,
    private val summaryRepository: AttendanceSummaryRepository,
    private val clock: Clock = Clock.systemUTC(),
    val intelligence: AttendanceIntelligence? = null,
) : ViewModel() {
    val subjects = subjectRepository.observeSubjects()
    val semesters = calendarRepository.observeSemesters()

    val now = flow {
        while (true) {
            emit(clock.instant())
            delay(30_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), clock.instant())

    fun today(zoneId: ZoneId): LocalDate = LocalDate.now(clock.withZone(zoneId))

    suspend fun saveSubject(subject: Subject) = subjectRepository.saveSubject(subject)
    suspend fun deactivateSubject(id: UUID) = subjectRepository.deactivateSubject(id)
    suspend fun saveSemester(semester: Semester) = calendarRepository.saveSemester(semester)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun periods(semesterId: UUID) = timetableRepository.observePeriods(semesterId).flatMapLatest { periods ->
        if (periods.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(periods.map { period ->
                timetableRepository.observeRevisions(period.id).map { PeriodPlan(period, it) }
            }) { it.toList() }
        }
    }

    suspend fun createPeriod(period: TimetablePeriod, revision: TimetablePeriodRevision) =
        timetableRepository.createPeriod(period, revision)

    suspend fun revisePeriod(revision: TimetablePeriodRevision) = timetableRepository.revisePeriod(revision)

    suspend fun endPeriod(periodId: UUID, from: LocalDate) = timetableRepository.endRevision(periodId, from)

    fun datedClasses(semester: Semester, date: LocalDate) = combine(
        periods(semester.id),
        calendarRepository.observeDayOverrides(semester.id, date, date),
        sessionRepository.observeSessions(semester.id, date, date),
        attendanceRepository.observeAttendance(semester.id, date, date),
    ) { plans, days, saved, attendance ->
        DatedSchedule.resolve(semester, date, days.singleOrNull(), plans, saved, attendance)
    }

    suspend fun confirmAttendance(draft: AttendanceChange, confirmDistinct: Boolean) {
        require(!draft.requiresDistinct || confirmDistinct) { "Confirm this is a separate class." }
        attendanceRepository.saveManualAttendance(
            draft.operationId, draft.row.session, draft.row.attendance?.revisionNumber, draft.status, confirmDistinct,
            restoreCancelled = draft.row.attendance?.status == AttendanceStatus.CANCELLED,
            reason = if (draft.remove) DATED_REMOVAL_REASON else if (draft.status == AttendanceStatus.CANCELLED) "Cancelled manually" else null,
        )
    }

    suspend fun saveDatedPeriod(operationId: UUID, original: DatedClass?, replacement: ClassSession, confirmDistinct: Boolean) {
        if (original == null) {
            sessionRepository.createSession(operationId, replacement, confirmDistinct)
        } else {
            sessionRepository.editDatedSession(operationId, original.session, original.attendance?.revisionNumber, replacement, confirmDistinct)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun attendanceSummary(semester: Semester) = now.flatMapLatest { cutoff ->
        val through = minOf(cutoff.atZone(semester.zoneId).toLocalDate(), semester.lastInstructionalDate)
        if (through < semester.startDate) {
            flowOf(null)
        } else {
            summaryRepository.observeSummary(AttendanceSummaryScope(
                semester.id, semester.zoneId, semester.startDate, through, cutoff,
            ))
        }
    }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun subjectAttendanceReports() = combine(semesters, now) { terms, cutoff ->
        terms.displayedSemester(cutoff)
    }.distinctUntilChanged().flatMapLatest { semester ->
        if (semester == null) flowOf(null) else attendanceSummary(semester).map { summary ->
            summary?.let { SubjectAttendanceReport(semester.name, it) }
        }
    }

    fun savedClasses(semesterId: UUID, from: LocalDate, through: LocalDate) = combine(
        sessionRepository.observeSessions(semesterId, from, through),
        attendanceRepository.observeAttendance(semesterId, from, through),
    ) { sessions, attendance ->
        val results = attendance.associateBy(AttendanceRecord::sessionId)
        sessions.map { DatedClass(it, results[it.id], persisted = true) }
    }

    fun calendarMonth(semesters: List<Semester>, from: LocalDate, through: LocalDate) =
        semesters.filter { it.startDate <= through && it.lastInstructionalDate >= from }.map { semester ->
            combine(savedClasses(semester.id, from, through), now) { rows, cutoff ->
                val recorded = rows.filter { it.attendance != null }.mapTo(mutableSetOf()) { it.session.date }
                val completed = rows.groupBy { it.session.date }.values.map { day ->
                    AttendanceCalculator.calculate(
                        AttendanceSummaryScope(semester.id, semester.zoneId, from, through, cutoff),
                        day.map { row ->
                            val session = row.session
                            SavedSessionAttendance(session.id, session.semesterId, session.subjectId, session.date,
                                session.startTime, session.endTime, row.attendance?.status)
                        },
                    ).overall
                }
                CalendarMonthData(recorded, completed)
            }
        }.let { sources ->
            if (sources.isEmpty()) flowOf(CalendarMonthData(emptySet(), emptyList())) else combine(sources) { months ->
                CalendarMonthData(months.flatMap { it.recordedDates }.toSet(), months.flatMap { it.days })
            }
        }.distinctUntilChanged()

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as AttendanceApplication
                ManagementViewModel(app.subjects, app.calendar, app.timetable, app.sessions, app.attendance,
                    app.attendanceSummaries, intelligence = app.intelligence)
            }
        }
    }
}



internal data class CalendarMonthData(val recordedDates: Set<LocalDate>, val days: List<AttendanceCounts>)
internal data class SubjectAttendanceReport(val semesterName: String, val summary: AttendanceSummary)

internal fun List<Semester>.displayedSemester(now: Instant): Semester? =
    lastOrNull { now.atZone(it.zoneId).toLocalDate() in it.startDate..it.endDate }
        ?: lastOrNull { now.atZone(it.zoneId).toLocalDate() >= it.startDate }
        ?: firstOrNull()
