package com.asrith.attendance.data.repository

import androidx.room.withTransaction
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.mapper.toDomain
import com.asrith.attendance.data.mapper.toEntity
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.TimetablePeriod
import com.asrith.attendance.domain.model.TimetablePeriodRevision
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.repository.TimetableRepository
import com.asrith.attendance.domain.scheduling.ScheduleRules
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.map

internal class RoomTimetableRepository(
    private val db: AttendanceDatabase,
    private val clock: Clock = Clock.systemUTC(),
) : TimetableRepository {
    private val dao = db.timetable()

    override fun observePeriods(semesterId: UUID) = dao.observePeriods(semesterId).map { rows -> rows.map { it.toDomain() } }
    override fun observeRevisions(periodId: UUID) = dao.observeRevisions(periodId).map { rows -> rows.map { it.toDomain() } }

    override suspend fun createPeriod(period: TimetablePeriod, firstRevision: TimetablePeriodRevision) =
        db.withTransaction {
            require(period.id == firstRevision.periodId) { "Revision must refer to its own period" }
            require(db.subjects().get(period.subjectId)?.isActive == true) { "New periods require an active subject" }
            requireRevision(requireSemester(period.semesterId), firstRevision)
            db.trackScheduleChanges(period.semesterId) {
                dao.insertPeriod(period.toEntity())
                dao.insertRevision(firstRevision.toEntity())
            }
        }

    override suspend fun revisePeriod(revision: TimetablePeriodRevision) = db.withTransaction {
        val semester = semesterForPeriod(revision.periodId)
        requireFuture(semester, revision.effectiveFrom)
        requireRevision(semester, revision)

        db.trackScheduleChanges(semester.id) {
            val previous = dao.revisionOn(revision.periodId, revision.effectiveFrom)
            if (previous != null) {
                require(previous.effectiveFrom < revision.effectiveFrom) { "Withdraw a future revision before replacing its start" }
                requireNoActiveSessions(revision.periodId, revision.effectiveFrom, previous.effectiveUntilExclusive)
                dao.shortenRevision(revision.periodId, previous.effectiveFrom, revision.effectiveFrom)
            }
            requireNoActiveSessions(revision.periodId, revision.effectiveFrom, revision.effectiveUntilExclusive)
            dao.insertRevision(revision.toEntity())
        }
    }

    override suspend fun endRevision(periodId: UUID, from: LocalDate) = db.withTransaction {
        val semester = semesterForPeriod(periodId)
        requireFuture(semester, from)
        val revision = requireNotNull(dao.revisionOn(periodId, from)) { "No revision covers $from" }
        if (dao.hasSavedSessions(periodId, from, revision.effectiveUntilExclusive)) {
            throw PersistenceConflict("This revision has saved sessions in the range being removed")
        }
        db.trackScheduleChanges(semester.id) {
            if (revision.effectiveFrom == from) dao.withdrawRevision(periodId, from)
            else dao.shortenRevision(periodId, revision.effectiveFrom, from)
        }
    }

    override suspend fun scheduledRevisions(semesterId: UUID, date: LocalDate) = db.withTransaction {
        val semester = requireSemester(semesterId)
        if (date !in semester.startDate..semester.lastInstructionalDate) return@withTransaction emptyList()
        val override = db.dayOverrides().get(semesterId, date)?.toDomain()
        val weekday = ScheduleRules.timetableWeekday(date, override) ?: return@withTransaction emptyList()
        dao.scheduled(semesterId, date, weekday).map { it.toDomain() }
    }

    private suspend fun semesterForPeriod(periodId: UUID): Semester {
        val period = requireNotNull(dao.period(periodId)) { "Unknown timetable period" }
        return requireSemester(period.semesterId)
    }

    private suspend fun requireSemester(semesterId: UUID): Semester =
        requireNotNull(db.semesters().get(semesterId)) { "Unknown semester" }.toDomain()

    private fun requireFuture(semester: Semester, date: LocalDate) {
        require(date > LocalDate.now(clock.withZone(semester.zoneId))) { "Timetable changes must begin on a future date" }
    }

    private fun requireRevision(semester: Semester, revision: TimetablePeriodRevision) {
        ScheduleRules.requireTimeRange(revision.startTime, revision.endTime)
        ScheduleRules.requireRevisionRange(semester, revision.effectiveFrom, revision.effectiveUntilExclusive)
    }

    private suspend fun requireNoActiveSessions(periodId: UUID, from: LocalDate, until: LocalDate) {
        if (dao.hasActiveSessions(periodId, from, until)) {
            throw PersistenceConflict("Reconcile saved sessions before changing the timetable from $from")
        }
    }
}
