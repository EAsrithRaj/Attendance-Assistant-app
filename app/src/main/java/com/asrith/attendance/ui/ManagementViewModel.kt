package com.asrith.attendance.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.asrith.attendance.AttendanceApplication
import com.asrith.attendance.data.repository.AttendanceIntelligence
import com.asrith.attendance.domain.attendance.AttendanceCalculator
import com.asrith.attendance.domain.attendance.AttendanceScenario
import com.asrith.attendance.domain.model.AttendanceCounts
import com.asrith.attendance.domain.model.AttendanceRecord
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.AttendanceSummary
import com.asrith.attendance.domain.model.AttendanceSummaryScope
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.SavedSessionAttendance
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.SemesterDayOverride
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
import com.asrith.attendance.domain.scheduling.DatedClass
import com.asrith.attendance.domain.scheduling.DatedSchedule
import com.asrith.attendance.domain.scheduling.PeriodPlan
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

internal data class PlannerDraft(
    val semesterId: UUID? = null,
    val date: LocalDate? = null,
    val scenario: AttendanceScenario? = null,
)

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
    // Hypothetical choices belong to this workspace session only.
    private val pendingPlan = MutableStateFlow(PlannerDraft())
    val plan = pendingPlan.asStateFlow()
    fun updatePlan(value: PlannerDraft) { pendingPlan.value = value }

    val subjects = subjectRepository.observeSubjects()
    val semesters = calendarRepository.observeSemesters()

    // Refresh the cutoff on commit too. A period can end while its confirmation is open.
    private val attendanceVersion = MutableStateFlow(0L)
    private val ticks = flow {
        while (true) {
            emit(Unit)
            delay(30_000)
        }
    }
    private val snapshot = combine(ticks, attendanceVersion) { _, version -> clock.instant() to version }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), clock.instant() to 0L)
    val now = snapshot.map { it.first }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), clock.instant())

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
        savedClasses(semester.id, date, date),
    ) { plans, days, saved ->
        DatedSchedule.resolve(semester, date, days.singleOrNull(), plans,
            saved.map { it.session }, saved.mapNotNull { it.attendance })
    }

    suspend fun confirmAttendance(draft: AttendanceChange, confirmDistinct: Boolean) {
        require(!draft.requiresDistinct || confirmDistinct) { "Confirm this is a separate class." }
        attendanceRepository.saveManualAttendance(
            draft.operationId, draft.row.session, draft.row.attendance?.revisionNumber, draft.status, confirmDistinct,
            restoreCancelled = draft.row.attendance?.status == AttendanceStatus.CANCELLED,
            reason = if (draft.remove) DATED_REMOVAL_REASON else if (draft.status == AttendanceStatus.CANCELLED) "Cancelled manually" else null,
        )
        attendanceVersion.update { it + 1 }
    }

    suspend fun saveDatedPeriod(operationId: UUID, original: DatedClass?, replacement: ClassSession, confirmDistinct: Boolean) {
        if (original == null) {
            sessionRepository.createSession(operationId, replacement, confirmDistinct)
        } else {
            sessionRepository.editDatedSession(operationId, original.session, original.attendance?.revisionNumber, replacement, confirmDistinct)
        }
        attendanceVersion.update { it + 1 }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun attendanceSummary(semester: Semester) = snapshot.flatMapLatest { (cutoff, _) ->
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

    // A local commit must be visible even if a live query hasn't received its invalidation yet.
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun savedClasses(semesterId: UUID, from: LocalDate, through: LocalDate) =
        attendanceVersion.flatMapLatest {
            combine(
                sessionRepository.observeSessions(semesterId, from, through),
                attendanceRepository.observeAttendance(semesterId, from, through),
            ) { sessions, attendance ->
                val results = attendance.associateBy(AttendanceRecord::sessionId)
                sessions.map { DatedClass(it, results[it.id], persisted = true) }
            }
        }.distinctUntilChanged()

    fun dayOverride(semesterId: UUID, date: LocalDate) =
        calendarRepository.observeDayOverrides(semesterId, date, date).map { it.singleOrNull() }

    suspend fun setDayOverride(semesterId: UUID, date: LocalDate, override: SemesterDayOverride?) {
        if (override == null) calendarRepository.removeDayOverride(semesterId, date)
        else calendarRepository.saveDayOverride(override)
    }

    fun subjectHistory(semester: Semester, subjectId: UUID) =
        savedClasses(semester.id, semester.startDate, semester.lastInstructionalDate).map { rows ->
            rows.filter { it.session.subjectId == subjectId }
                .sortedWith(compareByDescending<DatedClass> { it.session.date }.thenBy { it.session.startTime })
        }.distinctUntilChanged().flowOn(Dispatchers.Default)

    fun calendarMonth(semesters: List<Semester>, from: LocalDate, through: LocalDate) =
        semesters.filter { it.startDate <= through && it.endDate >= from }.map { semester ->
            combine(
                periods(semester.id), calendarRepository.observeDayOverrides(semester.id, from, through),
                savedClasses(semester.id, from, through), now,
            ) { plans, overrides, rows, cutoff ->
                val byDate = rows.groupBy { it.session.date }
                val exceptions = overrides.associateBy { it.date }
                val scope = AttendanceSummaryScope(semester.id, semester.zoneId, from, through, cutoff)
                val first = maxOf(from, semester.startDate)
                val last = minOf(through, semester.endDate)
                (first.toEpochDay()..last.toEpochDay()).associate { epoch ->
                    val date = LocalDate.ofEpochDay(epoch)
                    val saved = byDate[date].orEmpty()
                    val override = exceptions[date]
                    val resolved = DatedSchedule.resolve(semester, date, override, plans,
                        saved.map { it.session }, saved.mapNotNull { it.attendance })
                    // Previews appear in the agenda, but monthly totals count only completed saved classes.
                    val counts = AttendanceCalculator.calculate(scope, saved.map { row ->
                        val session = row.session
                        SavedSessionAttendance(session.id, session.semesterId, session.subjectId, session.date,
                            session.startTime, session.endTime, row.attendance?.status)
                    }).overall
                    date to CalendarDay(semester, override, resolved, counts)
                }
            }
        }.let { sources ->
            if (sources.isEmpty()) flowOf(CalendarMonthData(emptyMap()))
            else combine(sources) { months -> CalendarMonthData(months.fold(emptyMap()) { all, month -> all + month }) }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)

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

internal data class CalendarDay(
    val semester: Semester,
    val override: SemesterDayOverride?,
    val rows: List<DatedClass>,
    val counts: AttendanceCounts,
) {
    val scheduled = rows.filterNot { it.attendance?.status == AttendanceStatus.CANCELLED }
    val recorded = scheduled.count { it.attendance != null }
    val hasRecord = rows.any { it.attendance != null }
    val results = rows.groupingBy { it.attendance?.status }.eachCount()
}

internal data class CalendarMonthData(val agenda: Map<LocalDate, CalendarDay>) {
    val days = agenda.values.map { it.counts }
    val attended = days.count { it.present > 0 && it.absent == 0 && it.unverified == 0 && it.unmarked == 0 }
    val missed = days.count { it.absent > 0 && it.present == 0 && it.unverified == 0 && it.unmarked == 0 }
    val mixed = days.count { it.present > 0 && it.absent > 0 && it.unverified == 0 && it.unmarked == 0 }
    val unresolved = days.count { it.unverified > 0 || it.unmarked > 0 }
    val projection = com.asrith.attendance.domain.attendance.AttendanceProjection(
        days.sumOf { it.present.toLong() }, days.sumOf { it.absent.toLong() })
}

internal data class SubjectAttendanceReport(val semesterName: String, val summary: AttendanceSummary)

internal fun List<Semester>.displayedSemester(now: Instant): Semester? =
    lastOrNull { now.atZone(it.zoneId).toLocalDate() in it.startDate..it.endDate }
        ?: lastOrNull { now.atZone(it.zoneId).toLocalDate() >= it.startDate }
        ?: firstOrNull()
