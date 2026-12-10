package com.asrith.attendance.timetable

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import com.asrith.attendance.domain.timetable.OcrBox
import com.asrith.attendance.domain.timetable.OcrToken
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

class TimetableImageProvider : FileProvider()

internal fun readTimetableImage(resolver: ContentResolver, uri: Uri): Bitmap {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Select an image from the photo picker." }
    fun open() = requireNotNull(resolver.openInputStream(uri)) { "Could not open the image." }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, bounds) }
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Choose a readable image." }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 3_600 ||
        bounds.outWidth.toLong() / sample * (bounds.outHeight / sample) > 7_000_000) sample *= 2
    val orientation = open().use { stream ->
        try {
            ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: java.io.IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }
    val bitmap = requireNotNull(open().use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    }) { "Could not decode the image." }
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
    }
    if (matrix.isIdentity) return bitmap
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
        if (it !== bitmap) bitmap.recycle()
    }
}

internal fun rotateTimetableImage(bitmap: Bitmap): Bitmap = Bitmap.createBitmap(
    bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { setRotate(90f) }, true,
)

internal fun timetableSourceCrop(bitmap: Bitmap, box: OcrBox): Bitmap {
    val margin = 14
    val left = (box.left.toInt() - margin).coerceIn(0, bitmap.width - 1)
    val top = (box.top.toInt() - margin).coerceIn(0, bitmap.height - 1)
    val right = (box.right.toInt() + margin).coerceIn(left + 1, bitmap.width)
    val bottom = (box.bottom.toInt() + margin).coerceIn(top + 1, bitmap.height)
    return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
}

internal suspend fun recognizeTimetableImage(bitmap: Bitmap): List<OcrToken> = suspendCancellableCoroutine { continuation ->
    val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        client.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener { task ->
            try {
                if (!continuation.isActive) return@addOnCompleteListener
                if (!task.isSuccessful) {
                    continuation.resumeWithException(task.exception ?: IllegalStateException("Could not recognize the timetable."))
                    return@addOnCompleteListener
                }
                val tokens = task.result.textBlocks.flatMap { block ->
                    block.lines.flatMap { line ->
                        line.elements.mapNotNull { element ->
                            element.boundingBox?.let { box ->
                                OcrToken(element.text, OcrBox(box.left.toFloat(), box.top.toFloat(),
                                    box.right.toFloat(), box.bottom.toFloat()), element.confidence.takeIf { it in 0f..1f })
                            }
                        }
                    }
                }
                continuation.resume(tokens)
            } catch (failure: Exception) {
                if (continuation.isActive) continuation.resumeWithException(failure)
            } finally {
                client.close()
            }
        }
    } catch (failure: Exception) {
        client.close()
        continuation.resumeWithException(failure)
    }
}
