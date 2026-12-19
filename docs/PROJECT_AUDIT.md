# Attendance Assistant engineering audit

Baseline fbdeeb5 on redesign/full-app-overhaul. Git reported no changes before work. The latest commit already contains the four-tab shell, forecast advice, date preview, backup preview, subject totals, redesign handoff and local skills. Preserve them as the starting point. Earlier design notes describe 51df0e4 and are historical.

## Data flow and invariants

* Kotlin domain resolves recurring periods by effective range and weekday, then overlays saved snapshots and one-off periods by date. A saved occurrence takes precedence even when cancelled. AttendanceCalculator counts ended, valid intervals in semester time. Present divided by Present plus Absent determines confirmed attendance. The exact overall threshold is 3 × absent ≤ present with a nonzero denominator. Unverified, unmarked, cancelled and queued results stay separate.
* The Android module supplies Room v3, v1→v2 GPS and v2→v3 coverage migrations, transaction guards, revision receipts and flow adapters. ManagementViewModel combines the clock and repositories. AttendanceIntelligence resolves forecast snapshots and checks timetable signatures. Plans are hypothetical. Coverage must be confirmed explicitly.
* MainActivity binds a personal workspace or a separate demo graph. Personal activation switches the staged database pointer and runtime dependencies after restore validation. Keep the v1 authenticated envelope and delivery history. Never log file contents, secrets or fixes.
* GPS and summary workers are optional and personal. ML Kit creates a review draft. Only approved changes reach the transactional import repository. Android 26 minimum, SDK 35, Java 17 target. Android test sources also run under Robolectric API 34 with native SQLite.

## Findings by impact

| Priority | Observed path | Impact and verification |
| --- | --- | --- |
| High | Backup export opens a destination before preparing a restorable payload | A failed export may truncate an existing copy. Check format limits and whether the provider is opened. |
| High | Scenario overlap uses explicit choices only. A semester extension can also leave the reviewed horizon behind | Unsafe advice or invalid choice. Exercise premarked overlaps and rebase against changed bounds. |
| High | GPS window calculation and skipped attempt reuse differ from the schedule resolver | Nonexistent local times or reinstated periods can produce incorrect checks. Exercise DST and holiday reversal. |
| High | Draft review and Back take different exit paths | Invalid ranges can appear ready, and leaving the screen can lose corrections. Exercise malformed times and discard. |
| Medium | Workspace host only checks daily-summary flags when leaving demo | A pending GPS alert can open later in the wrong context. Exercise notification entry from demo. |
| Medium | saveDayOverride and removeDayOverride have no UI callers | Holiday, exam and alternate weekday schedules cannot be managed in the app. Test persisted changes and conflict handling. |
| Medium | Month markers query saved rows only. Subject totals have no drill-down | An unsaved weekly period looks like a free day. A student cannot trace totals to the affected date from Subjects. |
| Medium | Planner draft lives in composition and its route depends on Home | Comparing another tab loses choices. Exercise tab changes, stale schedule protection and Back. |
| Medium | OCR token matching discards other text next to a time range | Review may lose a subject in a combined token. Cover parsing and manual corrections. |

See [test matrix](TEST_MATRIX.md) for verification scope and [progress](IMPLEMENTATION_PROGRESS.md) for outcomes.
