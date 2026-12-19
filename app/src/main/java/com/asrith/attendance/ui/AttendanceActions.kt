package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import com.asrith.attendance.domain.model.AttendanceStatus
import com.asrith.attendance.domain.model.AttendanceStatus.*
import com.asrith.attendance.domain.repository.DATED_EDIT_REASON
import com.asrith.attendance.domain.scheduling.DatedClass
import java.util.UUID

internal data class AttendanceChange(
    val row: DatedClass,
    val subject: String,
    val status: AttendanceStatus,
    val requiresDistinct: Boolean,
    val remove: Boolean,
    val operationId: UUID = UUID.randomUUID(),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AttendanceActions(
    model: ManagementViewModel,
    row: DatedClass,
    subject: String,
    day: List<DatedClass>,
    canMark: Boolean,
    quick: Boolean = false,
    onEdit: (() -> Unit)? = null,
) {
    var pending by remember(row.session.id) { mutableStateOf<AttendanceChange?>(null) }
    val current = row.attendance?.status
    val replaced = current == CANCELLED && row.attendance?.note == DATED_EDIT_REASON
    fun review(status: AttendanceStatus, remove: Boolean = false) {
        val separate = !row.persisted && day.any {
            it.persisted && it.session.subjectId == row.session.subjectId && it.session.startTime == row.session.startTime
        }
        pending = AttendanceChange(row, subject, status, separate, remove)
    }

    if (!replaced) {
        if (quick && canMark && current == null) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.item)) {
                Button(onClick = { review(PRESENT) }) { Text("Present") }
                OutlinedButton(onClick = { review(ABSENT) }) { Text("Absent") }
                TextButton(onClick = { review(CANCELLED) }) { Text("Cancel") }
            }
        } else {
            val options = (if (canMark) listOf(PRESENT, ABSENT, UNVERIFIED, CANCELLED) else listOf(CANCELLED))
                .filterNot { it == current }
            if (options.isNotEmpty()) {
                ChoiceMenu(if (current == null) "Mark attendance" else "Correct attendance", options,
                    { if (it == CANCELLED) "Cancel period" else it.attendanceLabel() }) { review(it) }
            }
        }
        if (onEdit != null && current != CANCELLED) {
            FlowRow {
                TextButton(onClick = onEdit) { Text("Edit period") }
                TextButton(onClick = { review(CANCELLED, remove = true) }) {
                    Text("Remove period", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    pending?.let { draft ->
        key(draft.operationId) {
            val submission = rememberSubmission()
            val close = { pending = null }
            var distinct by remember { mutableStateOf(false) }
            val destructive = draft.status == CANCELLED
            EditorDialog(
                when { draft.remove -> "Remove dated period?"; destructive -> "Cancel this period?"; else -> "Confirm attendance" },
                submission, close, onSave = {
                    submission.save("Could not save this change. Reopen the period and try again.", close) {
                        model.confirmAttendance(draft, distinct)
                    }
                },
                confirmLabel = when { draft.remove -> "Remove period"; destructive -> "Confirm cancellation"; else -> "Confirm and save" },
                canConfirm = !draft.requiresDistinct || distinct,
            ) {
                Text("${draft.subject} · ${draft.row.session.startTime}–${draft.row.session.endTime}")
                Text(draft.row.session.date.dayLabel(), style = MaterialTheme.typography.bodySmall)
                Text("Current: ${draft.row.attendance?.status.attendanceLabel()}")
                Text("Proposed: ${draft.status.attendanceLabel()}", color = MaterialTheme.colorScheme.primary)
                if (destructive) Text("This date only. The weekly timetable and prior results stay in history.")
                if (draft.requiresDistinct) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(distinct, !submission.saving, Role.Checkbox) { distinct = it },
                        horizontalArrangement = Arrangement.spacedBy(Space.group), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(distinct, null, enabled = !submission.saving)
                        Text("This is a separate period from the saved class at the same time.")
                    }
                }
            }
        }
    }
}
