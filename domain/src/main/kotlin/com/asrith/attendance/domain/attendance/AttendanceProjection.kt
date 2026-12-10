package com.asrith.attendance.domain.attendance

/** Supports totals up to Long.MAX_VALUE and absences up to Long.MAX_VALUE / 3, so recovery fits in Long. */
data class AttendanceProjection(val present: Long, val absent: Long) {
    init {
        require(present >= 0 && absent in 0..Long.MAX_VALUE / 3 && present <= Long.MAX_VALUE - absent) {
            "Attendance counts are out of range"
        }
    }

    val conducted: Long get() = present + absent
    val percentage: Double? get() = if (conducted == 0L) null else present * 100.0 / conducted
    private val margin: Long get() = present - 3L * absent
    val meetsTarget: Boolean? get() = if (conducted == 0L) null else margin >= 0
    val additionalMisses: Long? get() = if (conducted == 0L) null else margin.coerceAtLeast(0) / 3
    val attendToRecover: Long? get() = if (conducted == 0L) null else (-margin).coerceAtLeast(0)

    fun after(attended: Int, missed: Int): AttendanceProjection {
        require(attended >= 0 && missed >= 0 && attended.toLong() + missed <= Long.MAX_VALUE - conducted) {
            "Projected attendance counts are out of range"
        }
        return AttendanceProjection(present + attended, absent + missed)
    }

    /** Every remaining period is assumed conducted and every period not missed is assumed attended. */
    fun maximumMissesWithRemaining(remaining: Int): Long? {
        require(remaining >= 0)
        if (conducted == 0L && remaining == 0) return null
        val currentMargin = margin
        if (currentMargin >= 3L * remaining) return remaining.toLong()
        val available = currentMargin + remaining
        return if (available < 0) null else available / 4
    }
}
