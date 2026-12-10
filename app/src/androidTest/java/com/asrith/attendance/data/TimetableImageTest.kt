package com.asrith.attendance.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.asrith.attendance.domain.timetable.OcrBox
import com.asrith.attendance.domain.timetable.TimetableParser
import com.asrith.attendance.timetable.recognizeTimetableImage
import com.asrith.attendance.timetable.rotateTimetableImage
import com.asrith.attendance.timetable.timetableSourceCrop
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimetableImageTest {
    @Test fun rotatesAndClipsReviewCropsWithinTheBitmap() {
        val image = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        val turned = rotateTimetableImage(image)
        assertEquals(40, turned.width)
        assertEquals(80, turned.height)
        val clipped = timetableSourceCrop(turned, OcrBox(-10f, -4f, 9f, 23f))
        assertEquals(23, clipped.width)
        assertEquals(37, clipped.height)
    }

    @Test fun bundledRecognizerExtractsAHighContrastTimetableOnAndroid() = runBlocking<Unit> {
        assumeTrue("ML Kit uses native Android libraries", System.getProperty("java.vm.name") == "Dalvik")
        val image = Bitmap.createBitmap(1100, 410, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(Color.WHITE)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 48f }
        canvas.drawText("Monday", 48f, 78f, ink)
        canvas.drawText("09:00 - 10:00", 48f, 161f, ink)
        canvas.drawText("Physics PH101", 460f, 161f, ink)
        canvas.drawText("11:00 - 12:00", 48f, 247f, ink)
        canvas.drawText("Algorithms CS202", 460f, 247f, ink)
        val parsed = TimetableParser.parse(recognizeTimetableImage(image))
        val physics = parsed.single { it.subject.equals("Physics", true) }
        assertEquals(DayOfWeek.MONDAY, physics.day)
        assertEquals(LocalTime.of(9, 0), physics.start)
        assertEquals("PH101", physics.code)
        assertTrue(parsed.any { it.subject.equals("Algorithms", true) })
    }
}
