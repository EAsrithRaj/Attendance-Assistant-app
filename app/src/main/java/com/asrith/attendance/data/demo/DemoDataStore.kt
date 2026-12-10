package com.asrith.attendance.data.demo

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import com.asrith.attendance.data.local.AttendanceDatabase
import com.asrith.attendance.data.repository.AttendanceWorkspace
import java.io.File
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val DEMO_DATABASE_NAME = "attendance-demo.db"

internal data class DemoState(val available: Boolean, val workspace: AttendanceWorkspace? = null)

internal class DemoDataStore(
    context: Context,
    private val clock: Clock = Clock.systemUTC(),
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val file: File = context.getDatabasePath(DEMO_DATABASE_NAME),
) {
    init {
        require(file.name == DEMO_DATABASE_NAME && file.canonicalFile.name == DEMO_DATABASE_NAME) {
            "Expected the dedicated demo database"
        }
    }

    private val context = context.applicationContext
    private val mutex = Mutex()
    private var database: AttendanceDatabase? = null
    private var workspace: AttendanceWorkspace? = null
    private val mode = MutableStateFlow(DemoState(file.exists()))
    val state = mode.asStateFlow()

    suspend fun open() = mutex.withLock {
        try {
            withContext(Dispatchers.IO) {
                val current = database ?: AttendanceDatabase.open(context, file.absolutePath).also { database = it }
                val repositories = workspace ?: AttendanceWorkspace(current, clock).also { workspace = it }
                current.withTransaction {
                    if (current.semesters().get(DemoSeed.semesterId) == null) {
                        DemoSeed.populate(repositories, clock, zone)
                    }
                }
                mode.value = DemoState(available = true, workspace = repositories)
            }
        } catch (failure: Exception) {
            mode.value = DemoState(file.exists())
            throw failure
        }
    }

    suspend fun exit() = mutex.withLock {
        mode.value = DemoState(file.exists())
    }

    suspend fun remove() = mutex.withLock {
        check(mode.value.workspace == null) { "Return to your data before removing the demo." }
        release()
        withContext(Dispatchers.IO) {
            check(!file.exists() || SQLiteDatabase.deleteDatabase(file)) { "Could not remove demo data." }
            mode.value = DemoState(file.exists())
        }
    }

    private suspend fun release() = withContext(Dispatchers.IO) {
        database?.close()
        database = null
        workspace = null
    }
}
