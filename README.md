# Attendance Assistant

Attendance Assistant is a local Android app for college timetables and period-level attendance. Home shows confirmed attendance and the overall 75% target. Calendar manages dated classes, holidays and alternate weekdays. Subjects links saved records to corrections. Planner previews future attendance and leave without recording results. Settings contains semester setup, weekly periods, timetable import, GPS verification, notifications, backups and the separate demo workspace.

## Build and test

Open the project in Android Studio or use JDK 17 or 21, Android SDK 35, and the included Gradle 8.7 wrapper. The app supports Android 8.0 (API 26) and later.

```sh
./gradlew :domain:test :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:assembleRelease
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. Release version 1.0.0 uses version code 2. Minification is disabled for this release.

### Release signing

Gradle reads `.release-signing/signing.properties` when present. Set `ATTENDANCE_RELEASE_SIGNING_FILE` to use a properties file outside the workspace. The file supplies `storeFile`, `storeType` (defaults to `PKCS12`), `keyAlias`, `storePassword` and `keyPassword`. A relative keystore path is resolved from the properties file’s directory. Keep the keystore and properties file private and out of Git. Use owner-only access for both files.

```sh
./gradlew --no-daemon --no-configuration-cache :app:assembleRelease
```

With signing configured, the output is `app/build/outputs/apk/release/app-release.apk`. A checkout without a signing file produces `app-release-unsigned.apk`. Back up the keystore securely, keep its credentials separately, and use the same release key for future direct APK updates.

`:domain` owns the pure Kotlin schedule, attendance, forecast, leave and OCR parsing rules. `:app` supplies the Compose UI, Room v3 storage, Android integrations and file backup. Demo data has a separate database and workspace.

## Backup and restore

In your personal workspace, open **Settings → Backup and restore**. Create an encrypted backup with a password and select a destination in Android’s file picker. Store the file and password separately. The app cannot recover a forgotten password.

To restore, pick the file and enter its password. Review the backup date and record counts, then approve **Replace personal data**. Export your current workspace first if you want to keep a copy. Restore validates the full file into a separate database, switches the personal workspace atomically, and refreshes the app. Android permission grants and notification channel settings follow the destination device. See the [backup format and restore behavior](docs/backup-format.md).

## Permissions and limitations

- **Location** is optional. A foreground fix can set or test the college location, and Android background location permission is needed for automatic checks. GPS checks campus proximity. Manual review and corrections remain available. See the [GPS device checks](docs/gps-device-verification.md).
- **Notifications** require permission on Android 13 and later and can be blocked per channel. WorkManager targets the semester-local summary time and can run later due to Android power management. WorkManager adds boot, wake, network-state and foreground-service declarations. The Google transport dependency adds Internet access.
- **Files and camera** use Android’s document picker and delegated camera capture. The app requests neither broad storage nor camera permission. Timetable recognition uses bundled on-device ML Kit. Extraction still needs review, especially for merged cells and unclear images.
- **Planning** uses confirmed attendance and dated classes. Coverage and unresolved results affect confidence. Hypothetical choices remain in the planner session.
