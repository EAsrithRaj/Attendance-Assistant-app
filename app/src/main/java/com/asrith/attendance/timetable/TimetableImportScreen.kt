package com.asrith.attendance.timetable

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.asrith.attendance.domain.model.Semester
import com.asrith.attendance.domain.model.Subject
import com.asrith.attendance.domain.repository.PersistenceConflict
import com.asrith.attendance.domain.timetable.*
import com.asrith.attendance.ui.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimetableImportScreen(
    management: ManagementViewModel,
    repository: TimetableImportRepository,
    onClose: () -> Unit,
    onSaved: () -> Unit,
    ocr: TimetableOcrViewModel = viewModel(),
) {
    val state by ocr.state.collectAsStateWithLifecycle()
    val select = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) ocr.load(uri)
    }
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture(), ocr::captureFinished)
    val draft = state.draft
    if (draft == null) {
        Screen {
            SectionCard {
                SectionHeading("Choose a timetable", "Use a screenshot or photo. You can correct every period before saving.")
                state.bitmap?.let { bitmap ->
                    Image(bitmap.asImageBitmap(), "Timetable image preview", Modifier.fillMaxWidth().heightIn(max = 330.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !state.working, onClick = {
                        select.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Text("Choose image") }
                    OutlinedButton(enabled = !state.working, onClick = {
                        try {
                            capture.launch(ocr.startCapture())
                        } catch (_: Exception) {
                            ocr.cameraUnavailable()
                        }
                    }) { Text("Take photo") }
                }
                if (state.bitmap != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ocr::extract, enabled = !state.working) { Text("Extract timetable") }
                        TextButton(onClick = ocr::rotate, enabled = !state.working) { Text("Rotate 90°") }
                    }
                }
                if (state.working) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.problem?.let { ErrorText(it) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = ocr::showManualReview, enabled = !state.working) { Text("Enter periods manually") }
                TextButton(onClick = onClose) { Text("Cancel import") }
            }
        }
    } else {
        Observe(management.semesters, "Could not load semesters.") { semesters ->
            Observe(management.subjects, "Could not load subjects.") { subjects ->
                var addingSemester by rememberSaveable { mutableStateOf(false) }
                TimetableDraftReview(draft, state.bitmap, semesters, subjects, repository, management::today,
                    onImage = ocr::showPreview, onDiscard = onClose, onSaved = onSaved,
                    onAddSemester = { addingSemester = true })
                if (addingSemester) SemesterEditor(management, null, { addingSemester = false }) { id ->
                    draft.semesterId = id
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimetableDraftReview(
    draft: TimetableReviewDraft,
    bitmap: Bitmap?,
    semesters: List<Semester>,
    subjects: List<Subject>,
    repository: TimetableImportRepository,
    today: (ZoneId) -> LocalDate,
    onImage: () -> Unit,
    onDiscard: () -> Unit,
    onSaved: () -> Unit,
    onAddSemester: (() -> Unit)? = null,
) {
    var editing by remember(draft) { mutableStateOf<DraftPeriod?>(null) }
    var approval by remember(draft) { mutableStateOf<TimetableImportReview?>(null) }
    var leaving by remember(draft) { mutableStateOf<(() -> Unit)?>(null) }
    var saveError by remember(draft) { mutableStateOf<String?>(null) }
    var showingImage by remember(draft) { mutableStateOf(false) }
    val reviewAction = rememberSubmission()
    BackHandler {
        when {
            showingImage -> showingImage = false
            editing != null -> editing = null
            approval != null -> approval = null
            leaving != null -> leaving = null
            !reviewAction.saving -> leaving = onDiscard
        }
    }
    val selected = semesters.find { it.id == draft.semesterId }
    LaunchedEffect(selected?.id) {
        if (selected != null && draft.effectiveDate.isBlank()) {
            draft.effectiveDate = maxOf(selected.startDate, today(selected.zoneId).plusDays(1)).toString()
        }
    }
    val mode = draft.mode
    val sorted = draft.rows.sortedWith(compareBy({ it.day?.value ?: 8 }, { it.start }))
    val (flagged, ready) = sorted.partition { it.requiresReview(subjects) }
    Screen {
        ActionRow(action = {
            if (bitmap != null) TextButton(onClick = { showingImage = true }) { Text("View full image") }
        }) {
            SectionHeading("Review periods", if (bitmap != null) "Recognized on this device" else null)
        }
        SectionCard {
            Text("Target semester and effective date", style = MaterialTheme.typography.titleMedium)
            if (semesters.isEmpty()) {
                Text("Add a semester before saving these periods. Your draft stays open.", style = MaterialTheme.typography.bodyMedium)
                if (onAddSemester != null) OutlinedButton(onClick = onAddSemester) { Text("Add semester") }
            } else {
                ChoiceMenu(selected?.name ?: "Choose semester", semesters, Semester::name) {
                    draft.semesterId = it.id
                    draft.effectiveDate = maxOf(it.startDate, today(it.zoneId).plusDays(1)).toString()
                }
            }
            if (selected != null) FormField("Effective date (YYYY-MM-DD)", draft.effectiveDate, { draft.effectiveDate = it })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimetableImportMode.entries.forEach { option ->
                    FilterChip(selected = mode == option, onClick = { draft.mode = option }, label = { Text(option.label) })
                }
            }
            if (mode == TimetableImportMode.REPLACE) Text("Review the change through the last instructional date.")
        }
        if (draft.rows.isEmpty()) Text("No usable periods yet. Add one manually or choose a clearer image.")
        if (flagged.isNotEmpty()) {
            val colors = MaterialTheme.colorScheme
            SectionCard(color = colors.tertiaryContainer) {
                Text("Needs review · ${flagged.size}", color = colors.onTertiaryContainer, style = MaterialTheme.typography.titleMedium)
                Text("Resolve these rows before reviewing timetable changes.", color = colors.onTertiaryContainer)
            }
            flagged.forEach { period ->
                key(period.id) {
                    DraftPeriodCard(period, subjects, onEdit = { editing = period }, onExclude = { draft.rows.remove(period) })
                }
            }
        }
        if (ready.isNotEmpty()) {
            SectionHeading("Ready · ${ready.size}")
            ready.groupBy { it.day }.forEach { (day, rows) ->
                Text(day?.displayName() ?: "Weekday needed", style = MaterialTheme.typography.titleMedium)
                rows.forEach { period ->
                    key(period.id) {
                        DraftPeriodCard(period, subjects, onEdit = { editing = period }, onExclude = { draft.rows.remove(period) })
                    }
                }
            }
        }
        OutlinedButton(onClick = { editing = DraftPeriod() }) { Text("Add period") }
        reviewAction.error?.let { ErrorText(it) }
        saveError?.let { ErrorText(it) }
        Button(enabled = selected != null && mode != null && flagged.isEmpty() && draft.rows.isNotEmpty() && !reviewAction.saving,
            onClick = {
                saveError = null
                reviewAction.save("Could not prepare this timetable. Review the periods and try again.", {}) {
                    approval = repository.review(draft.request(subjects))
                }
            },
        ) { Text("Review changes") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { leaving = onImage }) { Text(if (bitmap == null) "Choose image" else "Back to image") }
            TextButton(onClick = { leaving = onDiscard }) { Text("Discard import") }
        }
    }
    if (showingImage && bitmap != null) Dialog(onDismissRequest = { showingImage = false }) {
        Surface {
            Column(Modifier.padding(12.dp)) {
                Image(bitmap.asImageBitmap(), "Full timetable image", Modifier.fillMaxWidth().heightIn(max = 500.dp))
                TextButton(onClick = { showingImage = false }) { Text("Close image") }
            }
        }
    }
    editing?.let { period ->
        key(period.id) {
            EditDraftPeriod(period, bitmap, subjects, onClose = { editing = null }, onApply = {
                draft.put(it)
                editing = null
            })
        }
    }
    approval?.let { review ->
        ConfirmTimetableImport(review, { approval = null }, onSaved, repository) { message ->
            saveError = message
            approval = null
        }
    }
    leaving?.let { leave ->
        AlertDialog(
            title = { Text("Discard this draft?") },
            text = { Text("Unsaved period edits will be discarded. Any semester you saved will remain.") },
            onDismissRequest = { leaving = null },
            confirmButton = { TextButton(onClick = { leaving = null; leave() }) { Text("Discard draft") } },
            dismissButton = { TextButton(onClick = { leaving = null }) { Text("Keep reviewing") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DraftPeriodCard(row: DraftPeriod, subjects: List<Subject>, onEdit: () -> Unit, onExclude: () -> Unit) {
    val selected = row.subject(subjects)
    val name = when (selected) {
        is ImportSubject.Existing -> subjects.find { it.id == selected.id }?.name
        is ImportSubject.New -> selected.name
        null -> null
    }
    SectionCard {
        row.day?.let { Text(it.displayName(), style = MaterialTheme.typography.labelMedium) }
        Text(name ?: row.name.ifBlank { row.code.ifBlank { "Subject needed" } }, style = MaterialTheme.typography.titleMedium)
        Text(listOfNotNull("${row.start.ifBlank { "Start needed" }} – ${row.end.ifBlank { "End needed" }}",
            row.code.ifBlank { null }, row.room.ifBlank { null }).joinToString(" · "))
        if (!row.reviewed) {
            if (row.original?.uncertainText == true) ErrorText("Text recognition · Low confidence")
            row.original?.structure?.takeIf { it.isNotEmpty() }?.let { issues ->
                ErrorText("Timetable structure · " + issues.joinToString(", ") { it.label })
            }
        }
        if (selected == null) ErrorText(row.suggestion(subjects).issue ?: "Choose or create a subject.")
        FlowRow {
            TextButton(onClick = onEdit) { Text(if (row.requiresReview(subjects)) "Review period" else "Edit period") }
            TextButton(onClick = onExclude) { Text("Exclude") }
        }
    }
}

@Composable
private fun EditDraftPeriod(
    initial: DraftPeriod, bitmap: Bitmap?, subjects: List<Subject>, onClose: () -> Unit, onApply: (DraftPeriod) -> Unit,
) {
    var row by remember { mutableStateOf(initial) }
    val submission = rememberSubmission()
    val selected = row.subject(subjects)
    val name = if (selected is ImportSubject.Existing) subjects.find { it.id == selected.id }?.name else null
    EditorDialog("Review period", submission, onClose, onSave = {
        val confirmed = row.copy(reviewed = true)
        submission.save("Could not accept this period.", { onApply(confirmed) }) { confirmed.accepted(subjects) }
    }, confirmLabel = "Apply") {
        initial.original?.let { original ->
            if (bitmap != null) {
                val crop = remember(bitmap, original.box) { timetableSourceCrop(bitmap, original.box).asImageBitmap() }
                Image(crop, "Recognized timetable area", Modifier.fillMaxWidth().heightIn(max = 110.dp))
            }
            Text(original.source, style = MaterialTheme.typography.bodySmall)
            if (original.uncertainText) ErrorText("Text recognition · Low confidence")
            original.structure.forEach { Text("Timetable structure · ${it.label}", style = MaterialTheme.typography.bodySmall) }
        }
        ChoiceMenu(row.day?.displayName() ?: "Choose weekday", DayOfWeek.entries, DayOfWeek::displayName) {
            row = row.copy(day = it)
        }
        FormField("Start (HH:mm)", row.start, { row = row.copy(start = it) })
        FormField("End (HH:mm)", row.end, { row = row.copy(end = it) })
        FormField("Subject name", row.name, { row = row.copy(name = it, assignment = null) })
        FormField("Subject code", row.code, { row = row.copy(code = it, assignment = null) })
        ChoiceMenu(name?.let { "Use $it" } ?: "Match existing subject", subjects.filter { it.isActive },
            { listOfNotNull(it.name, it.code).joinToString(" · ") }) { row = row.copy(assignment = ImportSubject.Existing(it.id)) }
        OutlinedButton(enabled = row.name.isNotBlank(), onClick = {
            row = row.copy(assignment = ImportSubject.New(row.name.trim(), row.code.trim().ifBlank { null }))
        }) { Text(if (selected is ImportSubject.New) "New subject selected" else "Use as new subject") }
        if (selected == null || selected is ImportSubject.New) row.suggestion(subjects).issue?.let { ErrorText(it) }
        FormField("Room", row.room, { row = row.copy(room = it) })
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(row.allowOverlap, role = Role.Checkbox) { row = row.copy(allowOverlap = it) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(row.allowOverlap, onCheckedChange = null)
            Text("Allow this period to run in parallel")
        }
    }
}

@Composable
private fun ConfirmTimetableImport(
    review: TimetableImportReview, onClose: () -> Unit, onSaved: () -> Unit,
    repository: TimetableImportRepository, onConflict: (String) -> Unit,
) {
    val submission = rememberSubmission()
    EditorDialog("Confirm timetable changes", submission, onClose, onSave = {
        submission.save("Could not save the timetable.", {}) {
            try {
                repository.save(review)
                onSaved()
            } catch (failure: PersistenceConflict) {
                onConflict(failure.message ?: "The timetable changed. Review it again.")
            } catch (failure: IllegalArgumentException) {
                onConflict(failure.message ?: "The timetable changed. Review it again.")
            } catch (_: android.database.sqlite.SQLiteConstraintException) {
                onConflict("The timetable conflicts with saved data. Review the changes again.")
            }
        }
    }, confirmLabel = if (review.hasChanges) "Confirm and save" else "Done") {
        Text("${review.semester.name} · From ${review.request.from}")
        if (review.alreadyScheduled > 0) Text("${review.alreadyScheduled} already scheduled")
        if (review.newSubjects.isNotEmpty()) Text("New subjects · " + review.newSubjects.joinToString { subject ->
            listOfNotNull(subject.name, subject.code).joinToString(" ")
        })
        if (review.request.mode == TimetableImportMode.REPLACE) {
            Text("Before", style = MaterialTheme.typography.titleSmall)
            if (review.before.isEmpty()) Text("No periods in this range.")
            review.before.forEach { PeriodChange(it) }
            Text("After", style = MaterialTheme.typography.titleSmall)
            review.after.forEach { PeriodChange(it) }
            if (review.ended.isNotEmpty()) {
                Text("Ending or replacing", style = MaterialTheme.typography.titleSmall)
                review.ended.forEach { period ->
                    PeriodChange(period.copy(revision = period.revision.copy(
                        effectiveFrom = maxOf(review.request.from, period.revision.effectiveFrom),
                    )))
                }
            }
        } else {
            Text("Periods to add", style = MaterialTheme.typography.titleSmall)
            if (review.written.isEmpty()) Text("All selected periods are already scheduled.")
            review.written.forEach { PeriodChange(it) }
        }
    }
}

@Composable
private fun PeriodChange(period: ImportPeriod) {
    val edition = period.revision
    Text("${edition.weekday.displayName()} · ${edition.startTime}–${edition.endTime} · ${period.subject.name}" +
        (edition.roomNumber?.let { " · $it" } ?: "") + "\n${edition.effectiveFrom} through ${edition.effectiveUntilExclusive.minusDays(1)}")
}

private fun DayOfWeek.displayName(): String = getDisplayName(TextStyle.FULL, Locale.getDefault())
