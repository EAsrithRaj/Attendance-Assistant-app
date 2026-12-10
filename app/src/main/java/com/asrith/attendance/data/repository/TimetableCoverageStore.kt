package com.asrith.attendance.data.repository

import android.content.SharedPreferences
import com.asrith.attendance.domain.attendance.TimetableCoverage
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A demo store has no preferences and lasts only as long as its workspace. */
internal class TimetableCoverageStore(private val preferences: SharedPreferences? = null) {
    private val memory = ConcurrentHashMap<UUID, TimetableCoverage>()
    private val changes = MutableStateFlow(0L)
    private val writes = Mutex()

    fun observe(semesterId: UUID) = changes.map { get(semesterId) }.distinctUntilChanged()

    suspend fun save(semesterId: UUID, coverage: TimetableCoverage) = writes.withLock {
        write(semesterId, coverage)
    }

    suspend fun replaceIfCurrent(semesterId: UUID, expected: TimetableCoverage, updated: TimetableCoverage) = writes.withLock {
        if (expected != updated && get(semesterId) == expected) write(semesterId, updated)
    }

    private fun get(semesterId: UUID): TimetableCoverage {
        if (preferences == null) return memory[semesterId] ?: TimetableCoverage()
        val value = preferences.getString(semesterId.toString(), null) ?: return TimetableCoverage()
        return runCatching {
            decodeCoverage(JSONObject(value))
        }.getOrElse { TimetableCoverage() }
    }

    private suspend fun write(semesterId: UUID, coverage: TimetableCoverage) {
        if (preferences == null) {
            memory[semesterId] = coverage
        } else {
            val stored = encodeCoverage(coverage)
            withContext(Dispatchers.IO) {
                check(preferences.edit().putString(semesterId.toString(), stored.toString()).commit()) {
                    "Could not save timetable coverage."
                }
            }
        }
        changes.update { it + 1 }
    }
}

internal fun encodeCoverage(coverage: TimetableCoverage) =
    JSONObject().put("days", JSONObject(coverage.reviewedDays.mapKeys { it.key.toString() })).apply {
        coverage.invalidatedOn?.let { put("invalidated", it.toString()) }
    }

internal fun decodeCoverage(json: JSONObject): TimetableCoverage {
    val days = json.getJSONObject("days")
    val reviewed = days.keys().asSequence().associate { LocalDate.parse(it) to (days.get(it) as String) }
    val invalidated = if (json.has("invalidated")) LocalDate.parse(json.get("invalidated") as String) else null
    return TimetableCoverage(reviewed, invalidated)
}
