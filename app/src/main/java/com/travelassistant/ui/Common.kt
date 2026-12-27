package com.travelassistant.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler
import com.travelassistant.core.Origin
import com.travelassistant.core.StartKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun OsmCredit() {
    val uriHandler = LocalUriHandler.current
    TextButton(onClick = { uriHandler.openUri("https://www.openstreetmap.org/copyright") }) {
        Text("© OpenStreetMap contributors")
    }
}

/** Says where a search or route started: GPS, a town, or the home base and why. */
fun originText(origin: Origin, atMs: Long): String {
    val accuracy = origin.accuracyM?.let { ", within ${it.roundToInt()} m" }.orEmpty()
    val start = when (origin.kind) {
        StartKind.GPS -> "From your location (GPS$accuracy)"
        StartKind.APPROXIMATE -> "From your approximate location (not GPS$accuracy)"
        StartKind.TOWN -> "From ${origin.name}"
        StartKind.HOME_NO_PERMISSION -> "From home base ${origin.name}: location permission is not given"
        StartKind.HOME_LOCATION_OFF -> "From home base ${origin.name}: location is off"
        StartKind.HOME_NO_FIX -> "From home base ${origin.name}: no position could be read"
    }
    return "$start · ${SimpleDateFormat("h:mm a", Locale.US).format(Date(atMs))}"
}
