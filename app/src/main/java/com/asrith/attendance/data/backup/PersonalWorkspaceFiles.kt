package com.asrith.attendance.data.backup

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID

internal const val COVERAGE_PREFERENCES = "personal_timetable_coverage_v1"
internal const val GPS_PREFERENCES = "personal_gps_settings"
internal const val DAILY_PREFERENCES = "personal_daily_summary_v1"

internal class PersonalWorkspaceFiles(
    private val base: Context,
    private val root: File = File(base.noBackupFilesDir, "personal-workspaces"),
    private val originalDatabase: String = "attendance.db",
) {
    private val pointer = File(root, "active")

    fun active(): WorkspaceFiles {
        val id = if (pointer.exists()) UUID.fromString(pointer.readText()) else null
        val workspace = forId(id)
        if (id != null) check(File(workspace.database).isFile) { "The active personal workspace is missing." }
        return workspace
    }

    fun stage(): WorkspaceFiles {
        val files = forId(UUID.randomUUID())
        if (File(files.database).parentFile?.mkdirs() != true) {
            throw BackupException("Could not create the restored workspace. Check available storage and try again.")
        }
        return files
    }

    fun activate(files: WorkspaceFiles) {
        val id = requireNotNull(files.id)
        check(File(files.database).isFile)
        val pending = File(root, "active.new")
        try {
            pending.outputStream().use {
                it.write(id.toString().toByteArray(Charsets.US_ASCII))
                it.fd.sync()
            }
            Files.move(pending.toPath(), pointer.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    fun discard(files: WorkspaceFiles) {
        val id = files.id ?: return
        if (active().id == id) return
        for (name in listOf(COVERAGE_PREFERENCES, GPS_PREFERENCES, DAILY_PREFERENCES)) {
            base.deleteSharedPreferences("${name}_$id")
        }
        File(files.database).parentFile?.deleteRecursively()
    }

    /** Called once at process start, before any staging or workspace handles are created. */
    fun discardOrphans() {
        val activeId = active().id
        root.listFiles().orEmpty().filter { it.isDirectory }.forEach { directory ->
            val id = runCatching { UUID.fromString(directory.name) }.getOrNull()
            if (id != null && id != activeId) discard(forId(id))
        }
        File(root, "active.new").delete()
    }

    private fun forId(id: UUID?): WorkspaceFiles {
        val context = if (id == null) base else object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                base.getSharedPreferences("${name}_$id", mode)
        }
        val name = if (id == null) originalDatabase else File(File(root, id.toString()), "attendance.db").absolutePath
        return WorkspaceFiles(id, name, context)
    }
}

internal data class WorkspaceFiles(val id: UUID?, val database: String, val context: Context) {
    fun preferences(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
}
