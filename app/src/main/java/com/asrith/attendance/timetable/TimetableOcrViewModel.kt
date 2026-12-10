package com.asrith.attendance.timetable

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.asrith.attendance.domain.timetable.TimetableParser
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class TimetableImageState(
    val bitmap: Bitmap? = null,
    val draft: TimetableReviewDraft? = null,
    val working: Boolean = false,
    val problem: String? = null,
)

internal class TimetableOcrViewModel(
    private val app: Application,
    private val saved: SavedStateHandle,
) : AndroidViewModel(app) {
    private val directory = File(app.cacheDir, "timetable-capture")
    private val mutable = MutableStateFlow(TimetableImageState())
    val state = mutable.asStateFlow()
    private var job: Job? = null

    fun startCapture(): Uri {
        check(directory.exists() || directory.mkdirs()) { "Could not prepare camera capture." }
        deleteCapture()
        directory.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000 }?.forEach { it.delete() }
        val file = File.createTempFile("capture-", ".jpg", directory)
        saved[CAPTURE] = file.name
        return FileProvider.getUriForFile(app, "${app.packageName}.timetable-images", file)
    }

    fun captureFinished(success: Boolean) {
        val file = captureFile() ?: return
        saved.remove<String>(CAPTURE)
        if (!success) {
            file.delete()
            return
        }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.timetable-images", file)
        load(uri, file)
    }

    fun load(uri: Uri, captured: File? = null) {
        if (job?.isActive == true) {
            captured?.delete()
            return
        }
        work("Could not open this timetable image.") {
            try {
                val bitmap = withContext(Dispatchers.IO) { readTimetableImage(app.contentResolver, uri) }
                mutable.value = TimetableImageState(bitmap = bitmap)
            } finally {
                captured?.delete()
            }
        }
    }

    fun rotate() {
        val bitmap = mutable.value.bitmap ?: return
        work("Could not rotate this image.") {
            val rotated = withContext(Dispatchers.Default) { rotateTimetableImage(bitmap) }
            mutable.value = TimetableImageState(bitmap = rotated)
        }
    }

    fun extract() {
        val bitmap = mutable.value.bitmap ?: return
        work("Could not read this image. Try a clearer photo or enter the periods manually.") {
            val tokens = recognizeTimetableImage(bitmap)
            val rows = withContext(Dispatchers.Default) { TimetableParser.parse(tokens) }
            mutable.value = TimetableImageState(bitmap = bitmap, draft = TimetableReviewDraft(rows))
        }
    }

    fun showManualReview() {
        if (!state.value.working) mutable.value = mutable.value.copy(draft = TimetableReviewDraft(emptyList()), problem = null)
    }

    fun showPreview() {
        mutable.value = mutable.value.copy(draft = null, problem = null)
    }

    fun cameraUnavailable() {
        deleteCapture()
        mutable.value = mutable.value.copy(problem = "Camera unavailable. Choose an image instead.")
    }

    override fun onCleared() {
        deleteCapture()
    }

    private fun captureFile() = saved.get<String>(CAPTURE)?.let { File(directory, it) }

    private fun deleteCapture() {
        captureFile()?.delete()
        saved.remove<String>(CAPTURE)
    }

    private fun work(error: String, action: suspend () -> Unit) {
        if (job?.isActive == true) return
        mutable.value = mutable.value.copy(working = true, problem = null)
        job = viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.value = mutable.value.copy(problem = error)
            } finally {
                mutable.value = mutable.value.copy(working = false)
            }
        }
    }

    private companion object { const val CAPTURE = "timetableCaptureFile" }
}
