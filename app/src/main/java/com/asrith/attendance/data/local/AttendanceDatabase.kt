package com.asrith.attendance.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.asrith.attendance.data.local.dao.*
import com.asrith.attendance.data.local.converter.DatabaseConverters
import com.asrith.attendance.data.local.entity.*

@Database(
    entities = [
        SubjectEntity::class, SemesterEntity::class, TimetablePeriodEntity::class,
        TimetablePeriodRevisionEntity::class, SemesterDayOverrideEntity::class, ClassSessionEntity::class,
        AttendanceRecordEntity::class, AttendanceRevisionEntity::class, WriteReceiptEntity::class,
        GpsAttemptEntity::class, ScheduleRevisionEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
@TypeConverters(DatabaseConverters::class)
internal abstract class AttendanceDatabase : RoomDatabase() {
    abstract fun subjects(): SubjectDao
    abstract fun semesters(): SemesterDao
    abstract fun dayOverrides(): SemesterDayOverrideDao
    abstract fun timetable(): TimetableDao
    abstract fun sessions(): ClassSessionDao
    abstract fun attendance(): AttendanceDao
    abstract fun receipts(): WriteReceiptDao
    abstract fun gpsAttempts(): GpsAttemptDao
    abstract fun scheduleRevisions(): ScheduleRevisionDao

    companion object {
        fun open(context: Context, name: String = "attendance.db"): AttendanceDatabase =
            Room.databaseBuilder<AttendanceDatabase>(context.applicationContext, name)
                .addCallback(DatabaseConstraints)
                .addMigrations(GPS_MIGRATION, COVERAGE_MIGRATION)
                .build()
    }
}
