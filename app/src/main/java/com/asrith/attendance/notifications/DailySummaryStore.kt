package com.asrith.attendance.notifications

import android.content.SharedPreferences
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Owned by the personal runtime. It serializes settings and claims with the same mutex. */
internal class DailySummaryStore(private val prefs: SharedPreferences) {
    private val settings = MutableStateFlow(
        DailySummaryPreferences(
            prefs.getBoolean("enabled", false),
            LocalTime.ofSecondOfDay(prefs.getInt("minute", 20 * 60 + 30) * 60L),
        ),
    )
    val state = settings.asStateFlow()

    fun save(value: DailySummaryPreferences) {
        if (value == settings.value) return
        checkSaved(prefs.edit().putBoolean("enabled", value.enabled)
            .putInt("minute", value.time.toSecondOfDay() / 60).commit())
        settings.value = value
    }

    fun handled(date: LocalDate) = prefs.getBoolean("handled-$date", false)

    fun markHandled(date: LocalDate) {
        checkSaved(prefs.edit().putBoolean("handled-$date", true).commit())
    }

    private fun checkSaved(saved: Boolean) {
        if (!saved) throw IOException("Could not save daily summary settings.")
    }
}
