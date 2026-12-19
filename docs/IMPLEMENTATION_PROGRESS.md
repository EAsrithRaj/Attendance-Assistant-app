# Implementation progress

## Baseline and repairs

- Reviewed the clean fbdeeb5 baseline and prior design work. See [engineering audit](PROJECT_AUDIT.md), [UX audit](UX_AUDIT.md) and [plan](IMPLEMENTATION_PLAN.md).
- Ran the baseline in an isolated checkout after the working build cache referenced an old directory. Debug, Android test and unsigned release assemblies succeeded. Domain passed 56 tests. The host Android suite ran 95 cases with 91 passes, three conditional skips and one timeout after a dated removal in AttendanceManagementUiTest. Later focused reruns passed. The baseline timeout’s cause was not established.
- Reproduced regression cases before implementation. Corrected planning horizons and overlaps, DST handling, semester length validation and timetable parsing. The expanded domain suite passed 62 tests.
- Protected superseded sessions, delayed opening backup destinations until preparation succeeds, checked restore limits on export, and fixed GPS reactivation and retrying summary settings. Added draft validation and discard protection. The targeted Android batch passed 46 tests.
- Promoted Planner to a tab, retained workspace-specific scenarios across tabs and added subject history. Calendar now shows weekly occurrences and supports date overrides with saved-session guards. Six calendar and management checks and eleven navigation and planning checks passed in their respective batches.
- Updated Home totals, target, quick actions and next class. The first combined build stopped during resource merging on a missing generated locale file. A retry with two workers produced both debug APKs. A Home-to-Planner timeout passed on rerun.

## Integration and visual review

- Installed an intermediate debug APK on the isolated API 35 emulator. Inspected the five tabs, settings, GPS, notifications, backup, import and discard confirmation in light mode. Moved Open day to the top of the preview and shortened the next-class date.
- Three failing cases reproduced losing a plan on state restoration, needing to leave the timetable to add a first subject, and having no link to the first missing result. All three passed after scoped model retention, the inline subject editor and a domain-resolved review date. One management test timed out with the corrected class status and an old overall value in the same semantics tree.
- The import walkthrough also exposed a dead end without a semester. Reproduced in a navigation test. Added semester setup inside the draft, simplified Settings, grouped weekly revisions by weekday and updated shared menus, error feedback and forms.
- The revised settings and import batch passed all 34 cases. The next regression isolated a class ending while the confirmation dialog was open. The old clock cutoff delayed the new total. Refreshing at commit fixed that test. A separate dated edit timed out with a stale period row in the 35-case run.
- On 17 December the synced project folder contained duplicate generated results from different runs. The verification build uses the working tree, a temporary Gradle project cache and a separate output directory. Source files, Room schema and signing configuration remain in place.
- The first instrumented pass reported 94 successes including OCR, migrations, backup and UI tests. A new test that delayed the live attendance update confirmed that Room had saved the correction while the date still showed its old state. Dated queries and totals now refresh after each successful local commit. The focused navigation, management and planning batch passed after this change.
- Separate coverage writer and reader runs passed with different process IDs. The reader confirmed that stale personal advice was invalidated and demo coverage was isolated.
- Reviewed Home, calendar preview, date details and day type, Subjects and records, Planner choices and projections, weekly setup, GPS, summaries, encrypted backup, import and demo switching. Tested light and dark layouts, 145% text and a 640 dp rail. The small-screen keyboard originally hid Save and Cancel. Applying system insets to shared editing dialogs kept both visible with the keyboard open at normal and enlarged text. Scrolled to the last field and checked a validation error on the emulator.
- Two later host runs had different timeouts, first awaiting subject names and then the next-class link. The same paths passed on Android. Subsequent checks separated the Gradle suites, assemblies and lint to reduce contention. The precise cause of the intermittent Robolectric timeouts is unknown.
- Android lint flagged an unobserved settings read and a location call that could lose permission after the readiness check. Passed the observed campus settings into the editor and handled both synchronous permission errors and asynchronous provider failures. Guarded the notification permission prompt by Android version.

- A separate host-only run still timed out in the long correction flow. The three Compose test classes now use a direct query executor for their in-memory fixture under Robolectric. This removes a scheduling dependency between the paused test UI and the query pool. Android instrumentation and repository concurrency tests keep the usual dispatch. No assertions or timeouts were loosened. The focused rerun and the full host suite both passed.

## Final verification

| Check | Outcome |
| --- | --- |
| Kotlin domain | 62 passed, zero failed or skipped |
| Android host | 119 discovered, 116 passed, zero failures, three conditional skips |
| Process recreation | Writer and reader passed in separate Gradle invocations with a shared new test directory |
| Instrumentation | All 95 tests passed on the API 35 emulator, including the native ML Kit case. The host and instrumentation suites overlap |
| Installation | Both the debug APK and test APK installed successfully. Their SHA-256 values matched those of the installed packages. A cold launch succeeded |
| Assembly and signatures | Debug, Android test and release built. Android SDK apksigner verified each APK |
| Android lint | Zero errors. Three warnings for target API 35, framework ExifInterface and the legacy Android backup flag |

The APKs are in `app/build/outputs/apk/`. The debug APK is `debug/app-debug.apk`. Its SHA-256 digest is `217790f436d65a2cdbd472c4b36cf6a09b82b392e0db2960d2fcfb5cb8f975bd`.

On 18 December the final installed build was visually checked again on the 360 dp and 640 dp layouts. The emulator was the only installation target. No personal phone was changed. The [test matrix](TEST_MATRIX.md) describes device and integration limits. The release APK was assembled and signature-checked only.

The local review artifacts under `app/build/outputs/review/` are `AttendanceAssistant.html` with 23 screenshots from the review builds and `TestResults.csv` with per-runner results. These generated artifacts and APKs are outside Git and may be removed by a clean build.

## Engineering and design notes

The existing domain and Android boundaries remain intact. Room stays at version 3 and retains both migration paths. Manual marking still requires confirmation. The denominator remains confirmed present plus absent after the class ends, with an overall target of 75%. New semesters use the same maximum span as the existing restore validator. Export prepares and encrypts the payload before opening the destination. A file provider can still fail during the actual write.

Planner is a primary destination because students can explore different dates, change choices and review coverage independently of a Home recommendation. The existing Home and summary links remain. An activity-scoped store retains each workspace’s draft across configuration changes and releases it on demo exit or database replacement. A hypothetical choice never creates an attendance result.

The five destinations use a bottom bar on compact displays and a rail when width and height permit. A shared light and dark palette, typography, spacing, status labels, form fields, dialogs, toggles and wrapping actions support the main screens, timetable setup, day details, subject history, settings and secondary tools. Demo data retains its own database and a visible exit control.

The three project skills were present and checked for a matching name, a description and a nonempty instruction body. Their project-relative paths are `.agents/skills/systematic-debugging/SKILL.md`, `.agents/skills/test-driven-development/SKILL.md` and `.agents/skills/verification-before-completion/SKILL.md`.

## File inventory

Paths are relative to the project root. Build artifacts and local caches are excluded.

### Modified (48)

- `README.md`
- `app/src/androidTest/java/com/asrith/attendance/data/AttendanceManagementUiTest.kt`
- `app/src/androidTest/java/com/asrith/attendance/data/AttendancePersistenceTest.kt`
- `app/src/androidTest/java/com/asrith/attendance/data/AttendancePlanUiTest.kt`
- `app/src/androidTest/java/com/asrith/attendance/data/GpsAttemptPersistenceTest.kt`
- `app/src/androidTest/java/com/asrith/attendance/data/PersistenceFixture.kt`
- `app/src/androidTest/java/com/asrith/attendance/data/TimetableImportUiTest.kt`
- `app/src/androidTest/java/com/asrith/attendance/data/WorkspaceBackupTest.kt`
- `app/src/main/java/com/asrith/attendance/MainActivity.kt`
- `app/src/main/java/com/asrith/attendance/data/backup/BackupFormat.kt`
- `app/src/main/java/com/asrith/attendance/data/backup/BackupRows.kt`
- `app/src/main/java/com/asrith/attendance/data/backup/WorkspaceBackup.kt`
- `app/src/main/java/com/asrith/attendance/data/repository/RoomSessionAttendanceRepository.kt`
- `app/src/main/java/com/asrith/attendance/gps/ForegroundLocation.kt`
- `app/src/main/java/com/asrith/attendance/gps/GpsAttempts.kt`
- `app/src/main/java/com/asrith/attendance/notifications/DailySummaryRuntime.kt`
- `app/src/main/java/com/asrith/attendance/timetable/TimetableImportScreen.kt`
- `app/src/main/java/com/asrith/attendance/timetable/TimetableReviewDraft.kt`
- `app/src/main/java/com/asrith/attendance/ui/AttendanceActions.kt`
- `app/src/main/java/com/asrith/attendance/ui/AttendanceApp.kt`
- `app/src/main/java/com/asrith/attendance/ui/AttendanceDesignComponents.kt`
- `app/src/main/java/com/asrith/attendance/ui/AttendancePlanScreen.kt`
- `app/src/main/java/com/asrith/attendance/ui/BackupScreen.kt`
- `app/src/main/java/com/asrith/attendance/ui/CalendarAttendanceScreen.kt`
- `app/src/main/java/com/asrith/attendance/ui/DailySummarySettingsScreen.kt`
- `app/src/main/java/com/asrith/attendance/ui/DateDetailsScreen.kt`
- `app/src/main/java/com/asrith/attendance/ui/DatedClassCard.kt`
- `app/src/main/java/com/asrith/attendance/ui/DemoSettings.kt`
- `app/src/main/java/com/asrith/attendance/ui/GpsSettingsScreen.kt`
- `app/src/main/java/com/asrith/attendance/ui/HomeAttendanceScreen.kt`
- `app/src/main/java/com/asrith/attendance/ui/HomeRecommendationCard.kt`
- `app/src/main/java/com/asrith/attendance/ui/ManagementComponents.kt`
- `app/src/main/java/com/asrith/attendance/ui/ManagementViewModel.kt`
- `app/src/main/java/com/asrith/attendance/ui/SettingsScreen.kt`
- `app/src/main/java/com/asrith/attendance/ui/SubjectsScreen.kt`
- `app/src/main/java/com/asrith/attendance/ui/Theme.kt`
- `app/src/main/java/com/asrith/attendance/ui/TimetableScreen.kt`
- `app/src/main/res/values/styles.xml`
- `app/src/test/java/com/asrith/attendance/notifications/DailySummaryRuntimeTest.kt`
- `domain/src/main/kotlin/com/asrith/attendance/domain/attendance/AttendanceForecast.kt`
- `domain/src/main/kotlin/com/asrith/attendance/domain/attendance/GpsVerificationPolicy.kt`
- `domain/src/main/kotlin/com/asrith/attendance/domain/scheduling/ScheduleRules.kt`
- `domain/src/main/kotlin/com/asrith/attendance/domain/timetable/TimetableParser.kt`
- `domain/src/test/kotlin/com/asrith/attendance/domain/attendance/AttendanceForecastTest.kt`
- `domain/src/test/kotlin/com/asrith/attendance/domain/attendance/GpsVerificationPolicyTest.kt`
- `domain/src/test/kotlin/com/asrith/attendance/domain/attendance/LeavePlannerTest.kt`
- `domain/src/test/kotlin/com/asrith/attendance/domain/scheduling/ScheduleRulesTest.kt`
- `domain/src/test/kotlin/com/asrith/attendance/domain/scheduling/TimetableParserTest.kt`

### Created (8)

- `app/src/androidTest/java/com/asrith/attendance/data/WorkspaceNavigationTest.kt`
- `app/src/main/res/values-night/styles.xml`
- `app/src/test/java/com/asrith/attendance/ui/DeviceSettingsUiTest.kt`
- `docs/IMPLEMENTATION_PLAN.md`
- `docs/IMPLEMENTATION_PROGRESS.md`
- `docs/PROJECT_AUDIT.md`
- `docs/TEST_MATRIX.md`
- `docs/UX_AUDIT.md`

### Removed (0)

None.
