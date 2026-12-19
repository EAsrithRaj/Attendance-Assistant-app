package com.asrith.attendance

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.asrith.attendance.data.backup.WorkspaceBackup
import com.asrith.attendance.data.demo.DemoDataStore
import com.asrith.attendance.data.repository.AttendanceWorkspace
import com.asrith.attendance.domain.timetable.TimetableImportRepository
import com.asrith.attendance.gps.GpsFailureAlerts
import com.asrith.attendance.gps.GpsRuntime
import com.asrith.attendance.notifications.DailySummaryNotifications
import com.asrith.attendance.notifications.DailySummaryRuntime
import com.asrith.attendance.ui.AttendanceApp
import com.asrith.attendance.ui.AttendanceTheme
import com.asrith.attendance.ui.AttendanceViewModel
import com.asrith.attendance.ui.ManagementViewModel
import java.time.LocalDate
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var reviewDate by mutableStateOf<LocalDate?>(null)
    private var openHome by mutableStateOf(false)
    private var summaryPlanner by mutableStateOf<UUID?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as AttendanceApplication
        if (savedInstanceState == null) readNotification(intent)
        setContent {
            AttendanceTheme {
                val personal by app.workspaces.collectAsStateWithLifecycle()
                val personalModels: WorkspaceModels = viewModel(key = "personal")
                key(personal.files.id) {
                    AttendanceWorkspaceHost(app.demo, personalManagement = workspaceManagement(personal.repositories, personalModels.ownerFor(personal.repositories)),
                        gps = personal.gps, reviewDate = reviewDate,
                        onReviewOpened = { reviewDate = null }, timetableImport = personal.repositories.timetableImport,
                        dailySummary = personal.dailySummary, openHome = openHome, summaryPlanner = summaryPlanner,
                        backup = app.backup, onHomeOpened = {
                            openHome = false
                            summaryPlanner = null
                        })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readNotification(intent)
    }

    private fun readNotification(intent: Intent) {
        summaryPlanner = if (intent.action == DailySummaryNotifications.OPEN_PLANNER) {
            intent.getStringExtra(DailySummaryNotifications.SEMESTER_EXTRA)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        } else null
        openHome = intent.action == DailySummaryNotifications.OPEN_HOME || intent.action == DailySummaryNotifications.OPEN_PLANNER
        reviewDate = intent.getStringExtra(GpsFailureAlerts.DATE_EXTRA)?.let {
            runCatching { LocalDate.parse(it) }.getOrNull()
        }
    }
}

@Composable
internal fun AttendanceWorkspaceHost(
    demo: DemoDataStore,
    personalCalendar: AttendanceViewModel = viewModel(),
    personalManagement: ManagementViewModel = viewModel(factory = ManagementViewModel.Factory),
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
    val state by demo.state.collectAsStateWithLifecycle()
    val workspace = state.workspace
    LaunchedEffect(openHome, reviewDate, workspace) {
        if (workspace != null && (openHome || reviewDate != null && gps != null)) demo.exit()
    }
    val demoModels: WorkspaceModels = viewModel(key = "demo")
    key(workspace) {
        if (workspace == null) {
            SideEffect { demoModels.release() }
            AttendanceApp(personalCalendar, personalManagement, demo = demo, gps = gps,
                reviewDate = reviewDate, onReviewOpened = onReviewOpened, timetableImport = timetableImport,
                dailySummary = dailySummary, openHome = openHome, summaryPlanner = summaryPlanner, onHomeOpened = onHomeOpened,
                backup = backup)
        } else {
            val owner = demoModels.ownerFor(workspace)
            val management = workspaceManagement(workspace, owner)
            val calendar: AttendanceViewModel = viewModel(owner, factory = viewModelFactory {
                initializer { AttendanceViewModel(SavedStateHandle()) }
            })
            AttendanceApp(calendar, management, demo = demo)
        }
    }
}

// Retain the draft across configuration changes, but clear it on demo exit or database replacement.
internal class WorkspaceModels : ViewModel() {
    private var source: AttendanceWorkspace? = null
    private var owner: ViewModelStoreOwner? = null

    fun ownerFor(workspace: AttendanceWorkspace): ViewModelStoreOwner {
        if (source !== workspace) {
            release()
            source = workspace
            owner = object : ViewModelStoreOwner {
                override val viewModelStore = ViewModelStore()
            }
        }
        return checkNotNull(owner)
    }

    fun release() {
        owner?.viewModelStore?.clear()
        owner = null
        source = null
    }

    override fun onCleared() = release()
}

@Composable
private fun workspaceManagement(
    workspace: AttendanceWorkspace,
    owner: ViewModelStoreOwner,
): ManagementViewModel {
    return viewModel(owner, factory = viewModelFactory {
        initializer {
            ManagementViewModel(workspace.subjects, workspace.calendar, workspace.timetable,
                workspace.sessions, workspace.sessions, workspace.summaries, workspace.clock, workspace.intelligence)
        }
    })
}
