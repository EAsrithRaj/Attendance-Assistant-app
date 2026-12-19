package com.asrith.attendance.data

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.local.entity.GpsAttemptEntity
import com.asrith.attendance.domain.attendance.GpsReason
import com.asrith.attendance.domain.attendance.GpsVerdict
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.SemesterDayKind
import com.asrith.attendance.domain.model.SemesterDayOverride
import com.asrith.attendance.domain.model.VerificationMethod
import com.asrith.attendance.domain.repository.AttendanceDecision
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.gps.CampusCentre
import com.asrith.attendance.gps.GpsAttempts
import com.asrith.attendance.gps.GpsClaim
import com.asrith.attendance.gps.GpsSettings
import com.asrith.attendance.gps.GpsTime
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GpsAttemptPersistenceTest : PersistenceFixture() {
    private var time = GpsTime(Instant.parse("2027-01-04T04:00:00Z").toEpochMilli(), 900_000, 3)
    private val settings = GpsSettings(CampusCentre.rounded(17.5, 78.5), enabled = true, autoPresent = true, version = "setup")
    private val inside = GpsVerdict(distanceMetres = 23, accuracyMetres = 5, fixAgeSeconds = 1)
    private val attempts get() = GpsAttempts(db, sessions) { time }

    @Test fun removingTemporaryHolidayRearmsTheOriginalUnstartedCheckOnlyOnce() = runBlocking<Unit> {
        seedSchedule()
        val first = attempts.reconcile(settings).single()
        calendars.saveDayOverride(SemesterDayOverride(semester.id, date, SemesterDayKind.HOLIDAY, null, null))
        assertTrue(attempts.reconcile(settings).isEmpty())
        assertEquals(GpsReason.SCHEDULE_CHANGED.name, db.gpsAttempts().get(first.id)?.reason)
        calendars.removeDayOverride(semester.id, date)
        advance(60_000)
        assertEquals(listOf(first), attempts.reconcile(settings))
        advance(first.targetAt - time.wall)
        val claim = attempts.claim(first.id, first.planVersion, settings) as GpsClaim.Sample
        attempts.complete(claim, inside, settings)
        assertTrue(attempts.reconcile(settings).isEmpty())
        assertEquals(AttendanceStatus.PRESENT, sessions.attendance(requireNotNull(claim.row.sessionId))?.status)
    }

    @Test fun automatedMarkingStartsOffAndReviewOnlyWaitsForManualConfirmation() = runBlocking<Unit> {
        assertFalse(GpsSettings().enabled)
        assertFalse(GpsSettings().autoPresent)
        seedSchedule()
        assertTrue(attempts.reconcile(GpsSettings()).isEmpty())
        val reviewOnly = settings.copy(autoPresent = false)
        val (plan, claim) = ready(reviewOnly)
        attempts.complete(claim, inside, reviewOnly)
        val sessionId = requireNotNull(claim.row.sessionId)
        val current = requireNotNull(sessions.attendance(sessionId))
        assertEquals(AttendanceStatus.UNVERIFIED, current.status)
        assertEquals(VerificationMethod.GPS, current.method)
        assertEquals("INSIDE", db.gpsAttempts().get(plan.id)?.state)
        assertEquals(23, db.gpsAttempts().get(plan.id)?.distanceMetres)
        assertTrue(attempts.pendingAlerts().isEmpty())
        sessions.correctAttendance(UUID.randomUUID(), sessionId, 1, AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL), "Confirmed")
        assertEquals(AttendanceStatus.UNVERIFIED, sessions.history(current.id).single().previousStatus)
        assertEquals(VerificationMethod.MANUAL, sessions.attendance(sessionId)?.method)
    }

    @Test fun concurrentWorkersClaimOnceAndOldTokensCannotWrite() = runBlocking<Unit> {
        seedSchedule()
        val plan = attempts.reconcile(settings).first()
        advance(plan.targetAt - time.wall)
        val claims = coroutineScope {
            listOf(async { attempts.claim(plan.id, plan.planVersion, settings) },
                async { attempts.claim(plan.id, plan.planVersion, settings) }).map { it.await() }
        }
        val first = claims.filterIsInstance<GpsClaim.Sample>().single()
        assertEquals(1, claims.count { it == GpsClaim.Wait })
        advance(31_000)
        val retry = attempts.claim(plan.id, plan.planVersion, settings) as GpsClaim.Sample
        assertEquals(first.row.deadlineAt, retry.row.deadlineAt)
        assertEquals(first.row.startedAt, retry.row.startedAt)
        assertNotEquals(first.row.runToken, retry.row.runToken)
        attempts.complete(first, inside, settings)
        val sessionId = requireNotNull(first.row.sessionId)
        assertNull(sessions.attendance(sessionId))
        attempts.complete(retry, inside, settings)
        attempts.complete(retry, GpsVerdict(GpsReason.OUTSIDE), settings)
        assertEquals(AttendanceStatus.PRESENT, sessions.attendance(sessionId)?.status)
        assertEquals(1L, sessions.attendance(sessionId)?.revisionNumber)
        assertTrue(attempts.reconcile(settings).none { it.id == plan.id })
    }

    @Test fun manualCorrectionCommittedDuringGpsFixIsPreserved() = runBlocking<Unit> {
        seedSchedule()
        val (plan, claim) = ready()
        val sessionId = requireNotNull(claim.row.sessionId)
        val fixReturned = CompletableDeferred<Unit>()
        val checking = async {
            // Simulate a location fix settling only after the user edits attendance.
            fixReturned.await()
            attempts.complete(claim, inside, settings)
        }
        val baseline = sessions.recordAttendance(UUID.randomUUID(), sessionId, AttendanceDecision(AttendanceStatus.ABSENT, VerificationMethod.MANUAL))
        sessions.correctAttendance(UUID.randomUUID(), sessionId, 1, AttendanceDecision(AttendanceStatus.UNVERIFIED, VerificationMethod.MANUAL), "Reviewed")
        fixReturned.complete(Unit)
        checking.await()
        val current = sessions.attendance(sessionId)
        assertEquals(AttendanceStatus.UNVERIFIED, current?.status)
        assertEquals(VerificationMethod.MANUAL, current?.method)
        assertEquals(2L, current?.revisionNumber)
        assertEquals(AttendanceStatus.ABSENT, sessions.history(requireNotNull(baseline.attendanceRecordId)).single().previousStatus)
        assertEquals(GpsReason.PROTECTED_RESULT.name, db.gpsAttempts().get(plan.id)?.reason)
        assertTrue(attempts.pendingAlerts().isEmpty())
    }

    @Test fun transactionRaceAllowsOnlyOneFirstResultAndManualCanCorrectGps() = runBlocking<Unit> {
        seedSchedule()
        val (_, claim) = ready()
        val sessionId = requireNotNull(claim.row.sessionId)
        val manual = async {
            try {
                sessions.recordAttendance(UUID.randomUUID(), sessionId, AttendanceDecision(AttendanceStatus.ABSENT, VerificationMethod.MANUAL))
                true
            } catch (_: PersistenceConflict) {
                false
            }
        }
        val gps = async { attempts.complete(claim, inside, settings) }
        val manualWon = manual.await()
        gps.await()
        val current = requireNotNull(sessions.attendance(sessionId))
        assertEquals(1L, current.revisionNumber)
        assertEquals(if (manualWon) VerificationMethod.MANUAL else VerificationMethod.GPS, current.method)
        if (!manualWon) {
            sessions.correctAttendance(UUID.randomUUID(), sessionId, current.revisionNumber,
                AttendanceDecision(AttendanceStatus.ABSENT, VerificationMethod.MANUAL), "Reviewed")
            assertEquals(VerificationMethod.GPS, sessions.history(current.id).single().previousMethod)
        }
        assertEquals(AttendanceStatus.ABSENT, sessions.attendance(sessionId)?.status)
    }

    @Test fun expiredWindowAndLateFixBothFailUnverifiedWithoutExtendingDeadline() = runBlocking<Unit> {
        seedSchedule()
        val first = attempts.reconcile(settings).first()
        advance(first.deadlineAt - time.wall)
        val expired = attempts.claim(first.id, first.planVersion, settings) as GpsClaim.Sample
        assertEquals(GpsReason.MISSED_WINDOW, expired.verdict?.reason) // Worker bypasses FLP for a precomputed verdict.
        attempts.complete(expired, requireNotNull(expired.verdict), settings)
        assertEquals(AttendanceStatus.UNVERIFIED, sessions.attendance(requireNotNull(expired.row.sessionId))?.status)
        assertNull(db.gpsAttempts().get(first.id)?.distanceMetres)
        val (next, claim) = ready()
        advance(next.deadlineAt - time.wall)
        attempts.complete(claim, inside, settings)
        assertEquals(GpsReason.MISSED_WINDOW.name, db.gpsAttempts().get(next.id)?.reason)
        assertEquals(AttendanceStatus.UNVERIFIED, sessions.attendance(requireNotNull(claim.row.sessionId))?.status)
    }

    @Test fun cancellationAndRescheduleCannotReceiveOldGpsResult() = runBlocking<Unit> {
        seedSchedule()
        val (plan, claim) = ready()
        val originalId = requireNotNull(claim.row.sessionId)
        val original = requireNotNull(sessions.session(originalId))
        val replacement = original.copy(id = UUID.randomUUID(), periodId = null, startTime = original.startTime.plusMinutes(45),
            endTime = original.endTime.plusMinutes(45))
        sessions.rescheduleSession(UUID.randomUUID(), originalId, null, replacement, "Room changed", false)
        attempts.complete(claim, inside, settings)
        assertEquals(AttendanceStatus.CANCELLED, sessions.attendance(originalId)?.status)
        assertNull(sessions.attendance(replacement.id))
        val newPlan = attempts.reconcile(settings).first { it.plannedSessionId == replacement.id }
        assertNotEquals(plan.id, newPlan.id)
        assertEquals(GpsClaim.Finished, attempts.claim(plan.id, plan.planVersion, settings))
        assertTrue(attempts.pendingAlerts().isEmpty())
    }

    @Test fun timetableRevisionReplansAnUnstartedOccurrenceAndRejectsTheOldJob() = runBlocking<Unit> {
        seedSchedule()
        advance(6 * 86_400_000)
        val original = attempts.reconcile(settings).first()
        timetable.revisePeriod(revision.copy(
            effectiveFrom = date.plusWeeks(1), startTime = revision.startTime.plusHours(1), endTime = revision.endTime.plusHours(1),
        ))
        val revised = attempts.reconcile(settings).single()
        assertEquals(original.id, revised.id)
        assertNotEquals(original.planVersion, revised.planVersion)
        assertEquals(3_600_000L, revised.deadlineAt - original.deadlineAt)
        advance(revised.targetAt - time.wall)
        assertEquals(GpsClaim.Finished, attempts.claim(original.id, original.planVersion, settings))
        val claim = attempts.claim(revised.id, revised.planVersion, settings) as GpsClaim.Sample
        assertEquals(revision.startTime.plusHours(1), sessions.session(requireNotNull(claim.row.sessionId))?.startTime)
    }

    @Test fun attemptSessionForeignKeyAndUniqueBindingAreEnforced() = runBlocking<Unit> {
        seedSchedule()
        val (_, claim) = ready()
        val dao = db.gpsAttempts()
        dbRejects<SQLiteConstraintException> { dao.insert(claim.row.copy(id = UUID.randomUUID(), sessionId = UUID.randomUUID())) }
        dbRejects<SQLiteConstraintException> { dao.insert(claim.row.copy(id = UUID.randomUUID())) }
        assertEquals(claim.row, dao.get(claim.row.id))
    }

    @Test fun failureAlertsAreClaimedOnceAndSuppressStaleRevisions() = runBlocking<Unit> {
        seedSchedule()
        val (plan, claim) = ready()
        attempts.complete(claim, GpsVerdict(GpsReason.PERMISSION), settings)
        val alerts = listOf(async { attempts.takeAlert(plan.id, settings, true) },
            async { attempts.takeAlert(plan.id, settings, true) }).map { it.await() }
        assertEquals(1, alerts.count { it != null })
        attempts.finishAlert(plan.id, true)
        assertEquals("POSTED", db.gpsAttempts().get(plan.id)?.alertState)
        val (later, second) = ready(afterFirst = true)
        attempts.complete(second, GpsVerdict(GpsReason.SERVICES_DISABLED), settings)
        val sessionId = requireNotNull(second.row.sessionId)
        sessions.correctAttendance(UUID.randomUUID(), sessionId, 1, AttendanceDecision(AttendanceStatus.PRESENT, VerificationMethod.MANUAL), null)
        assertNull(attempts.takeAlert(later.id, settings, true))
        assertEquals("SUPPRESSED", db.gpsAttempts().get(later.id)?.alertState)
    }

    @Test fun rebootAndWallClockChangesFailClosedForInterruptedAttempts() = runBlocking<Unit> {
        seedSchedule()
        val (plan, claim) = ready()
        time = time.copy(boot = 4, elapsed = 2_000, wall = time.wall + 5_000)
        val resumed = attempts.claim(plan.id, plan.planVersion, settings) as GpsClaim.Sample
        assertEquals(GpsReason.TIMING_UNCERTAIN, resumed.verdict?.reason)
        assertTrue(time.remaining(resumed.row) <= 0L)
        attempts.complete(claim, inside, settings)
        assertNull(sessions.attendance(requireNotNull(claim.row.sessionId)))
        attempts.complete(resumed, requireNotNull(resumed.verdict), settings)
        assertEquals(AttendanceStatus.UNVERIFIED, sessions.attendance(requireNotNull(resumed.row.sessionId))?.status)
        val (second, checking) = ready(afterFirst = true)
        time = time.copy(wall = second.deadlineAt - 1, elapsed = checking.row.startedElapsedMillis!! + 601_000)
        assertTrue(time.remaining(checking.row) <= 0L)
        attempts.complete(checking, inside, settings)
        assertEquals(GpsReason.TIMING_UNCERTAIN.name, db.gpsAttempts().get(second.id)?.reason)
    }

    private suspend fun ready(config: GpsSettings = settings, afterFirst: Boolean = false):
        Pair<GpsAttemptEntity, GpsClaim.Sample> {
        if (afterFirst || time.wall >= Instant.parse("2027-01-04T04:30:00Z").toEpochMilli()) advance(6 * 86_400_000)
        val plan = attempts.reconcile(config).first()
        advance(plan.targetAt - time.wall)
        return plan to (attempts.claim(plan.id, plan.planVersion, config) as GpsClaim.Sample)
    }

    private fun advance(ms: Long) { time = time.copy(wall = time.wall + ms, elapsed = time.elapsed + ms) }
}
