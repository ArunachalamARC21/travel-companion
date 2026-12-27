package com.travelassistant.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.travelassistant.core.Fix
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.LocationProvider
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.tasks.await

/** Just under the worker limit, so the request ends by itself first. */
private const val FIX_WAIT_MS = 14_000L

/** One-off foreground location fix. Never asks for permission itself. */
class FusedLocationProvider(context: Context) : LocationProvider {

    private val appContext = context.applicationContext
    private val client = LocationServices.getFusedLocationProviderClient(appContext)

    @SuppressLint("MissingPermission")
    @OptIn(ExperimentalCoroutinesApi::class)
    override suspend fun current(): Fix? {
        if (!hasPermission()) return null
        return try {
            // The manager limits how long this may take; cancelling it cancels the request.
            val cancellation = CancellationTokenSource()
            // High accuracy uses GPS, and a maximum age of zero refuses any earlier reading.
            val request = CurrentLocationRequest.Builder()
                .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                .setMaxUpdateAgeMillis(0)
                .setDurationMillis(FIX_WAIT_MS)
                .build()
            client.getCurrentLocation(request, cancellation.token)
                .await(cancellation)
                ?.let { Fix(GeoPoint(it.latitude, it.longitude), if (it.hasAccuracy()) it.accuracy else null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun hasPermission(): Boolean =
        granted(Manifest.permission.ACCESS_COARSE_LOCATION) ||
            granted(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun granted(permission: String): Boolean =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
