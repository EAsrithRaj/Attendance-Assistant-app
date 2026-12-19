package com.asrith.attendance.domain.timetable

import java.time.DayOfWeek
import java.time.LocalTime
import java.util.Locale
import kotlin.math.abs

data class OcrBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val x get() = (left + right) / 2
    val y get() = (top + bottom) / 2
    val height get() = bottom - top

    fun union(other: OcrBox) = OcrBox(minOf(left, other.left), minOf(top, other.top),
        maxOf(right, other.right), maxOf(bottom, other.bottom))

    fun centre(horizontal: Boolean) = if (horizontal) x else y
    fun low(horizontal: Boolean) = if (horizontal) left else top
    fun high(horizontal: Boolean) = if (horizontal) right else bottom
}

data class OcrToken(val text: String, val box: OcrBox, val confidence: Float? = null)

enum class StructuralIssue(val label: String) {
    WEEKDAY("Confirm weekday"), ROW("Confirm row assignment"), COLUMN("Confirm column assignment"),
    TIME("Enter or confirm both times"), SUBJECT("Confirm subject assignment"),
    SPAN("Confirm the span and number of periods"),
}

data class TimetableCandidate(
    val day: DayOfWeek?,
    val start: LocalTime?,
    val end: LocalTime?,
    val subject: String,
    val code: String?,
    val room: String?,
    val source: String,
    val box: OcrBox,
    val uncertainText: Boolean,
    val structure: Set<StructuralIssue>,
)

object TimetableParser {
    private val weekdays = DayOfWeek.entries.associateBy { it.name.lowercase(Locale.ROOT).take(3) }
    private val dayPattern = Regex("^(mon(day)?|tue(s(day)?|day)?|wed(nesday)?|thu(r(s(day)?)?|rs|rsday)?|fri(day)?|sat(urday)?|sun(day)?)\\.?[:]?$", RegexOption.IGNORE_CASE)
    private val timeRange = Regex(
        """(?<![\p{L}\d])(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm)?\s*(?:[-–—]|\bto\b)\s*(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm)?(?![\p{L}\d])""",
        RegexOption.IGNORE_CASE,
    )
    private val breakLabel = Regex("""^(?:(?:tea|recess|lunch|meal)(?:\s+break)?|break|free|recess)\s*[:.]?$""", RegexOption.IGNORE_CASE)
    private val periodLabel = Regex("""^(?:period\s*|p)\d+\s*[:.]?$""", RegexOption.IGNORE_CASE)
    private val roomPattern = Regex("""\b(?:room|rm\.?|venue)\s*[:#]?\s*([\p{L}\d][\p{L}\d./-]*(?:\s*[-–]\s*[\p{L}\d]+)?)""", RegexOption.IGNORE_CASE)
    private val codePattern = Regex("""(?<![\p{L}\d])([A-Z]{2,8}[- ]?\d{2,5}[A-Z]?)(?![\p{L}\d])""")

    fun parse(input: List<OcrToken>): List<TimetableCandidate> {
        val tokens = input.filter { it.text.isNotBlank() && it.box.height > 0 && it.box.right > it.box.left }
        if (tokens.isEmpty()) return emptyList()
        val height = tokens.map { it.box.height }.sorted()[tokens.size / 2]
        val lines = lines(tokens, height)
        val days = tokens.mapNotNull { token -> day(token.text)?.let { DayHeader(it, token) } }
        val times = lines.flatMap { line ->
            ranges(line).map { Header(it.box, it.times, it.tokens.any(::lowConfidence), it.tokens) }
        }
        val grid = grid(days, times, lines, height)
        return grid?.let { parseGrid(tokens, it, height) } ?: parseList(lines)
    }

    private fun grid(days: List<DayHeader>, times: List<Header>, lines: List<List<OcrToken>>, height: Float): Grid? {
        if (days.isEmpty() || days.distinctBy { it.day }.size != days.size) return null
        val xSpread = days.maxOf { it.token.box.x } - days.minOf { it.token.box.x }
        val ySpread = days.maxOf { it.token.box.y } - days.minOf { it.token.box.y }
        val daysHorizontal = if (days.size > 1) xSpread > ySpread else times.any {
            it.box.x < days.single().token.box.x - height && it.box.y > days.single().token.box.y + height
        }
        if (minOf(xSpread, ySpread) > maxOf(height * 1.4f, maxOf(xSpread, ySpread) / 5)) return null
        val firstDay = days.minOf { it.token.box.centre(daysHorizontal) }
        val headerCross = days.map { it.token.box.centre(!daysHorizontal) }.average().toFloat()
        val headerLabels = lines.flatMap { line ->
            val whole = line.joinToString(" ") { it.text }
            if (breakLabel.matches(whole) || periodLabel.matches(whole)) listOf(line)
            else line.filter { breakLabel.matches(it.text) || periodLabel.matches(it.text) }.map(::listOf)
        }.map { parts -> Header(parts.bounds(), null, parts.any(::lowConfidence), parts) }
        val marks = (times + headerLabels).filter {
            it.box.centre(daysHorizontal) < firstDay - height / 2 &&
                it.box.centre(!daysHorizontal) > headerCross + height / 2
        }
        if (marks.isEmpty()) return null
        val timedMarks = marks.filter { it in times }.ifEmpty { marks }
        val clockCross = timedMarks.map { it.box.centre(daysHorizontal) }.sorted()[timedMarks.size / 2]
        val slots = marks.filter { abs(it.box.centre(daysHorizontal) - clockCross) <= height * 2 }
            .sortedBy { it.box.centre(!daysHorizontal) }
            .fold(mutableListOf<Header>()) { grouped, item ->
                if (grouped.none { abs(it.box.centre(!daysHorizontal) - item.box.centre(!daysHorizontal)) < height / 2 }) grouped.add(item)
                grouped
            }
        return Grid(daysHorizontal, days.sortedBy { it.token.box.centre(daysHorizontal) }, slots)
    }

    private fun parseGrid(tokens: List<OcrToken>, grid: Grid, height: Float): List<TimetableCandidate> {
        val dayAxis = grid.daysHorizontal
        val dayBoxes = grid.days.map { it.token.box }
        val slotBoxes = grid.slots.map { it.box }
        val dayCuts = cuts(dayBoxes, dayAxis)
        val slotCuts = cuts(slotBoxes, !dayAxis)
        val headers = grid.days.map { it.token }.toSet() + grid.slots.flatMap { it.tokens }
        val cells = tokens.filter { token ->
            token !in headers &&
                token.box.centre(dayAxis) > grid.slots.maxOf { it.box.low(dayAxis) } + height / 2 &&
                token.box.centre(!dayAxis) > dayBoxes.minOf { it.low(!dayAxis) } + height / 2
        }.groupBy { position(it.box.centre(dayAxis), dayCuts) to position(it.box.centre(!dayAxis), slotCuts) }
        return cells.entries.sortedWith(compareBy({ it.key.first }, { it.key.second })).mapNotNull { (cell, parts) ->
            val (dayIndex, slotIndex) = cell
            val day = grid.days[dayIndex]
            val slot = grid.slots[slotIndex]
            val box = parts.bounds()
            val spansDay = crosses(box, dayCuts, dayAxis, height)
            val spansSlot = crosses(box, slotCuts, !dayAxis, height)
            val nearestDay = box.centre(dayAxis)
            val distance = abs(nearestDay - day.token.box.centre(dayAxis))
            val typicalDays = grid.days.zipWithNext().map { (a, b) ->
                b.token.box.centre(dayAxis) - a.token.box.centre(dayAxis)
            }.ifEmpty { listOf(height * 3) }.average()
            val unsureDay = spansDay || distance > maxOf(height * 2.0, typicalDays * .7)
            val typicalSlots = slotBoxes.zipWithNext { a, b -> b.centre(!dayAxis) - a.centre(!dayAxis) }
                .ifEmpty { listOf(maxOf(slot.box.high(!dayAxis) - slot.box.low(!dayAxis), height * 4)) }.average()
            val slotDistance = abs(box.centre(!dayAxis) - slot.box.centre(!dayAxis))
            val unsureSlot = spansSlot || slotDistance > maxOf(height * 3.0, typicalSlots * .8)
            val knownSlot = slot.times.takeUnless { unsureSlot || spansDay }
            val breaks = slot.tokens.joinToString(" ") { it.text }.let(breakLabel::matches)
            // Text gives no cell boundaries. An adjacent empty timed slot could be part of a merged block.
            val possibleSpan = listOf(slotIndex - 1, slotIndex + 1).any {
                it in grid.slots.indices && grid.slots[it].times != null && (dayIndex to it) !in cells
            }
            val source = lines(parts, height).joinToString(" ") { row -> row.joinToString(" ") { it.text } }
            candidate(source, box, parts.any(::lowConfidence) || lowConfidence(day.token) || slot.uncertain,
                day.day.takeUnless { unsureDay }, knownSlot, buildSet {
                    if (spansSlot || spansDay || possibleSpan) add(StructuralIssue.SPAN)
                    if (spansDay || unsureDay) add(if (dayAxis) StructuralIssue.COLUMN else StructuralIssue.ROW)
                    if (unsureSlot || breaks || slot.times == null) add(if (dayAxis) StructuralIssue.ROW else StructuralIssue.COLUMN)
                })
        }
    }

    private fun parseList(lines: List<List<OcrToken>>): List<TimetableCandidate> {
        var currentDay: OcrToken? = null
        var pendingTime: RangeText? = null
        return lines.mapNotNull { line ->
            val dayHeader = line.firstOrNull { day(it.text) != null }
            if (dayHeader != null) {
                currentDay = dayHeader
                pendingTime = null
            }
            // One OCR element can contain both the time range and a course name.
            val body = line.filterNot { it == dayHeader }
            val matchedRanges = ranges(body)
            val range = matchedRanges.singleOrNull()
            val source = body.joinToString(" ") { it.text }
            val text = matchedRanges.asReversed().fold(source) { remaining, part ->
                remaining.removeRange(part.span)
            }.trim(' ', ':', '-', '–', '—')
            if (text.isBlank()) {
                pendingTime = range
                return@mapNotNull null
            }
            val attached = pendingTime.takeIf { range == null && matchedRanges.isEmpty() }
            pendingTime = null
            candidate(text, body.bounds(), line.any(::lowConfidence) ||
                currentDay?.let(::lowConfidence) == true || attached?.tokens?.any(::lowConfidence) == true,
                currentDay?.text?.let(::day), (range ?: attached)?.times, buildSet {
                    if (matchedRanges.size > 1) add(StructuralIssue.SPAN)
                    if (attached != null || matchedRanges.size > 1) add(StructuralIssue.ROW)
                })
        }
    }

    private fun candidate(
        source: String, box: OcrBox, uncertain: Boolean, day: DayOfWeek?, times: Pair<LocalTime, LocalTime>?,
        issues: Set<StructuralIssue>,
    ): TimetableCandidate? {
        val trimmed = source.trim()
        if (breakLabel.matches(trimmed) || periodLabel.matches(trimmed) || trimmed.isBlank() || trimmed in setOf("-", "—", "–")) return null
        val room = roomPattern.find(trimmed)
        val withoutRoom = if (room == null) trimmed else trimmed.removeRange(room.range)
        val codes = codePattern.findAll(withoutRoom).toList()
        val code = codes.singleOrNull()
        val subject = (if (code == null) withoutRoom else withoutRoom.removeRange(code.range)).trim(' ', '(', ')', '-', ':', ',', '/')
        return TimetableCandidate(day, times?.first, times?.second, subject, code?.value, room?.groupValues?.get(1),
            trimmed, box, uncertain, buildSet {
                addAll(issues)
                if (day == null) add(StructuralIssue.WEEKDAY)
                if (times == null) add(StructuralIssue.TIME)
                if (subject.isBlank() || codes.size > 1 || Regex("""[;/|]|\s+or\s+""", RegexOption.IGNORE_CASE).containsMatchIn(subject)) add(StructuralIssue.SUBJECT)
            })
    }

    private fun ranges(line: List<OcrToken>): List<RangeText> {
        val text = line.joinToString(" ") { it.text }
        var offset = 0
        val offsets = line.map { token ->
            val range = offset until offset + token.text.length
            offset += token.text.length + 1
            token to range
        }
        return timeRange.findAll(text).mapNotNull { match ->
            val values = match.groupValues
            if (listOf(values[2], values[3], values[5], values[6]).all(String::isBlank)) return@mapNotNull null
            val parts = offsets.filter { (_, range) -> range.first <= match.range.last && match.range.first <= range.last }.map { it.first }
            val start = clock(values[1], values[2], values[3])
            val end = clock(values[4], values[5], values[6])
            val ambiguous = listOf(values[1] to values[3], values[4] to values[6])
                .any { (hour, suffix) -> suffix.isEmpty() && hour.length == 1 && hour.toInt() in 1..7 }
            RangeText(parts, parts.bounds(), match.range, if (!ambiguous && start != null && end != null && start < end) start to end else null)
        }.toList()
    }

    private fun clock(hour: String, minutes: String, suffix: String): LocalTime? {
        val h = hour.toInt()
        val m = minutes.toIntOrNull() ?: 0
        if (m !in 0..59 || h !in 0..23 || suffix.isNotBlank() && h !in 1..12) return null
        return LocalTime.of(if (suffix.isBlank()) h else h % 12 + if (suffix.equals("pm", true)) 12 else 0, m)
    }

    private fun day(value: String): DayOfWeek? = value.trim().takeIf(dayPattern::matches)?.take(3)?.lowercase(Locale.ROOT)?.let(weekdays::get)
    private fun lowConfidence(token: OcrToken) = token.confidence?.let { it < .72f } == true
    private fun List<OcrToken>.bounds() = map { it.box }.reduce(OcrBox::union)
    private fun cuts(boxes: List<OcrBox>, horizontal: Boolean) = boxes.zipWithNext { a, b ->
        if (a.high(horizontal) <= b.low(horizontal)) (a.high(horizontal) + b.low(horizontal)) / 2
        else (a.centre(horizontal) + b.centre(horizontal)) / 2
    }
    private fun position(value: Float, cuts: List<Float>) = cuts.count { it <= value }
    private fun crosses(box: OcrBox, cuts: List<Float>, horizontal: Boolean, height: Float) =
        cuts.any { it - height / 4 > box.low(horizontal) && it + height / 4 < box.high(horizontal) }

    private fun lines(tokens: List<OcrToken>, height: Float): List<List<OcrToken>> {
        val rows = mutableListOf<MutableList<OcrToken>>()
        for (token in tokens.sortedBy { it.box.y }) {
            val row = rows.lastOrNull()?.takeIf { abs(it.first().box.y - token.box.y) <= height * .65f }
            if (row == null) rows.add(mutableListOf(token)) else row.add(token)
        }
        return rows.map { row -> row.sortedBy { it.box.left } }
    }

    private data class DayHeader(val day: DayOfWeek, val token: OcrToken)
    private data class Header(val box: OcrBox, val times: Pair<LocalTime, LocalTime>?, val uncertain: Boolean, val tokens: List<OcrToken>)
    private data class RangeText(val tokens: List<OcrToken>, val box: OcrBox, val span: IntRange, val times: Pair<LocalTime, LocalTime>?)
    private data class Grid(val daysHorizontal: Boolean, val days: List<DayHeader>, val slots: List<Header>)
}
