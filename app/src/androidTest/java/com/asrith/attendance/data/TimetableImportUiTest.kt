package com.asrith.attendance.data

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.model.TimetablePeriodRevision
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.timetable.*
import com.asrith.attendance.timetable.TimetableDraftReview
import com.asrith.attendance.timetable.TimetableReviewDraft
import com.asrith.attendance.ui.AttendanceTheme
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimetableImportUiTest {
    @get:Rule val compose = createComposeRule()
    private val day = LocalDate.of(2027, 1, 4)
    private val term = Semester(UUID.randomUUID(), "Spring", day, day.plusWeeks(3), day.plusWeeks(4), ZoneOffset.UTC)
    private val subject = Subject(UUID.randomUUID(), "Physics", "PH101", true)

    @Test fun flaggedRowRequiresReviewAndReplacementRequiresFinalConfirmation() {
        val repository = RecordingImport()
        show(repository, uncertain = true)
        compose.onNodeWithText("Text recognition · Low confidence").assertExists()
        compose.onNodeWithText("Timetable structure · Confirm the span and number of periods").assertExists()
        compose.onNodeWithText("Review changes").assertIsNotEnabled()
        scrollAndTap("Review period")
        compose.onNodeWithText("Apply").performClick()
        scrollAndTap("Review changes")
        compose.onNodeWithText("Before").assertExists()
        compose.onNodeWithText("After").assertExists()
        compose.runOnIdle { assertEquals(0, repository.saved) }
        compose.onNodeWithText("Confirm and save").performClick()
        compose.runOnIdle { assertEquals(1, repository.saved) }
    }

    @Test fun staleConfirmationReturnsToTheDraftAndDiscardLeavesItUnsaved() {
        val repository = RecordingImport(reject = true)
        var discarded = false
        show(repository, uncertain = false) { discarded = true }
        scrollAndTap("Review changes")
        compose.onNodeWithText("Confirm and save").performClick()
        compose.onNodeWithText("Changed after review").assertExists()
        compose.onNodeWithText("Confirm timetable changes").assertDoesNotExist()
        scrollAndTap("Discard import")
        compose.onNodeWithText("Keep reviewing").performClick()
        compose.runOnIdle { assertFalse(discarded) }
        scrollAndTap("Discard import")
        compose.onNodeWithText("Discard draft").performClick()
        compose.runOnIdle {
            assertTrue(discarded)
            assertEquals(0, repository.saved)
        }
    }

    private fun show(repository: RecordingImport, uncertain: Boolean, onDiscard: () -> Unit = {}) {
        val row = TimetableCandidate(DayOfWeek.MONDAY, LocalTime.of(10, 0), LocalTime.of(11, 0),
            "Physics", "PH101", null, "Physics PH101", OcrBox(1f, 1f, 50f, 14f), uncertain,
            if (uncertain) setOf(StructuralIssue.SPAN) else emptySet())
        val draft = TimetableReviewDraft(listOf(row)).apply {
            semesterId = term.id
            mode = TimetableImportMode.REPLACE
            effectiveDate = day.plusDays(1).toString()
        }
        compose.setContent {
            AttendanceTheme {
                TimetableDraftReview(draft, null, listOf(term), listOf(subject), repository,
                    today = { day }, onImage = {}, onDiscard = onDiscard, onSaved = {})
            }
        }
    }

    private fun scrollAndTap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private inner class RecordingImport(private val reject: Boolean = false) : TimetableImportRepository {
        var saved = 0
        override suspend fun review(request: TimetableImportRequest): TimetableImportReview {
            val row = request.rows.single()
            assertEquals(subject.id, (row.subject as ImportSubject.Existing).id)
            val revision = TimetablePeriodRevision(row.id, request.from, term.lastInstructionalDate.plusDays(1),
                row.day, row.start, row.end, row.room)
            val before = ImportPeriod(subject, revision.copy(startTime = LocalTime.of(8, 0), endTime = LocalTime.of(9, 0)))
            val after = ImportPeriod(subject, revision)
            return TimetableImportReview(request, term, listOf(before), listOf(after), listOf(before), listOf(after), emptyList(), 0)
        }

        override suspend fun save(review: TimetableImportReview): Boolean {
            if (reject) throw PersistenceConflict("Changed after review")
            saved++
            return true
        }
    }
}
