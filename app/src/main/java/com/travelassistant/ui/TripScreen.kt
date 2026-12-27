package com.travelassistant.ui

import android.content.Context
import android.content.Intent
import com.travelassistant.core.Profile
import com.travelassistant.core.shareText
import java.time.LocalDate

import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import com.travelassistant.core.SavedTrip
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.ui.res.painterResource
import com.travelassistant.R

import com.travelassistant.core.Fuel

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.travelassistant.core.Stop
import com.travelassistant.core.Vehicle
import com.travelassistant.core.mapsLinks

@Composable
fun TripScreen(
    viewModel: TripViewModel,
    planFrom: PlanFromViewModel,
    vehicle: Vehicle,
    fuel: Fuel,
    rideDate: LocalDate,
    profile: Profile,
    onRoutes: (Stop) -> Unit,
) {
    val trip by viewModel.trip.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(canShowPosition(context)) }
    // The switch or the permission may have been changed in the phone's settings.
    LifecycleResumeEffect(Unit) {
        allowed = canShowPosition(context)
        onPauseOrDispose {}
    }
    val askForPosition = rememberLocationGate { _, _ -> allowed = canShowPosition(context) }
    val save = rememberLocationGate { granted, on ->
        allowed = canShowPosition(context)
        viewModel.saveForOffline(granted, on)
    }
    val pickRoads = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val resolver = context.applicationContext.contentResolver
            viewModel.importRoads { resolver.openInputStream(uri) ?: error("Unreadable file") }
        }
    }
    val position = rememberPosition(allowed)
    val saved = trip.mapSaved && state.mapBytes > 0

    val help by viewModel.help.collectAsStateWithLifecycle()
    val all by viewModel.saved.collectAsStateWithLifecycle()
    var helping by rememberSaveable { mutableStateOf(false) }
    if (helping) {
        HelpScreen(viewModel, help, trip, vehicle, fuel, profile) {
            viewModel.closeRoute()
            helping = false
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        if (trip.stops.isNotEmpty()) {
            TripMap(
                savedMap = viewModel.mapPath.takeIf { saved },
                routes = trip.legs.map { it.points }.ifEmpty { listOf(trip.line).filter { it.size > 1 } }
                    .map { MapLine(it, "#2F6A3B") },
                stops = listOfNotNull(trip.from?.let { MapStop(it.point, "Start: ${it.name}") }) +
                    trip.stops.mapIndexed { index, stop -> MapStop(stop.point, "${index + 1} ${stop.name}") },
                position = position,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { PageTitle("Trip") }
            // Stays usable after the trip is edited, since it goes by where the phone is.
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = { helping = true }, modifier = Modifier.weight(1f)) { Text("Need help") }
                    MicButton()
                }
            }
            if (trip.stops.isEmpty()) {
                item { Text("Plan a route and tap Save as trip, or tap Add to trip on a place.") }
            }
            if (trip.stops.isNotEmpty()) {
                item {
                    val from = trip.from
                    Column {
                        Text(
                            "Start: ${from?.name ?: "where you are when you save"}",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (from != null) {
                            TextButton(onClick = viewModel::clearStart) { Text("Start from where I am instead") }
                        }
                    }
                }
            }
            itemsIndexed(trip.stops, key = { _, stop -> stop.name }) { index, stop ->
                var open by rememberSaveable(stop.name) { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text("${index + 1}. ${stop.name}") },
                        supportingContent = trip.legs.getOrNull(index)?.let {
                            { Text("${Math.round(it.km)} km from the previous point") }
                        },
                        trailingContent = { Icon(painterResource(R.drawable.ic_chevron), "Options") },
                        modifier = Modifier.clickable { open = !open },
                    )
                    if (open) {
                        Row {
                            TextButton(onClick = { onRoutes(stop) }) { Text("Routes") }
                            if (index > 0) TextButton(onClick = { viewModel.moveUp(index) }) { Text("Move up") }
                            TextButton(onClick = { viewModel.remove(index) }) { Text("Remove") }
                        }
                    }
                    RowDivider()
                }
            }
            trip.stops.lastOrNull()?.let { last -> item { RideWeather(last.name, last.point, rideDate) } }
            state.helpNote?.let { item { Text(it, style = MaterialTheme.typography.bodySmall) } }
            if (trip.stops.isNotEmpty()) {
                item { TextButton(onClick = viewModel::updateHelp) { Text("Update help places") } }
            }
            if (trip.stops.isNotEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Round trip", Modifier.weight(1f))
                            Switch(checked = trip.roundTrip, onCheckedChange = viewModel::setRoundTrip)
                        }
                        if (trip.roundTrip) {
                            val back = trip.returnStops().map { it.name }
                            Text(
                                "Way back: " + (if (trip.from == null) back + "where you started" else back)
                                    .joinToString(" → "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                item {
                    val name = all.firstOrNull { it.trip.stops == trip.stops }?.name ?: trip.stops.last().name
                    Column {
                        OutlinedButton(onClick = { share(context, shareText(name, trip)) }) { Text("Share trip") }
                        if (trip.from != null) {
                            Text("The shared link includes your start point.", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (trip.from == null) item { PlanFromBar(planFrom) }
                item {
                    val start = trip.from?.point ?: position
                    // Without a start there is nowhere to come back to, so the link goes one way.
                    val round = trip.roundTrip && start != null
                    val links = mapsLinks(
                        start,
                        if (round) start!! else trip.stops.last().point,
                        if (round) (trip.stops + trip.returnStops().filter { it != trip.from }).map { it.point }
                        else trip.stops.dropLast(1).map { it.point },
                        vehicle,
                    )
                    Column {
                        links.forEachIndexed { index, link ->
                            val part = if (links.size > 1) " (part ${index + 1} of ${links.size})" else ""
                            OutlinedButton(onClick = { openInMaps(context, link) }) {
                                Text("Open in Google Maps$part")
                            }
                        }
                        Text(
                            "Google receives the start, stops and destination, and picks its own roads.",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(onClick = save, enabled = state.busy == null) {
                            Text(if (saved) "Save again" else "Save for offline")
                        }
                        if (!allowed) OutlinedButton(onClick = askForPosition) { Text("Show my position") }
                    }
                }
                item {
                    Text(
                        if (saved) "Offline map saved (${megabytes(state.mapBytes)})"
                        else "Map shown from the internet; not saved yet",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (trip.stops.isNotEmpty() && !allowed && hasLocationPermission(context) && isLocationOn(context)) {
                item {
                    Text(
                        "To show your position, allow precise location for this app in the phone's settings.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            state.busy?.let { busy ->
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(busy)
                        val progress = state.progress
                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            state.message?.let { item { Text(it) } }
            if (all.isNotEmpty()) {
                item { Text("Saved trips", style = MaterialTheme.typography.titleMedium) }
                items(all, key = { "saved ${it.id}" }) { entry -> SavedTripItem(entry, viewModel) }
            }
            item {
                Column {
                    Text(
                        if (state.roadBytes > 0) "Offline road file: ${megabytes(state.roadBytes)}"
                        else "Offline road file: not imported, so new routes need a connection",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { pickRoads.launch(arrayOf("*/*")) }, enabled = state.busy == null) {
                        Text("Import road file")
                    }
                    OsmCredit()
                }
            }
        }
    }
}

@Composable
private fun SavedTripItem(entry: SavedTrip, viewModel: TripViewModel) {
    var open by rememberSaveable(entry.id) { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    ListItem(
        headlineContent = { Text(entry.name) },
        supportingContent = { Text(tripDetail(entry)) },
        trailingContent = { Icon(painterResource(R.drawable.ic_chevron), "Options") },
        modifier = Modifier.clickable { open = !open },
    )
    if (open) {
        Row {
            TextButton(onClick = { viewModel.open(entry.id) }) { Text("Open") }
            TextButton(onClick = { renaming = entry.name }) { Text("Rename") }
            TextButton(onClick = { viewModel.delete(entry.id) }) { Text("Delete") }
        }
    }
    RowDivider()
    renaming?.let { name ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename trip") },
            text = { OutlinedTextField(name, { renaming = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { viewModel.rename(entry.id, name); renaming = null }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
}

/** "26 Dec · Coimbatore to Valparai". */
internal fun tripDetail(entry: SavedTrip): String {
    val date = SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(entry.savedAtMs))
    val start = entry.trip.from?.name ?: "where you are"
    val end = entry.trip.stops.lastOrNull()?.name ?: "no stops"
    return "$date · $start to $end" + if (entry.trip.roundTrip) " and back" else ""
}

private fun share(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, "Share trip")) }
}

private fun megabytes(bytes: Long) = "${Math.round(bytes / 100_000.0) / 10.0} MB"
