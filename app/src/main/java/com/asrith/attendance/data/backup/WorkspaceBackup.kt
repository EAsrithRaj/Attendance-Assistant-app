package com.asrith.attendance.data.backup

import androidx.room.withTransaction
import com.asrith.attendance.data.local.AttendanceDatabase
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class BackupPreview internal constructor(
    val createdAt: Instant,
    val schemaVersion: Int,
    val counts: Map<String, Int>,
    internal val staged: WorkspaceFiles,
    internal val replaces: UUID?,
)

internal class WorkspaceBackup(
    private val files: PersonalWorkspaceFiles,
    private val personal: () -> Pair<WorkspaceFiles, AttendanceDatabase>,
    private val demoActive: () -> Boolean,
    private val activate: suspend (WorkspaceFiles) -> Unit,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val lock = Mutex()
    private var prepared: BackupPreview? = null

    suspend fun export(open: () -> OutputStream, password: CharArray) = withContext(Dispatchers.IO) {
        lock.withLock {
            requirePersonal()
            val (source, db) = personal()
            val document = db.withTransaction {
                JSONObject().put("schemaVersion", BackupFormat.SCHEMA).put("createdAt", clock.instant().toString())
                    .put("tables", BackupRows.export(db.openHelper.writableDatabase))
                    .put("settings", BackupPreferences.export(source))
            }
            ensureActive()
            BackupFormat.write(open, password, document)
        }
    }

    suspend fun prepare(open: () -> InputStream, password: CharArray): BackupPreview = withContext(Dispatchers.IO) {
        lock.withLock {
            requirePersonal()
            prepared?.let { files.discard(it.staged) }
            prepared = null
            val document = open().use { BackupFormat.read(it, password) }
            val schema = document.strictLong("schemaVersion")
            if (schema !in 1L..BackupFormat.SCHEMA.toLong()) throw BackupException("This database schema version is unsupported.")
            val candidate = files.stage()
            try {
                require(document.keys().asSequence().toSet() == setOf("schemaVersion", "createdAt", "tables", "settings"))
                val createdAt = Instant.parse(document.strictString("createdAt")).also { it.toEpochMilli() }
                val now = clock.instant()
                val db = AttendanceDatabase.open(candidate.context, candidate.database)
                val counts = try {
                    val loaded = db.withTransaction {
                        BackupRows.load(db.openHelper.writableDatabase, document.getJSONObject("tables"), schema.toInt(), now.toEpochMilli())
                    }
                    BackupPreferences.restore(document.getJSONObject("settings"), schema.toInt(), candidate, db, now)
                    db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use {
                        check(it.moveToFirst() && it.getInt(0) == 0) { "Could not finalize the restored database." }
                    }
                    loaded
                } finally {
                    db.close()
                }
                ensureActive()
                BackupPreview(createdAt, schema.toInt(), counts, candidate, personal().first.id).also { prepared = it }
            } catch (failure: Exception) {
                files.discard(candidate)
                when (failure) {
                    is CancellationException, is BackupException -> throw failure
                    is IOException, is android.database.sqlite.SQLiteFullException ->
                        throw BackupException("Could not stage the restore. Check available storage and try again.", failure)
                    else -> throw BackupException("The backup contains invalid or conflicting records.", failure)
                }
            }
        }
    }

    suspend fun restore(preview: BackupPreview) = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            requirePersonal()
            val current = personal().first
            if (prepared !== preview || preview.replaces != current.id) {
                throw BackupException("This preview has expired. Choose the backup again.")
            }
            activate(preview.staged)
            prepared = null
        }
    }

    suspend fun discard(preview: BackupPreview) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (prepared === preview) {
                files.discard(preview.staged)
                prepared = null
            }
        }
    }

    private fun requirePersonal() {
        if (demoActive()) throw BackupException("Exit demo mode to back up or restore your personal workspace.")
    }
}
