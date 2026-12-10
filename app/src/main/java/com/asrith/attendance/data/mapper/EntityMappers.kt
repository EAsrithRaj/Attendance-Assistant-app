package com.asrith.attendance.data.mapper

import com.asrith.attendance.data.local.entity.*
import com.asrith.attendance.domain.model.*

internal fun SubjectEntity.toDomain() = Subject(id, name, code, isActive)
internal fun Subject.toEntity() = SubjectEntity(id, name, code, isActive)
internal fun SemesterEntity.toDomain() = Semester(id, name, startDate, lastInstructionalDate, endDate, zoneId)
internal fun Semester.toEntity() = SemesterEntity(id, name, startDate, lastInstructionalDate, endDate, zoneId)
internal fun TimetablePeriodEntity.toDomain() = TimetablePeriod(id, semesterId, subjectId)
internal fun TimetablePeriod.toEntity() = TimetablePeriodEntity(id, semesterId, subjectId)
internal fun TimetablePeriodRevisionEntity.toDomain() =
    TimetablePeriodRevision(periodId, effectiveFrom, effectiveUntilExclusive, weekday, startTime, endTime, roomNumber)
internal fun TimetablePeriodRevision.toEntity() =
    TimetablePeriodRevisionEntity(periodId, effectiveFrom, effectiveUntilExclusive, weekday, startTime, endTime, roomNumber)
internal fun SemesterDayOverrideEntity.toDomain() = SemesterDayOverride(semesterId, date, kind, followWeekday, label)
internal fun SemesterDayOverride.toEntity() = SemesterDayOverrideEntity(semesterId, date, kind, followWeekday, label)
internal fun ClassSessionEntity.toDomain() = ClassSession(id, semesterId, subjectId, periodId, date, startTime, endTime, roomNumber)
internal fun ClassSession.toEntity() = ClassSessionEntity(id, semesterId, subjectId, periodId, date, startTime, endTime, roomNumber)
internal fun AttendanceRecordEntity.toDomain() =
    AttendanceRecord(id, sessionId, status, method, createdAt, recordedAt, revisionNumber, note)
internal fun AttendanceRevisionEntity.toDomain() =
    AttendanceRevision(recordId, revisionNumber, previousStatus, previousMethod, previousRecordedAt, previousNote, changedAt, changeReason)
internal fun WriteReceiptEntity.toDomain() =
    SessionWriteResult(sessionId, replacementSessionId, attendanceRecordId, appliedRevisionNumber)
