package com.asrith.attendance.domain.timetable

import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.model.TimetablePeriodRevision
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import java.util.UUID

enum class TimetableImportMode(val label: String) {
    ADD("Add to existing timetable"), REPLACE("Replace from effective date"),
}

sealed interface ImportSubject {
    data class Existing(val id: UUID) : ImportSubject
    data class New(val name: String, val code: String?) : ImportSubject
}

data class TimetableImportRow(
    val id: UUID,
    val subject: ImportSubject,
    val day: DayOfWeek,
    val start: LocalTime,
    val end: LocalTime,
    val room: String? = null,
    val allowOverlap: Boolean = false,
)

data class TimetableImportRequest(
    val id: UUID,
    val semesterId: UUID,
    val from: LocalDate,
    val mode: TimetableImportMode,
    val rows: List<TimetableImportRow>,
)

data class ImportPeriod(val subject: Subject, val revision: TimetablePeriodRevision)

data class TimetableImportReview(
    val request: TimetableImportRequest,
    val semester: Semester,
    val before: List<ImportPeriod>,
    val after: List<ImportPeriod>,
    val ended: List<ImportPeriod>,
    val written: List<ImportPeriod>,
    val newSubjects: List<Subject>,
    val alreadyScheduled: Int,
) {
    val hasChanges get() = ended.isNotEmpty() || written.isNotEmpty()
}

interface TimetableImportRepository {
    suspend fun review(request: TimetableImportRequest): TimetableImportReview
    /** Returns false when the same approved timetable is already saved. */
    suspend fun save(review: TimetableImportReview): Boolean
}

data class SubjectSuggestion(val subject: Subject? = null, val issue: String? = null)

object ImportSubjectMatching {
    fun nameKey(value: String) = value.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    fun codeKey(value: String?) = value?.filterNot(Char::isWhitespace)?.uppercase(Locale.ROOT)?.ifEmpty { null }

    fun suggest(name: String, code: String?, subjects: List<Subject>): SubjectSuggestion {
        val key = codeKey(code)
        val byCode = if (key == null) emptyList() else subjects.filter { codeKey(it.code) == key }
        val byName = if (name.isBlank()) emptyList() else subjects.filter { nameKey(it.name) == nameKey(name) }
        if (byCode.size > 1 || byCode.isEmpty() && byName.size > 1 ||
            byCode.size == 1 && byName.any { it.id != byCode.single().id }) {
            return SubjectSuggestion(issue = "More than one subject matches the recognized name or code.")
        }
        val match = byCode.singleOrNull() ?: byName.singleOrNull() ?: return SubjectSuggestion()
        if (!match.isActive) return SubjectSuggestion(issue = "Matching subject is inactive.")
        if (key != null && codeKey(match.code) != null && key != codeKey(match.code)) {
            return SubjectSuggestion(issue = "Recognized code differs from the saved subject code.")
        }
        if (byCode.isNotEmpty() && name.isNotBlank() && nameKey(name) != nameKey(match.name)) {
            return SubjectSuggestion(issue = "Confirm the saved subject for this code.", subject = match)
        }
        return SubjectSuggestion(match)
    }
}
