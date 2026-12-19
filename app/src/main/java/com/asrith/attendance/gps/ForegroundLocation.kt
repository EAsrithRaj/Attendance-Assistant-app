package com.asrith.attendance.gps

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationManagerCompat
import com.asrith.attendance.domain.attendance.GpsMeasurement
import com.asrith.attendance.domain.attendance.GpsReason
import com.asrith.attendance.domain.attendance.GpsVerdict
import com.asrith.attendance.domain.attendance.GpsVerificationPolicy
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal data class GpsReadiness(val precise: Boolean, val background: Boolean, val services: Boolean, val provider: Boolean) {
    fun failure(needsBackground: Boolean): GpsReason? = when {
        !precise || needsBackground && !background -> GpsReason.PERMISSION
        !services -> GpsReason.SERVICES_DISABLED
        !provider -> GpsReason.PROVIDER_UNAVAILABLE
        else -> null
    }
}

internal data class CollegeCapture(val centre: CampusCentre, val accuracyMetres: Int)

internal class ForegroundLocation(private val context: Context) {
    fun readiness(): GpsReadiness {
        fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        return GpsReadiness(
            precise = granted(Manifest.permission.ACCESS_FINE_LOCATION),
            background = Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            services = context.getSystemService(LocationManager::class.java)?.let(LocationManagerCompat::isLocationEnabled) == true,
            provider = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS,
        )
    }

    suspend fun captureCollege(): CollegeCapture {
        readiness().failure(false)?.let { throw IllegalArgumentException(it.label) }
        val fix = try {
            request { GpsVerificationPolicy.MAX_REQUEST_MILLIS }
        } catch (_: SecurityException) {
            throw IllegalArgumentException(GpsReason.PERMISSION.label)
        } ?: throw IllegalArgumentException(GpsReason.NO_FIX.label)
        val age = (SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos) / 1_000_000
        require(!LocationCompat.isMock(fix) && age in 0..GpsVerificationPolicy.MAX_AGE_MILLIS &&
            fix.hasAccuracy() && fix.accuracy > 0 && fix.accuracy <= GpsVerificationPolicy.MAX_ACCURACY_METRES) {
            "Could not get a fresh, accurate college location. Try again or enter coordinates."
        }
        return CollegeCapture(CampusCentre.rounded(fix.latitude, fix.longitude), kotlin.math.round(fix.accuracy).toInt())
    }

    suspend fun verify(
        centre: CampusCentre,
        radiusMetres: Int,
        background: Boolean = false,
        minimumFixElapsedNanos: Long = 0,
        remainingMillis: () -> Long = { GpsVerificationPolicy.MAX_REQUEST_MILLIS },
    ): GpsVerdict {
        if (remainingMillis() <= 0) return GpsVerdict(GpsReason.MISSED_WINDOW)
        readiness().failure(background)?.let { return GpsVerdict(it) }
        val fix = try { request(remainingMillis) } catch (_: SecurityException) { return GpsVerdict(GpsReason.PERMISSION) }
        if (remainingMillis() <= 0) return GpsVerdict(GpsReason.MISSED_WINDOW)
        readiness().failure(background)?.let { return GpsVerdict(it) }
        fix ?: return GpsVerdict(GpsReason.NO_FIX)
        val elapsed = SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos
        if (fix.elapsedRealtimeNanos < minimumFixElapsedNanos || elapsed < 0) return GpsVerdict(GpsReason.STALE_FIX)
        val distance = FloatArray(1)
        Location.distanceBetween(centre.latitude, centre.longitude, fix.latitude, fix.longitude, distance)
        return GpsVerificationPolicy.evaluate(radiusMetres, GpsMeasurement(
            distance[0].toDouble(), fix.accuracy.takeIf { fix.hasAccuracy() }?.toDouble(),
            elapsed / 1_000_000, LocationCompat.isMock(fix),
        ))
    }

    // Device coordinates stay in this adapter. No Location object crosses the persistence boundary.
    private suspend fun request(remainingMillis: () -> Long): Location? {
        val client = LocationServices.getFusedLocationProviderClient(context)
        val wait = minOf(remainingMillis(), GpsVerificationPolicy.MAX_REQUEST_MILLIS)
        if (wait <= 0) return null
        return withTimeoutOrNull(wait) {
            suspendCancellableCoroutine { continuation ->
                val duration = minOf(wait, remainingMillis())
                if (duration <= 0) {
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                val cancellation = CancellationTokenSource()
                continuation.invokeOnCancellation { cancellation.cancel() }
                val request = CurrentLocationRequest.Builder().setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                    .setMaxUpdateAgeMillis(0).setDurationMillis(duration).build()
                if (!continuation.isActive || remainingMillis() <= 0) {
                    if (continuation.isActive) continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                // Permission can change between the initial readiness check and the provider call.
                try {
                    client.getCurrentLocation(request, cancellation.token).addOnCompleteListener { task ->
                        if (!continuation.isActive) return@addOnCompleteListener
                        val failure = task.exception
                        if (failure is SecurityException) continuation.resumeWithException(failure)
                        else continuation.resume(if (task.isSuccessful) task.result else null)
                    }
                } catch (denied: SecurityException) {
                    continuation.resumeWithException(denied)
                }
            }
        }
    }
}
