package com.asrith.attendance.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.SemesterDayKind
import com.asrith.attendance.domain.model.SemesterDayOverride
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run the writer and reader methods in separate Gradle test invocations with the same scratch
 * directory. Move only the committed preferences XML between Robolectric sandboxes and reopen
 * the SQLite files in the reader. The PID assertion rules out reusing the writer's JVM.
 */
@RunWith(AndroidJUnit4::class)
class CoverageProcessRecreationTest {
    private val now = Instant.parse("2027-01-04T08:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val date = LocalDate.now(clock)
    private val id = UUID.fromString("d26fdb67-9ced-4dbb-8759-2a610ef28479")
    private val name = "coverage-recreation"

    @Test fun writeCoverageInFirstProcess() = runBlocking<Unit> {
        val directory = directory()
        val context = ApplicationProvider.getApplicationContext<Context>()
        withWorkspaces(context, directory) { personal, demo ->
            val term = Semester(id, "Personal", date, date.plusDays(7), date.plusDays(7), ZoneId.of("UTC"))
            personal.calendar.saveSemester(term)
            demo.calendar.saveSemester(term.copy(name = "Demo"))
            for (workspace in listOf(personal, demo)) {
                val reviewed = requireNotNull(workspace.intelligence.observe(id, flowOf(now)).first()).forecast
                workspace.intelligence.confirm(reviewed, date.plusDays(4))
                assertEquals(date.plusDays(4), workspace.intelligence.observe(id, flowOf(now)).first()?.confirmedThrough)
            }
            val changed = date.plusDays(3)
            personal.calendar.saveDayOverride(SemesterDayOverride(id, changed, SemesterDayKind.HOLIDAY, null, null))
            personal.calendar.removeDayOverride(id, changed)
        }
        val persisted = preferencesFile(context)
        assertTrue(persisted.isFile)
        persisted.copyTo(File(directory, "personal-coverage.xml"))
        File(directory, "writer-pid").writeText(pid().toString())
    }

    @Test fun readCoverageInNewProcess() = runBlocking<Unit> {
        val directory = directory()
        assertNotEquals(File(directory, "writer-pid").readText().toLong(), pid())
        val context = ApplicationProvider.getApplicationContext<Context>()
        val destination = preferencesFile(context)
        assertFalse(destination.exists())
        destination.parentFile?.mkdirs()
        File(directory, "personal-coverage.xml").copyTo(destination)
        withWorkspaces(context, directory) { personal, demo ->
            val personalState = requireNotNull(personal.intelligence.observe(id, flowOf(now)).first())
            assertEquals("Personal", personalState.forecast.semester.name)
            assertEquals(date.plusDays(2), personalState.confirmedThrough)
            assertEquals(date.plusDays(3), personalState.invalidatedOn)
            val demoState = requireNotNull(demo.intelligence.observe(id, flowOf(now)).first())
            assertEquals("Demo", demoState.forecast.semester.name)
            assertNull(demoState.confirmedThrough)
            assertNull(demoState.invalidatedOn)
        }
    }

    private suspend fun withWorkspaces(
        context: Context, directory: File, test: suspend (AttendanceWorkspace, AttendanceWorkspace) -> Unit,
    ) {
        val personal = AttendanceDatabase.open(context, File(directory, "personal.db").absolutePath)
        val demo = AttendanceDatabase.open(context, File(directory, "demo.db").absolutePath)
        try {
            test(AttendanceWorkspace(personal, clock, context.getSharedPreferences(name, Context.MODE_PRIVATE)),
                AttendanceWorkspace(demo, clock))
        } finally {
            demo.close()
            personal.close()
        }
    }

    private fun preferencesFile(context: Context) = File(context.dataDir, "shared_prefs/$name.xml")

    private fun directory(): File {
        val path = System.getenv("ATTENDANCE_COVERAGE_TEST_DIR")
        assumeNotNull(path)
        return File(requireNotNull(path))
    }

    private fun pid(): Long {
        val handle = Class.forName("java.lang.ProcessHandle")
        return handle.getMethod("pid").invoke(handle.getMethod("current").invoke(null)) as Long
    }
}
