package com.travelassistant.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority

private val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_COARSE_LOCATION,
    Manifest.permission.ACCESS_FINE_LOCATION,
)

fun hasLocationPermission(context: Context): Boolean =
    LOCATION_PERMISSIONS.any {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

fun isLocationOn(context: Context): Boolean =
    LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

/**
 * Returns an action that asks for permission if needed, then asks to turn location on if it is off,
 * then calls [onAnswer] with what the user allowed. It asks again on every use.
 */
@Composable
fun rememberLocationGate(onAnswer: (permissionGranted: Boolean, locationOn: Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val answer by rememberUpdatedState(onAnswer)

    val turnOn = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result -> answer(true, result.resultCode == Activity.RESULT_OK || isLocationOn(context)) }

    fun checkSwitch() {
        if (isLocationOn(context)) {
            answer(true, true)
            return
        }
        val request = LocationSettingsRequest.Builder()
            .addLocationRequest(LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000).build())
            .setAlwaysShow(true)
            .build()
        LocationServices.getSettingsClient(context).checkLocationSettings(request)
            .addOnSuccessListener { answer(true, true) }
            .addOnFailureListener { failure ->
                if (failure is ResolvableApiException) {
                    turnOn.launch(IntentSenderRequest.Builder(failure.resolution).build())
                } else {
                    // No system prompt on this phone, so open the settings page instead.
                    runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                    answer(true, false)
                }
            }
    }

    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results -> if (results.values.any { it }) checkSwitch() else answer(false, false) }

    return {
        if (hasLocationPermission(context)) checkSwitch() else permission.launch(LOCATION_PERMISSIONS)
    }
}
