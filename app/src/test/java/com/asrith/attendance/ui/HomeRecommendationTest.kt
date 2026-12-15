package com.asrith.attendance.ui

import com.asrith.attendance.data.repository.ForecastState
import com.asrith.attendance.domain.attendance.AttendanceForecast
import com.asrith.attendance.domain.attendance.AttendanceProjection
import com.asrith.attendance.domain.attendance.ForecastDay
import com.asrith.attendance.domain.attendance.ForecastPeriod
import com.asrith.attendance.domain.attendance.ForecastPeriodKey
import com.asrith.attendance.domain.model.Semester
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeRecommendationTest {
    private val today = LocalDate.of(2027, 1, 4)
    private val tomorrow = today.plusDays(1)
    private val semester = Semester(UUID.randomUUID(), "Spring", today.minusWeeks(1),
        today.plusWeeks(4), today.plusWeeks(5), ZoneOffset.UTC)

    @Test fun coveredWholeDayCanBeSkippedAtExactly75Percent() {
        val forecast = forecast(AttendanceProjection(3, 0), period(tomorrow, 9))

        assertEquals(HomeRecommendation("You can skip tomorrow."),
            homeRecommendation(ForecastState(forecast, tomorrow, null)))
    }

    @Test fun wholeDayAdviceStatesWhenEarlierClassesAreAssumedAttended() {
        val forecast = forecast(AttendanceProjection(2, 0), period(today, 9), period(tomorrow, 9))

        assertEquals(HomeRecommendation("You can skip tomorrow.", "Attend your remaining classes today first."),
            homeRecommendation(ForecastState(forecast, tomorrow, null)))
    }

    @Test fun onlySafeSubsetTimesAreShown() {
        val forecast = forecast(AttendanceProjection(3, 0), period(tomorrow, 9), period(tomorrow, 10))

        assertEquals(HomeRecommendation("You can skip 1 period tomorrow.", "10:00–11:00. Attend the rest."),
            homeRecommendation(ForecastState(forecast, tomorrow, null)))
    }

    @Test fun missingTomorrowBelowTargetMeansAttendanceIsNeeded() {
        val forecast = forecast(AttendanceProjection(3, 1), period(tomorrow, 9))

        assertEquals(HomeRecommendation("You need to attend tomorrow.", "Skipping the day would leave you below 75%."),
            homeRecommendation(ForecastState(forecast, tomorrow, null)))
    }

    @Test fun affectedCoverageRemovesAdviceAndReopensTimetableReview() {
        val forecast = forecast(AttendanceProjection(3, 0), period(tomorrow, 9))
        val needsReview = HomeRecommendation("Review your timetable to get a recommendation.", review = HomeReview.TIMETABLE)

        assertEquals(needsReview, homeRecommendation(ForecastState(forecast, null, null)))
        assertEquals(needsReview, homeRecommendation(ForecastState(forecast, today, tomorrow)))
        assertEquals(HomeRecommendation("You can skip tomorrow.", review = HomeReview.TIMETABLE),
            homeRecommendation(ForecastState(forecast, tomorrow, tomorrow.plusDays(1))))
    }

    @Test fun completedAttendanceReviewLeavesNoReminder() {
        val forecast = forecast(AttendanceProjection(3, 0), period(tomorrow, 9))

        assertEquals(HomeRecommendation("Review past attendance to get a recommendation.", review = HomeReview.ATTENDANCE),
            homeRecommendation(ForecastState(forecast.copy(unverified = 1), tomorrow, null)))
        assertEquals(HomeRecommendation("You can skip tomorrow."),
            homeRecommendation(ForecastState(forecast, tomorrow, null)))
    }

    @Test fun emptyTomorrowIsOnlyConfirmedWhenCovered() {
        val forecast = forecast(AttendanceProjection(3, 0))

        assertEquals(HomeRecommendation("Review your timetable to get a recommendation.", review = HomeReview.TIMETABLE),
            homeRecommendation(ForecastState(forecast, null, null)))
        assertEquals(HomeRecommendation("No classes tomorrow."),
            homeRecommendation(ForecastState(forecast, tomorrow, null)))
    }

    @Test fun coveredClassWithNoConfirmedAttendanceDoesNotOfferLeave() {
        val forecast = forecast(AttendanceProjection(0, 0), period(tomorrow, 9))

        assertEquals(HomeRecommendation("Mark attendance to get a recommendation."),
            homeRecommendation(ForecastState(forecast, tomorrow, null)))
    }

    private fun forecast(current: AttendanceProjection, vararg periods: ForecastPeriod) =
        AttendanceForecast(semester, Instant.parse("2027-01-04T07:00:00Z"), current, 0, 0, 0,
            sequenceOf(today, tomorrow).map { date ->
                ForecastDay(date, null, periods.filter { it.key.date == date })
            }.toList())

    private fun period(date: LocalDate, hour: Int): ForecastPeriod {
        val start = LocalTime.of(hour, 0)
        val end = start.plusHours(1)
        return ForecastPeriod(ForecastPeriodKey(date, null, UUID.randomUUID()), UUID.randomUUID(), start, end, null,
            date.atTime(start).toInstant(ZoneOffset.UTC), date.atTime(end).toInstant(ZoneOffset.UTC), null)
    }
}
