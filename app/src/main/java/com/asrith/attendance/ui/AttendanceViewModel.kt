package com.asrith.attendance.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.StateFlow

/** Keeps an explicitly browsed month across activity recreation. */
class AttendanceViewModel(private val savedState: SavedStateHandle) : ViewModel() {
    val month: StateFlow<String?> = savedState.getStateFlow("month", null)

    val selectedDay: StateFlow<String?> = savedState.getStateFlow("selectedDay", null)

    fun selectDay(date: LocalDate) {
        savedState["selectedDay"] = date.toString()
    }

    fun shiftMonth(displayedMonth: YearMonth, amount: Long) {
        savedState["month"] = displayedMonth.plusMonths(amount).toString()
    }

    fun resetMonth() {
        savedState["month"] = null
        savedState["selectedDay"] = null
    }
}
