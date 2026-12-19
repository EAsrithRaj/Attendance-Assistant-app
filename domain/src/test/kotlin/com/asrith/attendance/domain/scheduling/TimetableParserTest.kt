package com.asrith.attendance.domain.scheduling

import com.asrith.attendance.domain.timetable.*
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class TimetableParserTest {
    @Test fun parsesDaysAsRowsAndPreservesRepeatedSubjects() {
        val result = TimetableParser.parse(listOf(
            text("09:00–10:00", 100, 10), text("Lunch", 220, 10), text("11:00–12:00", 340, 10),
            text("Monday", 10, 60), text("Physics", 100, 60), text("PH101 Room A12", 100, 76),
            text("Lunch", 220, 60), text("Physics", 340, 60),
            text("Tuesday", 10, 110), text("Algorithms", 100, 110),
        ))
        assertEquals(listOf("Physics", "Physics", "Algorithms"), result.map { it.subject })
        assertEquals(listOf(9, 11, 9), result.map { it.start?.hour })
        assertEquals("PH101", result.first().code)
        assertEquals("A12", result.first().room)
        assertEquals(DayOfWeek.TUESDAY, result.last().day)
    }

    @Test fun parsesDaysAsColumnsAndFlagsMergedCellsAndLowRecognitionSeparately() {
        val result = TimetableParser.parse(listOf(
            text("Monday", 100, 10), text("Wednesday", 230, 10),
            text("09:00–10:00", 10, 60), text("10:00–11:00", 10, 110),
            OcrToken("Design Lab", OcrBox(100f, 61f, 158f, 119f), .4f),
            text("History", 230, 60),
        ))
        val lab = result.single { it.subject == "Design Lab" }
        assertNull(lab.start)
        assertTrue(StructuralIssue.SPAN in lab.structure)
        assertTrue(lab.uncertainText)
        assertEquals(9, result.single { it.subject == "History" }.start?.hour)
    }

    @Test fun dayByDayListsKeepMissingTimesAndUnknownWeekdayForReview() {
        val result = TimetableParser.parse(listOf(
            text("Biology", 10, 10), text("Friday", 10, 35),
            text("1:00 PM - 2:00 PM", 10, 60), text("Drawing BLD201", 175, 60),
            text("Chemistry", 175, 90),
        ))
        assertNull(result.first().day)
        assertTrue(StructuralIssue.WEEKDAY in result.first().structure)
        assertEquals(LocalTime.of(13, 0), result[1].start)
        assertEquals("BLD201", result[1].code)
        assertEquals(DayOfWeek.FRIDAY, result.last().day)
        assertTrue(StructuralIssue.TIME in result.last().structure)
        assertNull(result.last().end)
    }

    @Test fun bareAfternoonTimeAndEmptyRecognitionRequireReview() {
        val result = TimetableParser.parse(listOf(text("Thursday", 10, 10),
            text("2:30 - 3:20", 10, 40), text("Engineering", 100, 40)))
        assertNull(result.single().start)
        assertTrue(StructuralIssue.TIME in result.single().structure)
        assertEquals(emptyList<TimetableCandidate>(), TimetableParser.parse(emptyList()))
    }

    @Test fun subjectsSharingAnOcrTokenWithTheirTimeAreKeptForReview() {
        val result = TimetableParser.parse(listOf(
            text("Tuesday", 10, 10),
            text("09:00–10:00:Physics", 10, 40),
            text("Chemistry 10:00–11:00", 10, 70),
        ))
        assertEquals(listOf("Physics", "Chemistry"), result.map { it.subject })
        assertEquals(listOf(9, 10), result.map { it.start?.hour })
        assertTrue(result.all { it.day == DayOfWeek.TUESDAY })
    }

    @Test fun missingTimeHeadersRetainDayAndPeriodLabelsWithoutGuessingTimes() {
        val result = TimetableParser.parse(listOf(
            text("P1", 120, 10), text("P2", 240, 10),
            text("Monday", 10, 60), text("Physics", 120, 60), text("Chemistry", 240, 60),
            text("Tuesday", 10, 110), text("Algorithms", 240, 110),
        ))
        assertEquals(listOf("Physics", "Chemistry", "Algorithms"), result.map { it.subject })
        assertEquals(DayOfWeek.TUESDAY, result.last().day)
        assertTrue(result.all { it.start == null && it.end == null && StructuralIssue.TIME in it.structure })
        assertTrue(result.all { StructuralIssue.COLUMN in it.structure })
    }

    private fun text(value: String, x: Int, y: Int) =
        OcrToken(value, OcrBox(x.toFloat(), y.toFloat(), x + value.length * 5f, y + 10f), .95f)
}
