# Compose component inventory

This catalog covers currently routed composables and their feature-local building blocks. “Reusable” means the component already serves a shared concern or multiple callers. Feature-local composables are implementation references for possible design patterns.

## Shared components

| Component | File | Responsibility |
|---|---|---|
| `AttendanceTheme` | `ui/Theme.kt` | Selects explicit light/dark Material color schemes using system setting. |
| `AttendanceWorkspaceHost`, `workspaceManagement` | `MainActivity.kt` | Bind the right workspace and ViewModels to the navigation graph. |
| `AttendanceApp`, `Screen` | `ui/AttendanceApp.kt` | App shell, top and bottom bars, routing, notification entry; shared centered scrolling content slot. |
| `SectionHeading`, `Metric`, `EmptyPanel` | `ui/AttendanceApp.kt` | Title/support pair, labeled value, and empty message with optional button. |
| `Observe`, `LoadError`, `ErrorText` | `ui/ManagementComponents.kt` | Lifecycle flow load state, retry card and inline error. |
| `ChoiceMenu`, `FormField`, `EditorDialog`, `rememberSubmission` | `ui/ManagementComponents.kt` | Dropdown selector, outlined field, scrollable confirmation/edit dialog and in-flight/error state. |
| `DatedClassCard`, `AttendanceStateLabel` | `ui/DatedClassCard.kt` | Subject/time/room/status card and semantic status chip for Home and date details. |
| `AttendanceActions` | `ui/AttendanceActions.kt` | Quick actions, mark/correct selection and current/proposed attendance review, including cancelled/remove safeguards. |
| `GpsSessionStatus`, `gpsAttemptsForDate` | `ui/GpsSessionStatus.kt` | Per-date personal GPS attempt collection and contextual status in dated cards. |
| `ProjectionLine`, `LeaveConfidenceLabel`, `LeaveAssumptionNotes` | `ui/AttendancePlanScreen.kt`, `ui/LeaveRecommendationUi.kt` | Projected ratio, target verdict, textual confidence, assumptions and interim crossings. |

## Feature-local components

| File | Composables and role |
|---|---|
| `ui/HomeAttendanceScreen.kt` | `HomeAttendanceScreen` assembles dashboard. `AttendanceTotalCard` shows confirmed totals. `TodayClasses` binds reactive dated cards and quick actions. |
| `ui/CalendarAttendanceScreen.kt` | `CalendarAttendanceScreen` owns navigation over months; `CalendarDates` draws the selectable Monday-first grid; `CalendarLegend` pairs marker and label. |
| `ui/DateDetailsScreen.kt` | `DateDetailsScreen` loads the date scope; `DayPeriods` lists scheduled and cancelled occurrences; `DatedPeriodEditor` reviews one-off add or dated replacement. |
| `ui/SubjectsScreen.kt` | `SubjectsScreen` presents the subject list and deactivate review; `SubjectEditor` edits name/code. |
| `ui/AttendanceApp.kt`, `ui/DemoSettings.kt` | `SettingsScreen` provides tool navigation; `DemoSettings` owns generate/open/remove actions; `DemoBanner` identifies demo and provides My data. |
| `ui/TimetableScreen.kt` | `TimetableScreen` chooses semester and manages revisions; `SemesterEditor`, `SemesterPeriods`, `PeriodEditor`, `EndPeriodEditor` manage dated bounds, weekly rows, future changes and end of coverage. |
| `ui/AttendancePlanScreen.kt`, `ui/LeaveRecommendationUi.kt` | `AttendanceForecastCard` and `TomorrowLeavePreview` present Home outlook. `AttendancePlanScreen` loads; `AttendancePlanContent` assembles; `PeriodPlanRow`, `ScenarioCard`, `SemesterOutlook`, `ForecastDateDialog` handle hypothetical choices, outputs and date entry. |
| `ui/GpsSettingsScreen.kt` | `GpsSettingsScreen` presents readiness, permissions, switches and test. `CampusEditor` captures or edits campus location and radius. |
| `ui/DailySummarySettingsScreen.kt` | `DailySummarySettingsScreen` owns enable switch, permission and test controls, and inline time editor modal. |
| `ui/BackupScreen.kt` | `BackupScreen` owns picker/export, unlock and restore preview dialogs; `PasswordField` obscures input and limits length. |
| `timetable/TimetableImportScreen.kt` | `TimetableImportScreen` handles image entry; `TimetableDraftReview` organizes editable rows; `DraftPeriodCard` identifies issues; `EditDraftPeriod` maps assignments and evidence; `ConfirmTimetableImport` presents final comparison via `PeriodChange`. |

## Existing formatting and work helpers

- `attendanceLabel` and `dayLabel` map domain results and localized dates to visible labels. `formattedAttendance` formats projection percentages for display. `parseDate` and `parseTime` underpin text-based date/time input.
- `AttendanceViewModel` owns calendar browsing state; `ManagementViewModel` joins repositories or executes approved edits; `TimetableOcrViewModel` owns image and extraction state. The GPS, daily summary and backup screens receive runtime/store/service dependencies directly.
- Android renders permission requests, camera/document-picker surfaces and notifications. The app configures their entry and data, while OS or provider versions determine their visual layout.
