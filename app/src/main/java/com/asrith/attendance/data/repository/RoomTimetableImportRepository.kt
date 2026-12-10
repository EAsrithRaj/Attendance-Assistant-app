package com.asrith.attendance.data.repository

import androidx.room.withTransaction
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.mapper.toDomain
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.model.TimetablePeriod
import com.asrith.attendance.domain.model.TimetablePeriodRevision
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.scheduling.ScheduleRules
import com.asrith.attendance.domain.timetable.*
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

internal class RoomTimetableImportRepository(
    private val db: AttendanceDatabase,
    private val subjects: RoomSubjectRepository,
    private val timetable: RoomTimetableRepository,
    private val clock: Clock,
) : TimetableImportRepository {
    override suspend fun review(request: TimetableImportRequest) = db.withTransaction { plan(request) }

    override suspend fun save(review: TimetableImportReview): Boolean = db.withTransaction {
        val fresh = try {
            plan(review.request)
        } catch (invalid: IllegalArgumentException) {
            throw PersistenceConflict(invalid.message ?: "The import needs to be reviewed again.")
        }
        if (!fresh.hasChanges && fresh.after == review.after && fresh.semester == review.semester) {
            return@withTransaction false
        }
        if (fresh != review) throw PersistenceConflict("The timetable changed after review. Compare the changes again.")
        db.trackScheduleChanges(fresh.semester.id) {
            fresh.newSubjects.forEach { subjects.saveSubject(it) }
            val from = fresh.request.from
            for (old in fresh.ended.sortedByDescending { it.revision.effectiveFrom }) {
                timetable.endRevision(old.revision.periodId, maxOf(from, old.revision.effectiveFrom))
            }
            val existingIds = fresh.before.mapTo(mutableSetOf()) { it.revision.periodId }
            for ((subject, revision) in fresh.written) {
                if (revision.periodId in existingIds) timetable.revisePeriod(revision)
                else timetable.createPeriod(TimetablePeriod(revision.periodId, fresh.semester.id, subject.id), revision)
            }
        }
        true
    }

    private suspend fun plan(request: TimetableImportRequest): TimetableImportReview {
        val semester = db.semesters().get(request.semesterId)?.toDomain()
            ?: throw PersistenceConflict("This semester is no longer available.")
        val from = request.from
        val until = semester.lastInstructionalDate.plusDays(1)
        require(from > LocalDate.now(clock.withZone(semester.zoneId))) { "Choose a future effective date in the semester timezone." }
        ScheduleRules.requireRevisionRange(semester, from, until)
        require(request.rows.isNotEmpty() && request.rows.map { it.id }.distinct().size == request.rows.size) {
            "Review at least one distinct period."
        }
        val catalog = db.subjects().all().map { it.toDomain() }
        val subjectById = catalog.associateBy { it.id }
        val existing = db.timetable().futureRevisions(semester.id, from).map { revision ->
            val subject = subjectById.getValue(requireNotNull(db.timetable().period(revision.periodId)).subjectId)
            ImportPeriod(subject, revision.toDomain())
        }
        val proposedSubjects = mutableListOf<Subject>()
        val incoming = mutableListOf<Incoming>()
        for (row in request.rows.sortedWith(compareBy({ (it.subject as? ImportSubject.New)?.code.isNullOrBlank() }, { it.room.isNullOrBlank() }))) {
            ScheduleRules.requireTimeRange(row.start, row.end)
            val subject = resolveSubject(row.subject, catalog, proposedSubjects, request.id)
            val proposed = ImportPeriod(subject, TimetablePeriodRevision(
                stableId("period", request.id, row.id.toString()), from, until, row.day, row.start, row.end, row.room?.trim()?.ifEmpty { null },
            ))
            if (incoming.none { sameSlot(proposed, it.period) }) incoming += Incoming(proposed, row.allowOverlap)
        }

        val adding = request.mode == TimetableImportMode.ADD
        val kept = if (adding) existing.toMutableSet() else mutableSetOf()
        val needed = incoming.filter { candidate ->
            val matching = existing.filter { sameSlot(candidate.period, it) }
            when {
                covers(matching, from, until) -> { kept.addAll(matching); false }
                adding && matching.isNotEmpty() -> throw PersistenceConflict(
                    "${candidate.period.subject.name} already covers part of this date range. Choose a different date or review a replacement.",
                )
                else -> true
            }
        }
        val ended = existing.filter { it !in kept }
        val retainedIds = kept.mapTo(mutableSetOf()) { it.revision.periodId }
        val superseded = ended.filter { it.revision.periodId !in retainedIds }
        val scheduled = needed.map { candidate ->
            val subject = candidate.period.subject
            val related = superseded.filter { it.subject.id == subject.id }
            val sameIdentity = related.map { it.revision.periodId }.distinct().singleOrNull()
                ?.takeIf { needed.count { it.period.subject.id == subject.id } == 1 }
            if (sameIdentity == null) candidate else {
                val revision = candidate.period.revision
                val previousRoom = related.map { it.revision.roomNumber }.distinct().singleOrNull()
                candidate.copy(period = candidate.period.copy(revision = revision.copy(
                    periodId = sameIdentity, roomNumber = revision.roomNumber ?: previousRoom,
                )))
            }
        }
        checkOverlaps(scheduled, kept.toList())
        checkSavedSessions(semester.id, from, until, ended, scheduled.map { it.period })
        val written = scheduled.map { it.period }
        return TimetableImportReview(
            request, semester, existing.map { clip(it, from) }.sortedWith(periodOrder),
            (kept.map { clip(it, from) } + written).sortedWith(periodOrder),
            ended.sortedWith(periodOrder), written.sortedWith(periodOrder),
            proposedSubjects.filter { subject -> written.any { it.subject.id == subject.id } }.sortedBy { it.id },
            request.rows.size - needed.size,
        )
    }

    private suspend fun checkSavedSessions(
        semesterId: UUID, from: LocalDate, until: LocalDate, ended: List<ImportPeriod>, written: List<ImportPeriod>,
    ) {
        for ((subject, revision) in ended) {
            if (db.timetable().hasSavedSessions(revision.periodId, maxOf(from, revision.effectiveFrom), revision.effectiveUntilExclusive)) {
                throw PersistenceConflict("${subject.name} has saved dated sessions in the replacement range.")
            }
        }
        if (written.isEmpty()) return
        val overrides = db.dayOverrides().inRange(semesterId, from, until).associate { it.date to it.toDomain() }
        for (session in db.sessions().inRange(semesterId, from, until)) {
            val day = ScheduleRules.timetableWeekday(session.date, overrides[session.date])
            if (written.any { (_, revision) ->
                    day == revision.weekday && session.date >= revision.effectiveFrom &&
                        session.date < revision.effectiveUntilExclusive &&
                        session.startTime < revision.endTime && revision.startTime < session.endTime
                }) throw PersistenceConflict("A proposed period overlaps a saved dated session on ${session.date}. Review the effective date or time.")
        }
    }
}

private data class Incoming(val period: ImportPeriod, val allowOverlap: Boolean)

private val periodOrder = compareBy<ImportPeriod>(
    { it.revision.weekday.value }, { it.revision.startTime }, { it.revision.endTime }, { it.revision.effectiveFrom }, { it.revision.periodId },
)

private fun resolveSubject(
    selection: ImportSubject, saved: List<Subject>, proposed: MutableList<Subject>, requestId: UUID,
): Subject {
    if (selection is ImportSubject.Existing) return saved.firstOrNull { it.id == selection.id && it.isActive }
        ?: throw PersistenceConflict("A selected subject is no longer active. Choose another subject.")
    selection as ImportSubject.New
    val name = selection.name.trim()
    val code = selection.code?.trim()?.ifEmpty { null }
    require(name.isNotBlank()) { "Enter a name for every new subject." }
    val nameKey = ImportSubjectMatching.nameKey(name)
    val codeKey = ImportSubjectMatching.codeKey(code)
    val label = if (codeKey == null) "name:$nameKey" else "code:$codeKey"
    val id = stableId("subject", requestId, label)
    val sameImport = (saved + proposed).firstOrNull { it.id == id }
    if (sameImport != null) {
        if (sameImport.isActive && ImportSubjectMatching.nameKey(sameImport.name) == nameKey &&
            ImportSubjectMatching.codeKey(sameImport.code) == codeKey) return sameImport
        throw PersistenceConflict("Confirm one name and code for the new subject $name.")
    }
    val duplicates = (saved + proposed).filter {
        val otherCode = ImportSubjectMatching.codeKey(it.code)
        codeKey != null && codeKey == otherCode ||
            ImportSubjectMatching.nameKey(it.name) == nameKey && (codeKey == null || otherCode == null)
    }
    if (duplicates.size == 1 && proposed.any { it.id == duplicates.single().id }) return duplicates.single()
    val alreadyWritten = duplicates.singleOrNull()?.takeIf {
        codeKey == null && it.isActive && it.id == stableId("subject", requestId, "code:${ImportSubjectMatching.codeKey(it.code)}")
    }
    if (alreadyWritten != null) return alreadyWritten
    if (duplicates.isNotEmpty()) throw PersistenceConflict("$name matches a saved subject. Choose it in the review.")
    return Subject(id, name, code, true).also { proposed.add(it) }
}

private fun stableId(kind: String, request: UUID, identity: String) =
    UUID.nameUUIDFromBytes("attendance:timetable-import:$kind:$request:$identity".toByteArray(Charsets.UTF_8))

private fun clip(period: ImportPeriod, from: LocalDate) =
    period.copy(revision = period.revision.copy(effectiveFrom = maxOf(period.revision.effectiveFrom, from)))

private fun sameSlot(incoming: ImportPeriod, saved: ImportPeriod): Boolean {
    val a = incoming.revision
    val b = saved.revision
    return incoming.subject.id == saved.subject.id && a.weekday == b.weekday && a.startTime == b.startTime &&
        a.endTime == b.endTime && (a.roomNumber == null || a.roomNumber.equals(b.roomNumber, true))
}

private fun covers(periods: List<ImportPeriod>, from: LocalDate, until: LocalDate): Boolean {
    var covered = from
    for ((_, revision) in periods.sortedBy { it.revision.effectiveFrom }) {
        if (revision.effectiveFrom > covered) return false
        covered = maxOf(covered, revision.effectiveUntilExclusive)
        if (covered >= until) return true
    }
    return false
}

private fun checkOverlaps(written: List<Incoming>, kept: List<ImportPeriod>) {
    for ((index, entry) in written.withIndex()) {
        val (subject, revision) = entry.period
        val existingConflict = !entry.allowOverlap && kept.any { overlaps(revision, it.revision) }
        val draftConflict = written.drop(index + 1).any {
            !(entry.allowOverlap && it.allowOverlap) && overlaps(revision, it.period.revision)
        }
        if (existingConflict || draftConflict) {
            throw PersistenceConflict("${subject.name} at ${revision.startTime} overlaps another period. Adjust the time or allow parallel periods in review.")
        }
    }
}

private fun overlaps(a: TimetablePeriodRevision, b: TimetablePeriodRevision): Boolean {
    if (a.weekday != b.weekday || a.startTime >= b.endTime || b.startTime >= a.endTime) return false
    return maxOf(a.effectiveFrom, b.effectiveFrom) < minOf(a.effectiveUntilExclusive, b.effectiveUntilExclusive)
}
