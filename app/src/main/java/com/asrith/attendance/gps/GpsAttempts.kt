package com.asrith.attendance.gps

import androidx.room.withTransaction
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.local.entity.GpsAttemptEntity
import com.asrith.attendance.data.mapper.toDomain
import com.asrith.attendance.data.repository.RoomSessionAttendanceRepository
import com.asrith.attendance.domain.attendance.GpsReason
import com.asrith.attendance.domain.attendance.GpsVerdict
import com.asrith.attendance.domain.attendance.GpsVerificationPolicy
import com.asrith.attendance.domain.attendance.GpsWindow
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.ClassSession
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.scheduling.DatedClass
import com.asrith.attendance.domain.scheduling.DatedSchedule
import com.asrith.attendance.domain.scheduling.PeriodPlan
import com.asrith.attendance.domain.scheduling.ScheduleRules
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs

internal data class GpsTime(val wall: Long, val elapsed: Long, val boot: Int?) {
    fun changedSincePlan(row: GpsAttemptEntity): Boolean =
        boot != null && boot == row.plannedBootCount &&
            (elapsed < row.plannedElapsedMillis ||
                abs((wall - row.plannedAt) - (elapsed - row.plannedElapsedMillis)) > 2_000)

    fun remaining(row: GpsAttemptEntity): Long {
        if (changedSincePlan(row)) return 0
        val wallStart = row.startedAt ?: return row.deadlineAt - wall
        val elapsedSinceStart = elapsed - requireNotNull(row.startedElapsedMillis)
        if (elapsedSinceStart < 0 || boot != row.bootCount || abs((wall - wallStart) - elapsedSinceStart) > 2_000) return 0
        return minOf(row.deadlineAt - wall, row.deadlineAt - wallStart - elapsedSinceStart)
    }
}

internal sealed interface GpsClaim {
    data object Finished : GpsClaim
    data object Wait : GpsClaim
    data class Sample(val row: GpsAttemptEntity, val verdict: GpsVerdict?, val freshAfter: Long) : GpsClaim
}

internal class GpsAttempts(
    private val db: AttendanceDatabase,
    private val sessions: RoomSessionAttendanceRepository,
    private val time: () -> GpsTime,
) {
    private val dao = db.gpsAttempts()

    fun observeDate(date: LocalDate) = dao.observeDate(date)
    suspend fun pendingAlerts() = dao.pendingAlerts()

    /** Only the personal workspace calls this. Saved snapshots take precedence over timetable previews. */
    suspend fun reconcile(settings: GpsSettings): List<GpsAttemptEntity> = db.withTransaction {
        val reading = time()
        val now = reading.wall
        if (settings.enabled && settings.centre != null) {
            for (semester in db.semesters().all().map { it.toDomain() }) {
                val today = Instant.ofEpochMilli(now).atZone(semester.zoneId).toLocalDate()
                for (offset in 0L..3L) {
                    val date = today.plusDays(offset)
                    for (row in schedule(semester, date)) {
                        val plan = plan(semester, row.session, settings, reading)
                        if (plan.targetAt >= plan.deadlineAt || plan.deadlineAt <= now ||
                            plan.targetAt < settings.enabledSince || GpsVerificationPolicy.isProtected(row.attendance) ||
                            db.receipts().hasReplacement(row.session.id)
                        ) continue
                        val existing = dao.get(plan.id)
                        if (existing == null) dao.insert(plan)
                        else if (existing.planVersion != plan.planVersion &&
                            (existing.state == "PENDING" || existing.startedAt == null && existing.state == "SKIPPED" &&
                                existing.reason in setOf(GpsReason.DISABLED.name, GpsReason.SCHEDULE_CHANGED.name))
                        ) {
                            dao.update(if (existing.targetAt == plan.targetAt && existing.deadlineAt == plan.deadlineAt)
                                plan.copy(plannedAt = existing.plannedAt, plannedElapsedMillis = existing.plannedElapsedMillis,
                                    plannedBootCount = existing.plannedBootCount) else plan)
                        }
                    }
                }
            }
        }
        dao.unfinished().filter { row ->
            val reason = when {
                !settings.enabled -> GpsReason.DISABLED
                row.settingsVersion != settings.version -> GpsReason.SCHEDULE_CHANGED
                row.state == "PENDING" -> ineligible(row, settings)
                else -> null
            }
            if (reason != null) skip(row, reason)
            reason == null
        }
    }

    suspend fun claim(id: UUID, version: String, settings: GpsSettings): GpsClaim = db.withTransaction {
        val row = dao.get(id) ?: return@withTransaction GpsClaim.Finished
        if (row.planVersion != version || row.state !in setOf("PENDING", "RUNNING")) return@withTransaction GpsClaim.Finished
        val now = time()
        if (now.wall < row.targetAt && row.state == "PENDING") return@withTransaction GpsClaim.Wait
        val reason = ineligible(row, settings)
        if (reason != null) {
            skip(row, reason)
            return@withTransaction GpsClaim.Finished
        }
        if (row.state == "RUNNING" && now.wall < requireNotNull(row.leaseUntil) &&
            now.boot == row.bootCount && now.remaining(row) > 0
        ) return@withTransaction GpsClaim.Wait

        val candidate = requireNotNull(resolve(row))
        val semester = requireNotNull(db.semesters().get(row.semesterId)).toDomain()
        if (!candidate.persisted && schedule(semester, row.date).any {
            it.session.id != candidate.session.id && it.session.subjectId == candidate.session.subjectId &&
                it.session.startTime == candidate.session.startTime
        }) {
            skip(row, GpsReason.AMBIGUOUS_SESSION)
            return@withTransaction GpsClaim.Finished
        }
        val sessionId = try {
            row.sessionId ?: sessions.bindGpsSession(candidate.session)
        } catch (_: PersistenceConflict) {
            skip(row, GpsReason.AMBIGUOUS_SESSION)
            return@withTransaction GpsClaim.Finished
        }
        val current = sessions.attendance(sessionId)
        if (GpsVerificationPolicy.isProtected(current) || db.receipts().hasReplacement(sessionId)) {
            skip(row.copy(sessionId = sessionId), GpsReason.PROTECTED_RESULT)
            return@withTransaction GpsClaim.Finished
        }
        val claimed = row.copy(
            sessionId = sessionId, state = "RUNNING", runToken = UUID.randomUUID(), leaseUntil = now.wall + 30_000,
            startedAt = row.startedAt ?: now.wall, startedElapsedMillis = row.startedElapsedMillis ?: now.elapsed,
            bootCount = if (row.startedAt == null) now.boot else row.bootCount,
            expectedRevision = if (row.startedAt == null) current?.revisionNumber else row.expectedRevision,
        )
        dao.update(claimed)
        val verdict = when {
            now.wall >= row.deadlineAt -> GpsVerdict(GpsReason.MISSED_WINDOW)
            now.changedSincePlan(row) -> GpsVerdict(GpsReason.TIMING_UNCERTAIN)
            row.state == "RUNNING" && (now.boot == null || now.remaining(row) <= 0) -> GpsVerdict(GpsReason.TIMING_UNCERTAIN)
            else -> null
        }
        GpsClaim.Sample(claimed, verdict, now.elapsed * 1_000_000)
    }

    suspend fun complete(claim: GpsClaim.Sample, measured: GpsVerdict, settings: GpsSettings) = db.withTransaction {
        val row = dao.get(claim.row.id) ?: return@withTransaction
        if (row.state != "RUNNING" || row.runToken != claim.row.runToken) return@withTransaction
        val reason = ineligible(row, settings)
        if (reason != null) {
            skip(row, reason)
            return@withTransaction
        }
        val now = time()
        val verdict = when {
            now.wall >= row.deadlineAt -> GpsVerdict(GpsReason.MISSED_WINDOW)
            now.remaining(row) <= 0 -> GpsVerdict(GpsReason.TIMING_UNCERTAIN)
            else -> measured
        }
        val result = sessions.applyGpsDecision(
            row.id, requireNotNull(row.sessionId), row.expectedRevision, verdict.attendance(settings.autoPresent),
        )
        dao.update(row.copy(
            state = if (verdict.inside) "INSIDE" else "UNVERIFIED", runToken = null, leaseUntil = null,
            finishedAt = now.wall, reason = verdict.reason?.name,
            distanceMetres = verdict.distanceMetres, accuracyMetres = verdict.accuracyMetres,
            fixAgeSeconds = verdict.fixAgeSeconds, appliedRevision = result.appliedRevisionNumber,
            alertState = if (verdict.inside) "NONE" else "PENDING",
        ))
    }

    /** Claim before posting so process death cannot cause a second notification. */
    suspend fun takeAlert(id: UUID, settings: GpsSettings, permitted: Boolean): GpsAttemptEntity? = db.withTransaction {
        val row = dao.get(id)?.takeIf { it.alertState == "PENDING" } ?: return@withTransaction null
        val current = row.sessionId?.let { sessions.attendance(it) }
        val allowed = permitted && settings.enabled && settings.version == row.settingsVersion &&
            current?.status == AttendanceStatus.UNVERIFIED && current.method == VerificationMethod.GPS &&
            current.revisionNumber == row.appliedRevision
        dao.update(row.copy(alertState = if (allowed) "CLAIMED" else "SUPPRESSED"))
        row.takeIf { allowed }
    }

    suspend fun finishAlert(id: UUID, posted: Boolean) = db.withTransaction {
        val row = dao.get(id)?.takeIf { it.alertState == "CLAIMED" } ?: return@withTransaction
        dao.update(row.copy(alertState = if (posted) "POSTED" else "SUPPRESSED"))
    }

    private suspend fun ineligible(row: GpsAttemptEntity, settings: GpsSettings): GpsReason? {
        if (!settings.enabled || settings.centre == null) return GpsReason.DISABLED
        if (row.settingsVersion != settings.version) return GpsReason.SCHEDULE_CHANGED
        val semester = db.semesters().get(row.semesterId)?.toDomain() ?: return GpsReason.SCHEDULE_CHANGED
        val candidate = resolve(row) ?: return GpsReason.SCHEDULE_CHANGED
        val session = candidate.session
        if (plan(semester, session, settings, time()).planVersion != row.planVersion ||
            (row.sessionId != null && (!candidate.persisted || row.sessionId != session.id)) ||
            db.receipts().hasReplacement(session.id)
        ) return GpsReason.SCHEDULE_CHANGED
        if (GpsVerificationPolicy.isProtected(candidate.attendance) ||
            (row.state == "RUNNING" && candidate.attendance?.revisionNumber != row.expectedRevision)
        ) return GpsReason.PROTECTED_RESULT
        return null
    }

    private suspend fun skip(row: GpsAttemptEntity, reason: GpsReason) {
        dao.update(row.copy(state = "SKIPPED", reason = reason.name, finishedAt = time().wall, runToken = null, leaseUntil = null))
    }

    private suspend fun resolve(row: GpsAttemptEntity): DatedClass? {
        val semester = db.semesters().get(row.semesterId)?.toDomain() ?: return null
        return schedule(semester, row.date).firstOrNull {
            if (row.periodId != null) it.session.periodId == row.periodId else it.session.id == row.plannedSessionId
        }
    }

    private suspend fun schedule(semester: Semester, date: LocalDate): List<DatedClass> {
        val override = db.dayOverrides().get(semester.id, date)?.toDomain()
        val weekday = ScheduleRules.timetableWeekday(date, override)
        val plans = if (weekday == null) emptyList() else db.timetable().scheduled(semester.id, date, weekday)
            .mapNotNull { revision ->
                db.timetable().period(revision.periodId)?.toDomain()?.let { PeriodPlan(it, listOf(revision.toDomain())) }
            }
        val saved = db.sessions().onDate(semester.id, date).map { it.toDomain() }
        val current = saved.mapNotNull { sessions.attendance(it.id) }
        return DatedSchedule.resolve(semester, date, override, plans, saved, current)
    }

    private fun plan(semester: Semester, session: ClassSession, settings: GpsSettings, reading: GpsTime): GpsAttemptEntity {
        val window = GpsWindow.forSession(session, semester.zoneId)
        val target = window.start.toEpochMilli()
        val deadline = window.end.toEpochMilli()
        val key = session.periodId?.let { "period:$it:${session.date}" } ?: "session:${session.id}"
        val room = session.roomNumber
        val plan = "$key|${session.semesterId}|${session.subjectId}|${session.startTime}|${session.endTime}|" +
            "$target|$deadline|${settings.version}|${room?.length}|$room"
        return GpsAttemptEntity(
            UUID.nameUUIDFromBytes("attendance:gps:$key".toByteArray()), session.semesterId,
            session.date, session.periodId, session.id, planVersion = UUID.nameUUIDFromBytes(plan.toByteArray()).toString(),
            settingsVersion = settings.version, targetAt = target, deadlineAt = deadline, radiusMetres = settings.radiusMetres,
            plannedAt = reading.wall, plannedElapsedMillis = reading.elapsed, plannedBootCount = reading.boot,
        )
    }
}
