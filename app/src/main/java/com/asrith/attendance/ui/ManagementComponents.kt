package com.asrith.attendance.ui

import android.database.sqlite.SQLiteConstraintException
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.domain.repository.PersistenceConflict
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

internal sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data object Failed : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

@Composable
internal fun <T> Observe(
    flow: Flow<T>,
    loadError: String,
    content: @Composable (T) -> Unit,
) {
    var retry by remember(flow) { mutableIntStateOf(0) }
    key(flow, retry) {
        val states = remember(flow, retry) {
            flow.map<T, Load<T>> { Load.Ready(it) }
                .onStart { emit(Load.Loading) }
                .catch { emit(Load.Failed) }
        }
        val state by states.collectAsStateWithLifecycle(initialValue = Load.Loading)
        when (val loaded = state) {
            Load.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            Load.Failed -> LoadError(loadError) { retry++ }
            is Load.Ready -> content(loaded.value)
        }
    }
}

@Composable internal fun LoadError(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.compact)) {
        ErrorText(message)
        TextButton(onClick = onRetry) { Text("Try again") }
    }
}

@Composable internal fun ErrorText(message: String) {
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

internal fun Exception.userMessage(fallback: String): String = when (this) {
    is com.asrith.attendance.data.backup.BackupException -> message ?: fallback
    is PersistenceConflict, is IllegalArgumentException -> message ?: fallback
    is SQLiteConstraintException -> when {
        message.orEmpty().contains("Invalid or overlapping semester dates") ->
            "These dates overlap an existing semester or are out of order."
        message.orEmpty().contains("Invalid or overlapping timetable revision") ->
            "This date range overlaps an existing revision or falls outside the semester."
        message.orEmpty().contains("Semester edit conflicts") ->
            "The change conflicts with saved classes, calendar dates, or the semester’s locked time zone."
        else -> fallback
    }
    else -> fallback
}

@Composable
internal fun <T> ChoiceMenu(label: String, options: List<T>, name: (T) -> String, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = options.isNotEmpty(), shape = MaterialTheme.shapes.small) {
            Text(label, Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(Space.item))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(name(option)) }, onClick = {
                    expanded = false
                    onSelect(option)
                })
            }
        }
    }
}

@Composable internal fun FormField(label: String, value: String, onChange: (String) -> Unit, enabled: Boolean = true) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, enabled = enabled)
}

internal fun parseDate(value: String, label: String): LocalDate =
    try {
        LocalDate.parse(value.trim())
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("Enter $label as YYYY-MM-DD.")
    }

internal fun parseTime(value: String, label: String): LocalTime =
    try {
        LocalTime.parse(value.trim())
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("Enter $label in 24-hour format, such as 09:00.")
    }

@Stable
internal class FormSubmission(private val scope: CoroutineScope) {
    var saving by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun save(fallback: String, onSuccess: () -> Unit, action: suspend () -> Unit) {
        if (saving) return
        saving = true
        error = null
        scope.launch(Dispatchers.Main.immediate) {
            try {
                action()
                onSuccess()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                error = failure.userMessage(fallback)
            } finally {
                saving = false
            }
        }
    }
}

@Composable internal fun rememberSubmission(): FormSubmission {
    val scope = rememberCoroutineScope()
    return remember(scope) { FormSubmission(scope) }
}

@Composable
internal fun EditorDialog(
    title: String,
    submission: FormSubmission,
    onClose: () -> Unit,
    onSave: () -> Unit,
    confirmLabel: String = "Save",
    canConfirm: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        properties = DialogProperties(decorFitsSystemWindows = false),
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        onDismissRequest = { if (!submission.saving) onClose() },
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            val scroll = rememberScrollState()
            val error = submission.error
            LaunchedEffect(error) {
                if (error != null) scroll.scrollTo(scroll.maxValue)
            }
            Column(
                Modifier.fillMaxWidth().heightIn(max = 450.dp).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(Space.group),
            ) {
                content()
                error?.let { ErrorText(it) }
            }
        },
        dismissButton = { TextButton(onClick = onClose, enabled = !submission.saving) { Text("Cancel") } },
        confirmButton = {
            TextButton(onClick = onSave, enabled = !submission.saving && canConfirm) {
                Text(if (submission.saving) "Saving…" else confirmLabel)
            }
        },
    )
}
