# Phase 5 device verification

Install the debug APK on a test device. For an upgrade check, install over a v1 build signed with the same key and verify that the personal timetable, current results, and correction history are still available. Open the demo workspace and confirm that its records remain separate. Android Studio can run `GpsMigrationTest` and `GpsAttemptPersistenceTest` from `app/src/androidTest` on the device. They use isolated fixtures.

| Scenario | Expected result |
| --- | --- |
| Fresh install or v1 upgrade | Both GPS switches are off. Manual attendance works with all location and notification permissions denied. |
| Campus setup and foreground test | Enter coordinates and radius, then try **Use current location**. With precise location enabled, test comfortably inside and outside the radius. A test updates neither attendance nor its audit history. |
| Background checks on Android 10 and 11+ | Grant precise location first, then background location. On Android 11+ select **Allow all the time** in Android settings. Schedule controlled classes in the personal workspace before their windows begin. Use separate classes for review-only and automatic Present. The former remains Unverified until confirmed. |
| Denied permission, location off, and Play services unavailable | A scheduled check with an eligible session records Unverified. Settings explains the unavailable capability and manual attendance remains available. |
| Failure alerts | With the app backgrounded, allow alerts and trigger a failed check. Expect one alert. Open it to review that date. Repeat on another class with permission or the GPS verification channel disabled and check Home and Calendar for the failure. |
| Manual correction or cancellation while a check is due | Save a manual result, cancel, or edit the dated period. GPS keeps the existing result and never applies the original attempt to the replacement. |
| Locked screen, Doze, Xiaomi/POCO battery restrictions, and force stop | Observe actual scheduling delay with the manufacturer's default battery settings. Reopen after the window if execution was blocked. An enrolled, still-eligible expired check becomes Unverified without requesting a location. |
| Reboot and time changes | Reboot before a scheduled window. A pending check may still run inside its original window. An interrupted check fails closed if timing cannot be verified. Change the device timezone and confirm class windows still use the semester timezone. |
| Demo isolation | Enable GPS in the personal workspace and open demo mode. Verify that demo sessions get no GPS attempts or notifications. |

Record the device and OS version, test scenario, scheduled window, observed result, and alert behavior. Location coordinates are unnecessary for sharing test results. WorkManager initial delays are minimum delays, and Android or the device manufacturer may defer background access.
