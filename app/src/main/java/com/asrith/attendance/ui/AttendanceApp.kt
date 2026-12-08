package com.asrith.attendance.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.asrith.attendance.domain.CalendarGrid
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Destination(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Home", Icons.Filled.Home),
    Calendar("calendar", "Calendar", Icons.Filled.DateRange),
    Subjects("subjects", "Subjects", Icons.AutoMirrored.Filled.List),
    Settings("settings", "Settings", Icons.Filled.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun AttendanceApp(model: AttendanceViewModel = viewModel()) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = Destination.entries.firstOrNull { it.route == entry?.destination?.route } ?: Destination.Home
    fun open(destination: Destination) {
        nav.navigate(destination.route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(if (current == Destination.Home) "Attendance" else current.label, fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Destination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = current == destination,
                        onClick = { open(destination) },
                        icon = { Icon(destination.icon, contentDescription = null) },
                        label = { Text(destination.label) },
                        alwaysShowLabel = true
                    )
                }
            }
        }
    ) { padding ->
        NavHost(navController = nav, startDestination = Destination.Home.route, modifier = Modifier.padding(padding)) {
            composable(Destination.Home.route) { HomeScreen(onSettings = { open(Destination.Settings) }) }
            composable(Destination.Calendar.route) { CalendarScreen(model) }
            composable(Destination.Subjects.route) { SubjectsScreen(onSettings = { open(Destination.Settings) }) }
            composable(Destination.Settings.route) { SettingsScreen() }
        }
    }
}

@Composable private fun Screen(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            content = content
        )
    }
}

@Composable private fun SectionHeading(label: String, supporting: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        supporting?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable private fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable private fun EmptyPanel(icon: ImageVector, title: String, description: String, action: String? = null, onAction: (() -> Unit)? = null) {
    OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            if (action != null && onAction != null) OutlinedButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable private fun HomeScreen(onSettings: () -> Unit) {
    Screen {
        Text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault())), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Overall attendance", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Text("Target 75%", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.labelMedium)
                    }
                }
                Text("—", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                Text("No attendance data yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                Row(Modifier.fillMaxWidth()) {
                    Metric("Attended", "—", Modifier.weight(1f))
                    Metric("Conducted", "—", Modifier.weight(1f))
                    Metric("Can miss", "—", Modifier.weight(1f))
                }
                Text("Leave estimates will use your confirmed attendance and the actual semester timetable.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SectionHeading("Today's timetable")
        EmptyPanel(Icons.Filled.DateRange, "No timetable configured", "Add your subjects and weekly classes when timetable setup becomes available.", "View settings", onSettings)
    }
}

@Composable private fun CalendarScreen(model: AttendanceViewModel) {
    val monthState by model.month.collectAsStateWithLifecycle()
    val selected by model.date.collectAsStateWithLifecycle()
    val month = YearMonth.parse(monthState)
    val today = LocalDate.now()
    val days = remember(month) { CalendarGrid.days(month) }
    val todayColor = Color(0xFF1557B0)
    Screen {
        SectionHeading("Semester calendar", "Tap a date to view its attendance details.")
        OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { model.shiftMonth(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                    Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    IconButton(onClick = { model.shiftMonth(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month") }
                }
                TextButton(onClick = { model.resetMonth() }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Today") }
                Row(Modifier.fillMaxWidth()) {
                    listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { day ->
                        Text(day, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                days.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        week.forEach { date ->
                            if (date == null) Spacer(Modifier.weight(1f).height(42.dp))
                            else {
                                val isToday = date == today
                                val shape = RoundedCornerShape(9.dp)
                                Box(
                                    Modifier.weight(1f).height(42.dp)
                                        .background(if (isToday) todayColor else MaterialTheme.colorScheme.surfaceVariant, shape)
                                        .clickable { model.selectDate(date) }
                                        .semantics { contentDescription = date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())) + if (isToday) ", today" else ", attendance unknown" },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(date.dayOfMonth.toString(), color = if (isToday) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal)
                                }
                            }
                        }
                    }
                }
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Legend(todayColor, "Today")
                    Legend(MaterialTheme.colorScheme.surfaceVariant, "No data")
                }
            }
        }
        Text("Attendance colours and leave recommendations will appear after timetable and attendance setup. Grey does not mean a confirmed holiday or absence.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    selected?.let { value ->
        val date = LocalDate.parse(value)
        AlertDialog(onDismissRequest = model::dismissDate,
            title = { Text(date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault()))) },
            text = { Text("No attendance records or timetable are configured for this date. No attendance or leave recommendation can be calculated yet.") },
            confirmButton = { TextButton(onClick = model::dismissDate) { Text("Close") } }
        )
    }
}

@Composable private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(12.dp).background(color, RoundedCornerShape(3.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(3.dp)))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun SubjectsScreen(onSettings: () -> Unit) {
    Screen {
        SectionHeading("Your subjects", "Subject-wise attendance is informational. Leave calculations use your overall attendance.")
        EmptyPanel(Icons.AutoMirrored.Filled.List, "No subjects yet", "Subject management will be available with timetable setup in the next phase.", "View settings", onSettings)
    }
}

private data class SettingItem(val name: String, val supporting: String)

@Composable private fun SettingsGroup(title: String, items: List<SettingItem>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            items.forEachIndexed { index, item ->
                ListItem(
                    headlineContent = { Text(item.name) },
                    supportingContent = { Text(item.supporting) },
                    trailingContent = { Text("Planned", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
                if (index != items.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

@Composable private fun SettingsScreen() {
    Screen {
        SectionHeading("Personal preferences", "Foundation preview · settings below are planned, not active yet.")
        SettingsGroup("College and timetable", listOf(
            SettingItem("College location", "Not configured"),
            SettingItem("Weekly timetable and subjects", "No classes added"),
            SettingItem("Semester dates and holidays", "Editable calendar setup")
        ))
        SettingsGroup("Attendance", listOf(
            SettingItem("Attendance target", "Default: 75% overall"),
            SettingItem("GPS attendance", "Off · not implemented yet"),
            SettingItem("Detection radius", "College proximity settings"),
            SettingItem("Manual corrections", "Edit verified or unverified attendance"),
            SettingItem("Import screenshots", "On-device OCR with review")
        ))
        SettingsGroup("Notifications and data", listOf(
            SettingItem("Evening summary", "Default: 8:30 PM local time"),
            SettingItem("GPS verification alerts", "Manual confirmation reminders"),
            SettingItem("Backup, export and delete", "Local data controls")
        ))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column {
                Text("Attendance Assistant · 0.1.0", fontWeight = FontWeight.Medium)
                Text("Local-first foundation. No location permission, analytics or account required at this stage.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
