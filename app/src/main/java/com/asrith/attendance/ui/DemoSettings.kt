package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.data.demo.DemoDataStore

@Composable internal fun DemoBanner(demo: DemoDataStore) {
    val submission = rememberSubmission()
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Demo data", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { submission.save("Could not leave the demo.", {}) { demo.exit() } },
                    enabled = !submission.saving) { Text("My data") }
            }
            submission.error?.let { ErrorText(it) }
        }
    }
}

@Composable internal fun DemoSettings(demo: DemoDataStore) {
    val state by demo.state.collectAsStateWithLifecycle()
    val action = rememberSubmission()
    var removing by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Demo workspace", style = MaterialTheme.typography.titleMedium)
            Text("Explore a sample college timetable and attendance history in a separate workspace.")
            if (state.workspace == null) {
                Button(
                    onClick = { action.save("Could not open the demo workspace.", {}) { demo.open() } },
                    enabled = !action.saving,
                ) { Text(if (action.saving) "Opening…" else if (state.available) "Open demo" else "Generate and open demo") }
                if (state.available) {
                    TextButton(onClick = { removing = true }, enabled = !action.saving) { Text("Remove demo data") }
                }
            } else {
                Text("You’re viewing demo data. Use My data to switch back or remove the demo.")
            }
            action.error?.let { ErrorText(it) }
        }
    }
    if (removing) {
        val submission = rememberSubmission()
        val close = { removing = false }
        EditorDialog("Remove demo data?", submission, close, onSave = {
            submission.save("Could not remove demo data.", close) { demo.remove() }
        }, confirmLabel = "Remove demo data") {
            Text("This removes the sample workspace and any changes you made in it. Your personal data stays on this device.")
        }
    }
}
