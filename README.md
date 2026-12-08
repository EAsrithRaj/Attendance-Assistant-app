# Attendance Assistant — Phase 1

A native, local-first Android attendance utility. This is the project foundation (v0.1.0), not the finished attendance tracker.

## Implemented
- Kotlin, Jetpack Compose, Material 3, light/dark theme, and edge-to-edge layout.
- Home, Calendar, Subjects and Settings navigation.
- Calendar month navigation, today highlight, date details, and a Monday-first month-grid helper.
- SavedStateHandle-backed calendar ViewModel and a pure Kotlin `domain` module.
- Honest empty states: no sample attendance is presented as fact and no recommendations are calculated without data.
- No permissions, network backend, analytics or cloud backup in this phase.

## Build
Open the `AttendanceAssistant` directory in Android Studio, sync Gradle and choose an Android device. Use JDK 17 or 21, Android SDK 35 and the included Gradle 8.7 wrapper.

Alternatively, from the project directory:

```sh
./gradlew :domain:test :app:assembleDebug
```

The standard debug output is `app/build/outputs/apk/debug/app-debug.apk` after a successful Gradle build. This is not included because the Gradle build could not run in the restricted development environment.

## Versions
- AGP 8.6.1 / Gradle 8.7 / Kotlin and Compose compiler 2.0.21
- Compose BOM 2024.12.01 / Navigation Compose 2.7.7 / Activity Compose 1.10.0 / Lifecycle 2.8.7
- Minimum Android API 26; compile and target API 35. API 35 was chosen for compatibility with the available Android Gradle plugin and dependencies; the final app can be upgraded to API 36 after dependency verification.

## Verification performed
- Compiled and ran all 4 domain JUnit tests with the locally cached Kotlin compiler and JUnit 4.13.2: **4 passed**.
- Compiled all four Android Kotlin source files against Android SDK 35 and locally cached AndroidX libraries with Kotlin 2.0.21 and its Compose compiler plugin: **passed**.
- AAPT2 compiled the app resources and linked them against SDK 35 using a temporary manifest with the namespace injected: **passed**. This is not a full dependency resource merge or APK build.
- Attempted `:domain:test :app:assembleDebug` through Gradle 8.7, but the Gradle daemon and in-process build failed when opening a local socket. This is an environment restriction; no Gradle APK or device test is claimed.

## Next phases
Phase 2: Room, subject and timetable CRUD, semester calendar, holidays. Later phases: attendance calculation and records, screenshot OCR, GPS verification, leave recommendation engine, notification scheduling, full integration/device tests.
# AttendanceAssistant
