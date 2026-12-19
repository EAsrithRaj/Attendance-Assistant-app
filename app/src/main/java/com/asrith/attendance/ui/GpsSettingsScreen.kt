package com.asrith.attendance.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asrith.attendance.gps.CampusCentre
import com.asrith.attendance.gps.ForegroundLocation
import com.asrith.attendance.gps.GpsFailureAlerts
import com.asrith.attendance.gps.GpsSettings
import com.asrith.attendance.gps.GpsSettingsStore

@Composable
internal fun GpsSettingsScreen(store: GpsSettingsStore, location: ForegroundLocation, alerts: GpsFailureAlerts) {
    val context = LocalContext.current
    val settings by store.state.collectAsStateWithLifecycle()
    var readiness by remember { mutableStateOf(location.readiness()) }
    var notifications by remember { mutableStateOf(alerts.permitted()) }
    val refresh = { readiness = location.readiness(); notifications = alerts.permitted() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    val precise = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    fun openSettings() = context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    var requestingBackground by remember { mutableStateOf(false) }
    var setup by rememberSaveable { mutableStateOf(false) }
    var test by remember { mutableStateOf<String?>(null) }
    val action = rememberSubmission()
    Screen {
        SectionHeading("Campus location", "GPS checks proximity to campus. You can always mark or correct attendance manually.")
        SectionCard {
            Text(settings.centre?.let { "College centre saved · ${settings.radiusMetres} m radius" }
                ?: "No college location saved", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { setup = true }, enabled = !action.saving) { Text("Configure college location") }
        }
        SectionCard {
            Text("Location access", style = MaterialTheme.typography.titleMedium)
            Text("Precise location: ${if (readiness.precise) "Granted" else "Needed"}")
            Text("Background location: ${if (readiness.background) "Available" else "Needed for scheduled checks"}")
            Text("Location services: ${if (readiness.services) "On" else "Off"}")
            if (!readiness.provider) Text("Google Play services location is unavailable. You can use manual attendance.")
            if (!readiness.precise) {
                Button(onClick = { precise.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) {
                    Text("Allow precise location")
                }
                TextButton(onClick = ::openSettings) { Text("Open app permissions") }
            }
            if (readiness.precise && !readiness.background && Build.VERSION.SDK_INT >= 29) {
                TextButton(onClick = { requestingBackground = true }) { Text("Set up background access") }
            }
            if (!readiness.services) TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) { Text("Open location settings") }
        }
        SectionCard {
            SettingsToggle("Automatic verification", "Check near the end of each period, even with the app closed.",
                settings.enabled, !action.saving && (settings.enabled || settings.centre != null && readiness.failure(true) == null)) { enabled ->
                action.save("Could not change automatic verification.", {}) { store.setEnabled(enabled) }
            }
            HorizontalDivider()
            SettingsToggle("Automatically mark Present", "Otherwise, review successful checks manually.",
                settings.autoPresent, settings.enabled && !action.saving) { value ->
                action.save("Could not change automatic marking.", {}) { store.setAutoPresent(value) }
            }
        }
        SectionCard {
            Text(if (notifications) "Failure alerts: On" else "Failure alerts: Off. Review GPS results in Home or Calendar.")
            if (!notifications) {
                if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    TextButton(onClick = { notify.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow failure alerts") }
                }
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }) { Text("Open notification settings") }
            }
        }
        SectionCard {
            val centre = settings.centre
            Button(enabled = centre != null && !action.saving, onClick = {
                test = null
                action.save("Could not run the test.", {}) {
                    val result = location.verify(requireNotNull(centre), settings.radiusMetres)
                    test = listOfNotNull(result.reason?.label ?: "Campus proximity verified",
                        result.distanceMetres?.let { "Distance $it m" }, result.accuracyMetres?.let { "Accuracy ±$it m" }).joinToString(" · ")
                }
            }) { Text(if (action.saving) "Working…" else "Test verification") }
            Text("A test only checks location. It leaves attendance unchanged.", style = MaterialTheme.typography.bodySmall)
            test?.let { Text(it) }
        }
        action.error?.let { ErrorText(it) }
    }
    if (requestingBackground) AlertDialog(
        onDismissRequest = { requestingBackground = false },
        title = { Text("Allow scheduled campus checks?") },
        text = { Text("Attendance Assistant uses one location fix during a scheduled class window, even when the app is closed. Choose Allow all the time in Android settings, or keep marking attendance manually.") },
        confirmButton = { TextButton(onClick = {
            requestingBackground = false
            if (Build.VERSION.SDK_INT == 29) background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else openSettings()
        }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = { requestingBackground = false }) { Text("Not now") } },
    )
    if (setup) CampusEditor(settings, store, location, readiness.failure(false) == null) { setup = false; test = null }
}

@Composable
private fun CampusEditor(
    current: GpsSettings,
    store: GpsSettingsStore,
    location: ForegroundLocation,
    precise: Boolean,
    close: () -> Unit,
) {
    var lat by rememberSaveable { mutableStateOf(current.centre?.latitude?.toString().orEmpty()) }
    var lon by rememberSaveable { mutableStateOf(current.centre?.longitude?.toString().orEmpty()) }
    var radius by rememberSaveable { mutableStateOf(current.radiusMetres.toString()) }
    var accuracy by remember { mutableStateOf<Int?>(null) }
    val submission = rememberSubmission()
    EditorDialog("College location", submission, close, onSave = {
        submission.save("Could not save the college location.", close) {
            val latitude = requireNotNull(lat.trim().toDoubleOrNull()) { "Enter a latitude in decimal degrees." }
            val longitude = requireNotNull(lon.trim().toDoubleOrNull()) { "Enter a longitude in decimal degrees." }
            store.saveCampus(CampusCentre.rounded(latitude, longitude), requireNotNull(radius.trim().toIntOrNull()) { "Enter a radius in metres." })
        }
    }) {
        OutlinedButton(enabled = precise && !submission.saving, onClick = {
            submission.save("Could not obtain current location.", {}) {
                val captured = location.captureCollege()
                lat = captured.centre.latitude.toString()
                lon = captured.centre.longitude.toString()
                accuracy = captured.accuracyMetres
            }
        }) { Text("Use current location") }
        accuracy?.let { Text("Captured centre · accuracy ±$it m") }
        FormField("Latitude", lat, { lat = it; accuracy = null }, !submission.saving)
        FormField("Longitude", lon, { lon = it; accuracy = null }, !submission.saving)
        FormField("Radius (metres)", radius, { radius = it }, !submission.saving)
        Text("Save this centre only when it represents your college. Enter coordinates manually if you’re away from campus.")
    }
}
