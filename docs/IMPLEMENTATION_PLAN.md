# Delivery plan

1. Inventory the clean working tree, prior handoff, build inputs, application paths, schema history and tests. Establish wrapper baseline before changing production code.
2. Reproduce failure cases with isolated clocks, Room fixtures and Compose. Fix unsafe projections, export preparation, schedule and device edge cases at their sources. Preserve storage and domain boundaries.
3. Add the missing calendar edit path and subject history via existing repositories. Verify real persisted results and stale data behavior.
4. Refresh the shared Material theme, navigation, layout, forms and feedback. Promote Planner, preserve tab state and keep workspace-specific routes separate.
5. Apply the shared hierarchy to Home, Calendar, date editor, Subjects, Planner, Settings, timetable, GPS, notifications, import, backups and demo. Retain review dialogs and manual fallbacks.
6. Build debug, instrumented and release outputs. Run the domain and Android suites and inspect emulator screenshots where supported. Revisit failures, record limits and review the final diff. See TEST_MATRIX.md and IMPLEMENTATION_PROGRESS.md.
