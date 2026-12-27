package com.travelassistant.ui

import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import com.travelassistant.core.Profile

import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import com.travelassistant.R

import com.travelassistant.core.Fuel

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.travelassistant.core.HelpData
import com.travelassistant.core.HelpKind
import com.travelassistant.core.HelpPlace
import com.travelassistant.core.Trip
import com.travelassistant.core.Vehicle
import com.travelassistant.core.mapsLinks
import com.travelassistant.data.compassWord
import com.travelassistant.data.nearestHelp
import java.text.DateFormat
import java.util.Date

/** The nearest help from where the phone is. Everything here but Google Maps works with no internet. */
@Composable
fun HelpScreen(
    viewModel: TripViewModel,
    help: HelpData,
    trip: Trip,
    vehicle: Vehicle,
    fuel: Fuel,
    profile: Profile,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(canShowPosition(context)) }
    LifecycleResumeEffect(Unit) {
        allowed = canShowPosition(context)
        onPauseOrDispose {}
    }
    val ask = rememberLocationGate { _, _ -> allowed = canShowPosition(context) }
    val position = rememberPosition(allowed)
    val route = viewModel.route
    BackHandler(onBack = onBack)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { TextButton(onClick = onBack) { Text("← Back to the trip") } }
        item { PageTitle("Need help") }
        // These come from the phone, so they are here with no signal and no position.
        item { ContactRow("Emergency (India)", "112") }
        items(profile.contacts) { ContactRow(it.name, it.phone) }
        if (profile.mechanics.isNotEmpty()) item { Text("Your mechanics", style = MaterialTheme.typography.titleMedium) }
        items(profile.mechanics) { ContactRow(it.name, it.phone) }
        if (profile.contacts.isEmpty() || profile.mechanics.isEmpty()) {
            item { AddInProfile("Add emergency contacts and mechanics in Profile") }
        }
        item {
            val when_ = if (help.savedAtMs == 0L) {
                "Nothing is saved yet: go back and tap Update help places."
            } else {
                "From OpenStreetMap, saved ${DateFormat.getDateInstance().format(Date(help.savedAtMs))}."
            }
            Text(
                "$when_ The data may be incomplete or out of date: a place " +
                    "may be closed or missing.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (!allowed) item { Button(onClick = ask) { Text("Turn on my position") } }
        else if (position == null) item { Text("Waiting for GPS. This can take a few minutes under open sky.") }

        route?.let { shown ->
            item {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("To ${shown.name}", style = MaterialTheme.typography.titleMedium)
                        shown.message?.let { Text(it) }
                        shown.option?.let { option ->
                            TripMap(
                                savedMap = viewModel.mapPath.takeIf { trip.mapCovers(option.points) },
                                routes = listOf(MapLine(option.points, "#E8710A")),
                                stops = listOf(MapStop(shown.point, shown.name)),
                                position = position,
                                modifier = Modifier.fillMaxWidth().height(240.dp),
                            )
                            option.steps.forEachIndexed { n, step ->
                                Text("${n + 1}. $step", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        TextButton(onClick = viewModel::closeRoute) { Text("Close") }
                }
            }
        }

        if (position != null) {
            val wanted = if (fuel == Fuel.EV) HelpKind.CHARGING else HelpKind.PETROL
            HelpKind.entries.filter { it == wanted || it == HelpKind.PUNCTURE || it == HelpKind.MECHANIC }.forEach { kind ->
                val title = when {
                    kind != HelpKind.PETROL -> kind.title
                    fuel == Fuel.DIESEL -> "Diesel bunks"
                    fuel == Fuel.CNG -> "CNG stations marked on the map"
                    else -> kind.title
                }
                val places = help.places.filter {
                    kind != HelpKind.PETROL || (fuel != Fuel.CNG || it.cng) && (fuel != Fuel.DIESEL || !it.noDiesel)
                }
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        when (kind) {
                            HelpKind.PETROL -> RoundIcon(R.drawable.ic_fuel, Color(0xFFD9641E))
                            HelpKind.CHARGING -> RoundIcon(R.drawable.ic_bolt, Color(0xFF2F6A3B))
                            HelpKind.PUNCTURE -> RoundIcon(R.drawable.ic_tyre, Color(0xFF37474F))
                            HelpKind.MECHANIC -> RoundIcon(R.drawable.ic_wrench, Color(0xFF1565C0))
                        }
                        Text(title, style = MaterialTheme.typography.titleMedium)
                    }
                }
                val near = nearestHelp(places, position, kind)
                if (near.isEmpty()) item { Text("None saved.") }
                near.forEach { (place, km) ->
                    item {
                        HelpRow(
                            place,
                            "${Math.round(km * 10) / 10.0} km ${compassWord(position, place.point)} in a straight line",
                            onDirections = { viewModel.directions(position, place, vehicle) },
                            onMaps = {
                                openInMaps(context, mapsLinks(position, place.point, emptyList(), vehicle).first())
                            },
                        )
                    }
                }
            }
        }
        item { OsmCredit() }
    }
}

@Composable
private fun ContactRow(name: String, phone: String) {
    val context = LocalContext.current
    Column {
        ListItem(
            headlineContent = { Text(name) },
            supportingContent = { Text(phone) },
            trailingContent = { OutlinedButton(onClick = { dial(context, phone) }) { Text("Call") } },
        )
        RowDivider()
    }
}

@Composable
private fun HelpRow(place: HelpPlace, where: String, onDirections: () -> Unit, onMaps: () -> Unit) {
    val context = LocalContext.current
    Column {
        Text(place.name, style = MaterialTheme.typography.bodyLarge)
        Text("${place.detail} · $where", style = MaterialTheme.typography.bodySmall)
        place.phone?.let { phone ->
            Button(onClick = { dial(context, phone) }) { Text("Call $phone") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onDirections) { Text("Directions") }
            OutlinedButton(onClick = onMaps) { Text("Google Maps") }
        }
        RowDivider()
    }
}

/** Opens the phone's dialler with the number filled in. No permission or internet is needed. */
private fun dial(context: Context, phone: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}"))) }
        .onFailure { Toast.makeText(context, "No phone app. The number is $phone.", Toast.LENGTH_LONG).show() }
}
