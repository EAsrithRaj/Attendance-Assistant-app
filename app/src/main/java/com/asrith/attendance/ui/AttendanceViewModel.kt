package com.asrith.attendance.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.flow.StateFlow

/** UI-only state. Persistent attendance/repositories arrive in Phase 2. */
class AttendanceViewModel(private val savedState: SavedStateHandle) : ViewModel() {
    val month: StateFlow<String> = savedState.getStateFlow("month", YearMonth.now().toString())
    val date: StateFlow<String?> = savedState.getStateFlow("date", null)

    fun shiftMonth(amount: Long) {
        savedState["month"] = YearMonth.parse(month.value).plusMonths(amount).toString()
        dismissDate()
    }
    fun resetMonth() {
        savedState["month"] = YearMonth.now().toString()
        dismissDate()
    }
    fun selectDate(day: LocalDate) { savedState["date"] = day.toString() }
    fun dismissDate() { savedState["date"] = null as String? }
}
