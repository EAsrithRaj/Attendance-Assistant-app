package com.asrith.attendance.data.local.converter

import androidx.room.TypeConverter
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.SemesterDayKind
import com.asrith.attendance.domain.model.VerificationMethod
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

internal class DatabaseConverters {
    @TypeConverter fun writeUuid(value: UUID?): String? = value?.toString()
    @TypeConverter fun readUuid(value: String?): UUID? = value?.let(UUID::fromString)
    @TypeConverter fun writeDate(value: LocalDate): Long = value.toEpochDay()
    @TypeConverter fun readDate(value: Long): LocalDate = LocalDate.ofEpochDay(value)
    @TypeConverter fun writeTime(value: LocalTime): Int {
        require(value.second == 0 && value.nano == 0) { "Time requires minute precision" }
        return value.hour * 60 + value.minute
    }
    @TypeConverter fun readTime(value: Int): LocalTime = LocalTime.ofSecondOfDay(value * 60L)
    @TypeConverter fun writeWeekday(value: DayOfWeek?): Int? = value?.value
    @TypeConverter fun readWeekday(value: Int?): DayOfWeek? = value?.let(DayOfWeek::of)
    @TypeConverter fun writeZone(value: ZoneId): String = value.id
    @TypeConverter fun readZone(value: String): ZoneId = ZoneId.of(value)
    @TypeConverter fun writeInstant(value: Instant): Long = value.toEpochMilli()
    @TypeConverter fun readInstant(value: Long): Instant = Instant.ofEpochMilli(value)
    @TypeConverter fun writeDayKind(value: SemesterDayKind): String = value.name
    @TypeConverter fun readDayKind(value: String): SemesterDayKind = SemesterDayKind.valueOf(value)
    @TypeConverter fun writeStatus(value: AttendanceStatus): String = value.name
    @TypeConverter fun readStatus(value: String): AttendanceStatus = AttendanceStatus.valueOf(value)
    @TypeConverter fun writeMethod(value: VerificationMethod): String = value.name
    @TypeConverter fun readMethod(value: String): VerificationMethod = VerificationMethod.valueOf(value)
}
