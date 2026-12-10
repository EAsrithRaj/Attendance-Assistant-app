package com.asrith.attendance.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.data.backup.WorkspaceBackup
import com.asrith.attendance.domain.timetable.TimetableImportRepository
import com.asrith.attendance.gps.GpsRuntime
import com.asrith.attendance.notifications.DailySummaryRuntime
import com.asrith.attendance.timetable.TimetableImportScreen
import java.time.LocalDate
import java.util.UUID

private const val TIMETABLE_ROUTE = "timetable"
private const val DATE_DETAILS_ROUTE = "date/{date}"
private const val GPS_ROUTE = "gps-settings"
private const val IMPORT_TIMETABLE_ROUTE = "import-timetable"
private const val FORECAST_ROUTE = "attendance-plan/{semester}"
private const val SUMMARY_ROUTE = "daily-summary-settings"
private const val BACKUP_ROUTE = "workspace-backup"

private enum class Destination(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Home", Icons.Filled.Home),
    Calendar("calendar", "Calendar", Icons.Filled.DateRange),
    Subjects("subjects", "Subjects", Icons.AutoMirrored.Filled.List),
    Settings("settings", "Settings", Icons.Filled.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun AttendanceApp(
    model: AttendanceViewModel = viewModel(),
    management: ManagementViewModel = viewModel(factory = ManagementViewModel.Factory),
    demo: DemoDataStore? = null,
    gps: GpsRuntime? = null,
    reviewDate: LocalDate? = null,
    onReviewOpened: () -> Unit = {},
    timetableImport: TimetableImportRepository? = null,
    dailySummary: DailySummaryRuntime? = null,
    openHome: Boolean = false,
    summaryPlanner: UUID? = null,
    onHomeOpened: () -> Unit = {},
    backup: WorkspaceBackup? = null,
) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val current = when (route) {
        TIMETABLE_ROUTE, GPS_ROUTE, IMPORT_TIMETABLE_ROUTE, SUMMARY_ROUTE, BACKUP_ROUTE -> Destination.Settings
        DATE_DETAILS_ROUTE -> Destination.Calendar
        else -> Destination.entries.firstOrNull { it.route == route } ?: Destination.Home
    }
    fun open(destination: Destination) {
        if (route == destination.route) return
        nav.navigate(destination.route) {
            // The calendar month lives in its ViewModel; reopening a tab returns to its root.
            popUpTo(nav.graph.findStartDestination().id)
            launchSingleTop = true
        }
    }
    fun openTimetable() { nav.navigate(TIMETABLE_ROUTE) { launchSingleTop = true } }
    fun openDate(date: LocalDate) { nav.navigate("date/$date") { launchSingleTop = true } }
    fun openPlan(semester: UUID) { nav.navigate("attendance-plan/$semester") { launchSingleTop = true } }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                CenterAlignedTopAppBar(
                    title = {
                        Text(when {
                            route == TIMETABLE_ROUTE -> "Timetable setup"
                            route == IMPORT_TIMETABLE_ROUTE -> "Import timetable"
                            route == GPS_ROUTE -> "GPS verification"
                            route == DATE_DETAILS_ROUTE -> "Date details"
                            route == FORECAST_ROUTE -> "Attendance plan"
                            route == SUMMARY_ROUTE -> "Daily summary"
                            route == BACKUP_ROUTE -> "Backup and restore"
                            current == Destination.Home -> "Attendance"
                            else -> current.label
                        }, fontWeight = FontWeight.SemiBold)
                    },
                    navigationIcon = {
                        if (route in setOf(TIMETABLE_ROUTE, DATE_DETAILS_ROUTE, GPS_ROUTE, IMPORT_TIMETABLE_ROUTE, FORECAST_ROUTE, SUMMARY_ROUTE, BACKUP_ROUTE)) {
                            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
                if (demo != null) {
                    val state by demo.state.collectAsStateWithLifecycle()
                    if (state.workspace != null) DemoBanner(demo)
                }
            }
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
            composable(Destination.Home.route) { HomeAttendanceScreen(management, ::openTimetable, gps, ::openPlan) }
            composable(Destination.Calendar.route) { CalendarAttendanceScreen(model, management, ::openDate) }
            composable(Destination.Subjects.route) { SubjectsScreen(management) }
            composable(Destination.Settings.route) {
                SettingsScreen(::openTimetable, demo, gps?.let { { nav.navigate(GPS_ROUTE) { launchSingleTop = true } } },
                    timetableImport?.let { { nav.navigate(IMPORT_TIMETABLE_ROUTE) { launchSingleTop = true } } },
                    dailySummary?.let { { nav.navigate(SUMMARY_ROUTE) { launchSingleTop = true } } },
                    backup?.let { { nav.navigate(BACKUP_ROUTE) { launchSingleTop = true } } })
            }
            composable(TIMETABLE_ROUTE) { TimetableScreen(management) }
            if (timetableImport != null) composable(IMPORT_TIMETABLE_ROUTE) {
                TimetableImportScreen(management, timetableImport, onClose = { nav.popBackStack() }, onSaved = {
                    nav.navigate(TIMETABLE_ROUTE) {
                        popUpTo(IMPORT_TIMETABLE_ROUTE) { inclusive = true }
                        launchSingleTop = true
                    }
                })
            }
            if (gps != null) composable(GPS_ROUTE) { GpsSettingsScreen(gps.settings, gps.location, gps.alerts) }
            if (dailySummary != null) composable(SUMMARY_ROUTE) { DailySummarySettingsScreen(dailySummary) }
            if (backup != null) composable(BACKUP_ROUTE) { BackupScreen(backup) }
            if (management.intelligence != null) composable(FORECAST_ROUTE) { screen ->
                val semester = UUID.fromString(requireNotNull(screen.arguments?.getString("semester")))
                AttendancePlanScreen(management, semester, ::openTimetable)
            }
            composable(DATE_DETAILS_ROUTE) { screen ->
                val date = LocalDate.parse(requireNotNull(screen.arguments?.getString("date")))
                DateDetailsScreen(management, date, ::openTimetable, gps)
            }
        }
    }
    LaunchedEffect(reviewDate, gps) {
        if (gps != null && reviewDate != null) {
            openDate(reviewDate)
            onReviewOpened()
        }
    }
    LaunchedEffect(openHome, summaryPlanner) {
        if (openHome) {
            nav.popBackStack(Destination.Home.route, inclusive = false)
            if (summaryPlanner != null && management.intelligence != null) openPlan(summaryPlanner)
            onHomeOpened()
        }
    }
}

@Composable internal fun Screen(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            content = content
        )
    }
}

@Composable internal fun SectionHeading(label: String, supporting: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        supporting?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable internal fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable internal fun EmptyPanel(icon: ImageVector, title: String, description: String, action: String? = null, onAction: (() -> Unit)? = null) {
    OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            if (action != null && onAction != null) OutlinedButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable private fun SettingsScreen(
    onTimetable: () -> Unit, demo: DemoDataStore?, onGps: (() -> Unit)?, onImportTimetable: (() -> Unit)?,
    onDailySummary: (() -> Unit)?,
    onBackup: (() -> Unit)?,
) {
    Screen {
        SectionHeading("Personal preferences")
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Semester and timetable", style = MaterialTheme.typography.titleMedium)
                Text("Set semester dates and assign subjects to weekly periods.")
                Button(onClick = onTimetable) { Text("Open timetable setup") }
                if (onImportTimetable != null) OutlinedButton(onClick = onImportTimetable) { Text("Import timetable") }
            }
        }
        OutlinedCard(Modifier.fillMaxWidth()) {
            ListItem(headlineContent = { Text("Attendance target") }, supportingContent = { Text("75% overall") })
        }
        if (onGps != null) OutlinedButton(onClick = onGps) { Text("GPS verification") }
        if (onDailySummary != null) OutlinedButton(onClick = onDailySummary) { Text("Daily summary notifications") }
        if (onBackup != null) OutlinedButton(onClick = onBackup) { Text("Backup and restore") }
        if (demo != null) DemoSettings(demo)
        Text("Your timetable and attendance are stored on this device.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
