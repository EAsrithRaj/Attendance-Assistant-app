# Verification matrix

The final run passed 62 domain tests and 116 Android host tests. Of the three conditional host skips, both process-recreation checks passed separately and native OCR passed in the 95-test emulator run. All 95 instrumented tests passed.

The Android host suite includes the shared instrumentation sources. The totals for the two runners overlap. The instrumented environment is a dedicated AOSP API 35 emulator with a separate test database. The host uses Robolectric API 34. See [implementation progress](IMPLEMENTATION_PROGRESS.md) for the run history and exact counts.

| Area | Checks performed | Limits |
| --- | --- | --- |
| Attendance | Domain threshold, class end, corrections, cancellation, duplicate write receipts, stale revisions, saved results, post-commit refresh and dated removals. Home, Calendar and subject history navigation use Room fixtures. | Earlier Robolectric runs timed out intermittently. The final host run passed with synchronous fixture queries for the three affected UI test classes. Android still uses asynchronous queries. |
| Timetable | Semester and revision limits, conflicts, saved sessions, changing a holiday, following another weekday and restoring regular classes. Created a missing first subject in setup. | No existing personal database was used. |
| Planner | Rebase after changes to semester dates, premarked overlaps, confidence, incomplete coverage, changing a preview, clearing choices, tab return, state restoration and no attendance writes. | A hypothetical plan remains in memory for the active workspace. It is discarded on full process death. |
| Storage | Populated v1 personal and demo migrations, v2 with GPS data, encrypted round trip, limits, malformed and wrong-password files, validated preview and interrupted activation. Two separate processes checked saved timetable coverage, schedule reversion and demo isolation. | No live personal restore, third-party cloud provider or physical storage exhaustion test. |
| GPS | Location policy, invalid local times, denied permissions, provider unavailable, manually entering a campus, rescheduling, holiday reversal, duplicate claims, late readings, stale jobs and manual corrections. | No Play services location fix, physical movement or hardware reboot. |
| Notifications | Permission denial, settings edits, retry after enqueue failure, replay suppression, actual WorkManager scheduling in Robolectric, simulated boot and time changes. | Physical-device background restrictions and long-duration delivery untested. |
| Import | Parser regressions, image orientation and crops, bundled on-device ML Kit recognition, validation, approval, rollback, draft Back handling and adding a semester during import. | OCR image fixture is synthetic. No live camera capture or checks against an individual university’s timetable. |
| Presentation | Light and dark schemes, 360 × 800 dp and 640 × 900 dp layouts, text scaling to 145%, system keyboard and scrollable form validation. | No physical-device, API 26 runtime, screen-reader session or exhaustive locale testing. |

## Reproduction

Run the wrapper tasks in the README. The three conditional host cases require additional steps. Run the coverage writer and reader separately with the same new empty directory. The reader checks that the process IDs differ.

```sh
export ATTENDANCE_COVERAGE_TEST_DIR="$(mktemp -d)"
./gradlew :app:testDebugUnitTest --tests '*CoverageProcessRecreationTest.writeCoverageInFirstProcess'
./gradlew :app:testDebugUnitTest --tests '*CoverageProcessRecreationTest.readCoverageInNewProcess'
unset ATTENDANCE_COVERAGE_TEST_DIR
```

The third conditional test uses the native on-device recognizer. Run it as part of the Android suite on a test emulator. Replace the serial with the selected emulator’s serial.

```sh
adb -s emulator-5580 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5580 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5580 shell am instrument -w -r com.asrith.attendance.test/androidx.test.runner.AndroidJUnitRunner
```

Check the test runner’s final summary and per-test status codes as well as the shell exit code.
