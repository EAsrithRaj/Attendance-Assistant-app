package com.asrith.attendance.domain.attendance

import org.junit.Assert.*
import org.junit.Test

class AttendanceProjectionTest {
    @Test fun supportedLongBoundariesUseExactComparisonsAndRejectUnsupportedInputs() {
        val maximum = AttendanceProjection(Long.MAX_VALUE, 0)
        assertEquals(Long.MAX_VALUE, maximum.conducted)
        assertEquals(true, maximum.meetsTarget)
        assertEquals(10L, maximum.maximumMissesWithRemaining(10))
        assertThrows(IllegalArgumentException::class.java) { maximum.after(1, 0) }
        val largestAbsent = AttendanceProjection(0, Long.MAX_VALUE / 3)
        assertEquals(Long.MAX_VALUE - 1, largestAbsent.attendToRecover)
        assertEquals(false, largestAbsent.meetsTarget)
        assertThrows(IllegalArgumentException::class.java) { AttendanceProjection(0, Long.MAX_VALUE / 3 + 1) }
        assertThrows(IllegalArgumentException::class.java) { AttendanceProjection(Long.MAX_VALUE, 1) }
    }
    @Test fun exactDecisionsAndBudgetsAgreeWithEnumerationForSmallCounts() {
        for (present in 0..12) for (absent in 0..12) {
            val totals = AttendanceProjection(present.toLong(), absent.toLong())
            fun meets(attended: Int, missed: Int): Boolean =
                present + absent + attended + missed > 0 &&
                    4 * (present + attended) >= 3 * (present + absent + attended + missed)
            if (present + absent == 0) {
                assertNull(totals.meetsTarget)
                assertNull(totals.additionalMisses)
                assertNull(totals.attendToRecover)
            } else {
                assertEquals(meets(0, 0), totals.meetsTarget)
                assertEquals((0..40).lastOrNull { meets(0, it) }?.toLong() ?: 0L, totals.additionalMisses)
                assertEquals((0..40).first { meets(it, 0) }.toLong(), totals.attendToRecover)
            }
            for (remaining in 0..12) {
                for (missed in 0..remaining) {
                    val projected = totals.after(remaining - missed, missed)
                    assertEquals((present + absent + remaining).toLong(), projected.conducted)
                    if (projected.conducted == 0L) assertNull(projected.meetsTarget)
                    else assertEquals(meets(remaining - missed, missed), projected.meetsTarget)
                }
                assertEquals((0..remaining).lastOrNull { meets(remaining - it, it) }?.toLong(),
                    totals.maximumMissesWithRemaining(remaining))
            }
        }
    }

    @Test fun largeCountsDoNotOverflowIntAndRoundingDoesNotChangeTheDecision() {
        val totals = AttendanceProjection(2_147_483_646, 715_827_883)
        assertFalse(requireNotNull(totals.meetsTarget))
        assertEquals(3L, totals.attendToRecover)
        assertEquals(2_863_311_529L, totals.conducted)
        assertTrue(requireNotNull(totals.after(3, 0).meetsTarget))
    }
}
