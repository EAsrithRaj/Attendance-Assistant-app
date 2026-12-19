package com.asrith.attendance.timetable

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.scheduling.ScheduleRules
import com.asrith.attendance.domain.timetable.ImportSubject
import com.asrith.attendance.domain.timetable.ImportSubjectMatching
import com.asrith.attendance.domain.timetable.SubjectSuggestion
import com.asrith.attendance.domain.timetable.TimetableCandidate
import com.asrith.attendance.domain.timetable.TimetableImportMode
import com.asrith.attendance.domain.timetable.TimetableImportRequest
import com.asrith.attendance.domain.timetable.TimetableImportRow
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

internal data class DraftPeriod(
    val id: UUID = UUID.randomUUID(),
    val original: TimetableCandidate? = null,
    val day: DayOfWeek? = original?.day,
    val start: String = original?.start?.toString().orEmpty(),
    val end: String = original?.end?.toString().orEmpty(),
    val name: String = original?.subject.orEmpty(),
    val code: String = original?.code.orEmpty(),
    val room: String = original?.room.orEmpty(),
    val assignment: ImportSubject? = null,
    val reviewed: Boolean = false,
    val allowOverlap: Boolean = false,
) {
    fun suggestion(subjects: List<Subject>) = if (assignment is ImportSubject.Existing &&
        subjects.none { it.id == assignment.id && it.isActive }
    ) SubjectSuggestion(issue = "The selected subject is no longer active.")
    else ImportSubjectMatching.suggest(name, code, subjects)

    fun subject(subjects: List<Subject>): ImportSubject? = when (val selected = assignment) {
        is ImportSubject.Existing -> selected.takeIf { subjects.any { it.id == selected.id && it.isActive } }
        is ImportSubject.New -> selected
        null -> suggestion(subjects).takeIf { it.issue == null }?.subject?.let { ImportSubject.Existing(it.id) }
    }

    fun requiresReview(subjects: List<Subject>): Boolean =
        (!reviewed && (original?.uncertainText == true || !original?.structure.isNullOrEmpty())) ||
            day == null || runCatching { checkedTimes() }.isFailure || subject(subjects) == null

    private fun checkedTimes(): Pair<LocalTime, LocalTime> {
        val starts = requireNotNull(localTimeOrNull(start)) { "Enter a start time as HH:mm." }
        val ends = requireNotNull(localTimeOrNull(end)) { "Enter an end time as HH:mm." }
        ScheduleRules.requireTimeRange(starts, ends)
        return starts to ends
    }

    fun accepted(subjects: List<Subject>): TimetableImportRow {
        val (starts, ends) = checkedTimes()
        val weekday = requireNotNull(day) { "Choose a weekday." }
        val selected = requireNotNull(subject(subjects)) { "Choose an existing subject or approve a new one." }
        if (selected is ImportSubject.New) require(selected.name.isNotBlank()) { "Enter the new subject name." }
        require(!requiresReview(subjects)) { "Review each flagged period before continuing." }
        return TimetableImportRow(id, selected, weekday, starts, ends, room.trim().ifEmpty { null }, allowOverlap)
    }

    private fun localTimeOrNull(value: String): LocalTime? = runCatching { LocalTime.parse(value.trim()) }.getOrNull()
}

internal class TimetableReviewDraft(candidates: List<TimetableCandidate>) {
    private val id = UUID.randomUUID()
    val rows = mutableStateListOf<DraftPeriod>().apply { addAll(candidates.map { DraftPeriod(original = it) }) }
    var semesterId by mutableStateOf<UUID?>(null)
    var mode by mutableStateOf<TimetableImportMode?>(null)
    var effectiveDate by mutableStateOf("")

    fun request(subjects: List<Subject>): TimetableImportRequest {
        require(rows.isNotEmpty()) { "Add at least one period." }
        val semester = requireNotNull(semesterId) { "Choose a semester." }
        val selectedMode = requireNotNull(mode) { "Choose Add or Replace." }
        val from = requireNotNull(runCatching { LocalDate.parse(effectiveDate.trim()) }.getOrNull()) {
            "Enter an effective date as YYYY-MM-DD."
        }
        return TimetableImportRequest(id, semester, from, selectedMode, rows.map { it.accepted(subjects) })
    }

    fun put(period: DraftPeriod) {
        val index = rows.indexOfFirst { it.id == period.id }
        if (index < 0) rows.add(period) else rows[index] = period
    }
}
