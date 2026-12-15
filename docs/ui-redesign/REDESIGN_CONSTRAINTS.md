# Redesign constraints

A visual proposal may change hierarchy, layout, typography and component styling. Preserve the following behavior and keep decision states distinguishable with visible text and accessibility semantics.

## Attendance and audit trail

- The fixed target is 75% overall. Confirmed percentage is Present ÷ (Present + Absent); a zero denominator gives an unavailable result. The target compares integer counts (`present − 3 × absent ≥ 0`), independently of UI rounding. The shared Home/planner display rounds down at one decimal maximum.
- Unverified, ended-unmarked, future and cancelled periods are distinct. Cancelled and unresolved periods are excluded from confirmed totals. A class whose interval has not ended stays out of completed totals even when a result has already been entered. The class cutoff uses semester time and shared session interval resolution.
- Use current records for summaries and preserve original attendance/session and full append-only correction history. Existing revision/operation-ID validation, duplicate checks, expected-revision controls and transactional writes remain in force. Retain explicit confirm and conflict recovery paths.
- Dated edits/cancellation/removal only affect the occurrence. Recurring timetable revisions follow effective dates. Keep past session snapshots and replacement history. Future date restrictions and the separate-class acknowledgement must remain visible at the point of action.

## Forecast and leave planning

- Predictions use actual dated periods from the timetable, overrides and saved classes. Keep actual values separate from hypothetical Present/Miss choices, conservative projections and recovery/budget estimates. Forecasting never writes attendance.
- Selectability is based on class interval and current status. Completed, in-progress, premarked, cancelled or invalid periods cannot become available simply because a row is redrawn.
- Preserve Safe, Conditional, Below target and Insufficient data. A final recovery to target does not erase an interim drop. Unresolved periods, overlaps and incomplete or stale coverage affect confidence.
- Coverage requires explicit review of dates, classes, cancellations and exceptions. Edits can invalidate coverage. Stale scenarios need review/rebase. Never present a hypothetical scenario as a recorded absence or promise safety with missing confirmation.

## Optional personal features

| Feature | Invariants |
|---|---|
| GPS verification | Campus proximity only. Preserve separate opt-ins for automatic verification and auto-mark Present, both initially off. Use a fresh single fix in the existing window, validate permissions and accuracy/freshness, and respect device limits. Failed checks stay Unverified and cannot overwrite protected results. Never persist raw device fixes. Keep the manual correction path available and distinguish a read-only test. |
| Timetable OCR | Bundled on-device timetable extraction only. The work is limited to weekly class schedules. Keep image preview, rotation, manual entry, separate text/structure uncertainty, row corrections, subject matching and explicit approval. Add and replace remain distinct modes. Preserve effective-date comparison, overlap/duplicate validation and all-or-nothing save. Stored sessions and attendance history are retained. |
| Daily notifications | Personal, opt-in, 8:30 PM default in semester time, configurable. WorkManager is inexact. Preserve permission/channel states, stable deduplicated delivery, same-day cutoff and skip of expired prior-day work. Keep counts and conditional leave advice read-only. Test alerts and notification entry points remain distinct. |
| Backup and restore | Android file picker, versioned password-encrypted backup and full pre-activation validation. Preserve schema/date/count preview and explicit destructive confirmation. Keep atomic workspace replacement, coverage revalidation, audit history, runtime rebind, private passwords and error/cancellation handling. Android permissions stay with the device. See [backup format](../backup-format.md). |
| Personal and demo | Keep a clearly labeled separate sample workspace, My data return action, and scoped deletion confirmation. Personal backup, GPS automation, OCR entry and daily summary controls are personal-only. Demo coverage must remain isolated. |

## Handoff guardrails

Use representative fictional values when creating mockups. Keep state labels, disabled reasons, review steps and system permission boundaries visible where they affect decisions. Preserve logical destinations and the four root sections. Test impacted flows against the existing Room v3 guards and the management, planner, import, notification and backup tests before any implementation ships. This package records source behavior; it introduces no schema or behavior specifications beyond it.
