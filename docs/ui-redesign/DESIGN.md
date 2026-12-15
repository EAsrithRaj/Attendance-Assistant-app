# Attendance Assistant UI design baseline

Source inspection at Git revision `51df0e4`. This is a handoff for a future redesign. The current Android UI is the reference for functionality. Read [SCREEN_MAP.md](SCREEN_MAP.md) for destinations and states, [INTERACTIONS.md](INTERACTIONS.md) for behavior, [REDESIGN_CONSTRAINTS.md](REDESIGN_CONSTRAINTS.md) for invariants, and [COMPONENT_INVENTORY.md](COMPONENT_INVENTORY.md) for reusable pieces.

## Material 3 and theme

Kotlin single-activity app with Jetpack Compose, Material 3 (Compose BOM 2024.12.01), Navigation Compose 2.7.7, MVVM, Room 2.7.2, and a pure Kotlin domain module. Minimum API 26. `MainActivity` enables edge-to-edge; `AttendanceApp` applies Scaffold padding to navigation content. A centered top app bar and labeled four-item bottom bar frame the routes. In content, the shared `Screen` uses a centered vertical scroll column. The launch window uses the platform Light NoActionBar style and #F6F8F4 background. Compose follows the system light/dark setting. Source declares no dynamic color, custom font assets, typography override, shape override, or theme picker.

### Explicit color roles

| Material 3 role | Light | Dark |
|---|---|---|
| primary | #176747 | #96D7B2 |
| onPrimary | #FFFFFF | #063923 |
| primaryContainer | #D1F1DE | #22563D |
| onPrimaryContainer | #08291B | #C6F4D7 |
| secondary | #486455 | #B1CDB9 |
| secondaryContainer | #DDEDE1 | #344C3C |
| background | #F6F8F4 | #131B16 |
| surface | #FBFDF9 | #17221B |
| onBackground, onSurface | #17251D | #E1E9E1 |
| surfaceVariant | #E3EAE2 | #303D33 |
| onSurfaceVariant | #48554C | #B9C7BC |
| outline | #78857B | #8C998F |
| outlineVariant | #CBD5CC | #394A3E |

Other roles, including error and tertiary color families, inherit Material 3 defaults. Dated class status chips use primary container for Present, error container for Absent, tertiary container for Unverified, and surface variant for Cancelled and Not marked. Their text distinguishes the states, including ones with shared colors. Planner confidence uses primary for Safe, error for Below target, and on-surface-variant for Conditional and Insufficient data. Calendar marks today with a primary-container fill and uses a primary dot for any saved result. The Home target badge uses primary container; demo mode has a labeled banner rather than a separate theme.

## Typography and layout conventions

| Context | Source convention |
|---|---|
| Home main percentage | `displayLarge`, medium weight, primary color |
| Shared metrics | `headlineSmall` semibold value and `labelMedium` muted label |
| Shared section heading | `titleLarge` semibold and optional muted `bodyMedium` |
| Cards and rows | `titleMedium` for common card titles, `titleSmall` for compact planning rows and projection labels |
| Supporting text | `bodyMedium` or `bodySmall`; unstyled text inherits its Material component context |
| Status labels | `labelLarge` on dated classes and forecast confidence |
| Calendar weekdays | `labelSmall`; today’s date numeral is bold |
| Navigation | Material 3 component typography with a semibold app-bar title |

dp values are local conventions rather than centralized tokens. `Screen` caps width at 680 dp, uses 20 dp horizontal and 16 dp vertical padding, and spaces direct children by 20 dp. Many cards use 16 dp padding with 6–10 dp internal gaps. Empty panels use 24 dp padding, a 36 dp icon and 12 dp gaps. Shared dialog bodies scroll with a 450 dp maximum height and 10 dp gaps. The calendar has 48 dp cell height, seven equal columns, 3 dp horizontal gaps, and 8 dp corner radius. On narrow widths the cells can be less than 48 dp wide. Status chip padding is 8×3 dp; the Home target badge uses a 20 dp corner radius. Most shape, button, touch-target and typography defaults come from Material 3.

Existing primitives include cards, list items, buttons, chips, switches, dropdowns, outlined fields, checkbox acknowledgements, alert dialogs and inline progress. See the [component inventory](COMPONENT_INVENTORY.md) for app-specific wrappers and feature components.

## Evidence and unknowns

Source references are [Theme.kt](../../app/src/main/java/com/asrith/attendance/ui/Theme.kt), [AttendanceApp.kt](../../app/src/main/java/com/asrith/attendance/ui/AttendanceApp.kt), [ManagementComponents.kt](../../app/src/main/java/com/asrith/attendance/ui/ManagementComponents.kt), [styles.xml](../../app/src/main/res/values/styles.xml) and [app/build.gradle.kts](../../app/build.gradle.kts). This is a source audit. Device screenshots, real rendering at large font scales, contrast measurements, and TalkBack traversal were not verified. Default Material token values and OS-rendered dialogs are intentionally left as inherited rather than transcribed.
