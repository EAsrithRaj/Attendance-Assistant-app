package com.asrith.attendance.domain.scheduling

import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.timetable.ImportSubjectMatching
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ImportSubjectMatchingTest {
    private val circuits = Subject(UUID.randomUUID(), "Circuit Design", "EE201", true)
    private val design = Subject(UUID.randomUUID(), "Design Studio", "DS201", true)

    @Test fun exactNormalizedCodeAndNameAreSuggested() {
        assertEquals(circuits, ImportSubjectMatching.suggest("circuit  design", "ee 201", listOf(circuits)).subject)
        assertEquals(circuits, ImportSubjectMatching.suggest(" Circuit Design ", null, listOf(circuits)).subject)
        assertNull(ImportSubjectMatching.suggest("Optics", "PH110", listOf(circuits)).subject)
    }

    @Test fun conflictingInactiveAndAmbiguousMatchesRequireReview() {
        assertNotNull(ImportSubjectMatching.suggest(circuits.name, "DS201", listOf(circuits, design)).issue)
        assertNotNull(ImportSubjectMatching.suggest(circuits.name, "XY201", listOf(circuits)).issue)
        assertNotNull(ImportSubjectMatching.suggest(circuits.name, null, listOf(circuits.copy(isActive = false))).issue)
        assertNotNull(ImportSubjectMatching.suggest(circuits.name, null, listOf(circuits, design.copy(name = circuits.name))).issue)
        assertNotNull(ImportSubjectMatching.suggest("Circuit Deslgn", "EE201", listOf(circuits)).issue)
    }
}
