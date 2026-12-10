# Attendance Assistant backup format

## Version 1 envelope

A backup is a binary `.aabk` file. The header is four ASCII bytes `AABK`, one format-version byte (`0x01`), a 16-byte random salt, and a 12-byte random nonce. The remainder is the AES-256-GCM ciphertext followed by its 16-byte tag. The header is authenticated associated data. The password derives the key with PBKDF2-HMAC-SHA256 and 600,000 iterations. The app keeps the password in memory for the operation and stores neither the password nor the key. The file limit is 16 MiB.

The authenticated UTF-8 JSON object contains `createdAt` (ISO-8601 UTC instant), `schemaVersion`, `tables`, and `settings`. Each table is an array of objects keyed by Room column name, including explicit nulls for absent optional values. Dates use epoch days and class times use minutes after midnight. Timestamps in rows use epoch milliseconds.

- Room v3 carries all eleven personal data tables, including attendance audit revisions, write receipts, GPS attempts, and dated schedule revision stamps.
- Format v1 also accepts Room v1 rows without GPS attempts or schedule revision stamps, and Room v2 rows without schedule revision stamps. Missing newer settings take their safe defaults. Future envelope and schema versions are rejected.
- Settings include the user-approved college centre, radius, GPS switches, timetable coverage and invalidation state, and the daily summary switch and time. Device permission grants, channel preferences, demo data, WorkManager internals, temporary images, and hypothetical planner choices are excluded.

The app uses the system picker. A provider selected by the user can have its own sync behavior. The file contents remain encrypted. Validation caps imports at 100,000 rows and a 3,660-day span per semester.

## Restore behavior

Authentication and payload validation precede activation. The app imports rows in dependency order into a fresh Room v3 database with normal keys, indexes and constraints. It replays attendance revisions and operation receipts against the original audit guards. It validates timetable coverage against the restored dated schedule and revision stamps. Completed GPS evidence is retained, outstanding GPS work is invalidated, and pending GPS alerts are suppressed. Existing device-local daily notification delivery receipts are carried over when switching workspaces.

The preview is tied to the staged workspace. Confirming it atomically changes the active-workspace pointer after the database and settings are persisted. A failure before that change leaves the original workspace selected. Android can terminate the process after activation, and the next launch opens the selected workspace and reconciles work from its restored settings. The first pre-restore database remains private and inactive. Later inactive generated workspaces and abandoned previews are removed on the next process start.

Restore needs space for a second workspace. File-provider write failures can leave an incomplete export, which fails authentication during restore. Retain a separately verified copy of important backups.
