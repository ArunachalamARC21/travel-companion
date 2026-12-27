package com.travelassistant.ui

import androidx.compose.material3.Slider
import androidx.compose.runtime.LaunchedEffect
import com.travelassistant.core.Reach
import com.travelassistant.core.maxRadiusKm
import com.travelassistant.core.driveMinutes
import com.travelassistant.core.outingMinutes
import com.travelassistant.core.needsOvernight
import com.travelassistant.core.breaksOneWay
import com.travelassistant.data.VehicleTime
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import com.travelassistant.core.MyVehicle
import com.travelassistant.core.RideSettings
import com.travelassistant.core.VehicleType
import com.travelassistant.core.current
import com.travelassistant.core.garage

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import com.travelassistant.core.Extras
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.travelassistant.core.RankedBy
import com.travelassistant.core.Suggestion
import com.travelassistant.core.Vehicle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SuggestionsScreen(
    viewModel: SuggestionsViewModel,
    planFrom: PlanFromViewModel,
    ride: RideSettings,
    onRide: RideChange,
    /** Buttons shown inside an opened card. */
    cardActions: @Composable (Suggestion) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val suggest = rememberLocationGate(viewModel::suggest)

    Column(Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier.weight(1f),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { PageTitle("Explore") }
        item { PlanFromBar(planFrom) }
        item {
            val extras by viewModel.extras.collectAsStateWithLifecycle()
            ExtraSwitches(extras, viewModel::chooseExtras)
        }
        item {
            VehicleChoice(ride.garage(), ride.current(state.vehicle).id) { v ->
                onRide { it.copy(vehicleId = v.id) }
                viewModel.chooseVehicle(v.type.routing(ride.roughRoads))
            }
        }
        item {
            val most = maxRadiusKm(state.vehicle)
            val km = ride.radiusKm.coerceIn(LEAST_KM, most)
            // Changing to a vehicle with a lower limit brings the distance back within it.
            LaunchedEffect(km, ride.radiusKm) { if (km != ride.radiusKm) onRide { it.copy(radiusKm = km) } }
            LaunchedEffect(km, ride.hours, ride.roundTrip, ride.minutesPerStop) {
                viewModel.chooseReach(Reach(km, ride.hours, ride.roundTrip, ride.minutesPerStop))
            }
            val minutes = driveMinutes(km, state.vehicle)
            val total = outingMinutes(minutes, Reach(km, ride.hours, ride.roundTrip, ride.minutesPerStop))
            Column {
                NumberField("How many hours do you have?", ride.hours) { hours -> onRide { it.copy(hours = hours) } }
                Text(
                    "Up to ${km.roundToInt()} km · about ${VehicleTime.text(minutes)} one way",
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = km.toFloat(),
                    onValueChange = { value -> onRide { it.copy(radiusKm = (value / 10).roundToInt() * 10.0) } },
                    valueRange = LEAST_KM.toFloat()..most.toFloat(),
                )
                if (breaksOneWay(minutes) > 0) Small("Over 4 hours each way: stop for a break about every 2 hours.")
                if (needsOvernight(total)) Small("At this distance the trip needs an overnight stay.")
                ride.hours?.let { Small("Only places that fit your ${it} h, with the stop and breaks, are suggested.") }
            }
        }
        state.origin?.let { origin ->
            item { Text(originText(origin, state.startedAtMs), style = MaterialTheme.typography.bodySmall) }
        }

        val result = state.result
        val error = state.error
        when {
            state.loading -> item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator()
                    Text("Looking for places and road distances...")
                }
            }
            error != null -> {
                item { Text(error, color = MaterialTheme.colorScheme.error) }
                item { Button(onClick = suggest) { Text("Retry") } }
            }
            result == null -> item {
                Text("Tap Suggest to find viewpoints, beaches, mountains and scenic spots.")
            }
            else -> {
                result.note?.let { note -> item { Text(note, style = MaterialTheme.typography.bodySmall) } }
                if (result.items.isEmpty()) {
                    item { Text("Nothing to suggest from this location.") }
                } else {
                    items(result.items, key = { it.place.id }) { PlaceCard(it, cardActions) }
                    if (result.mustSee.isNotEmpty()) {
                        item { Text("Must not miss", style = MaterialTheme.typography.titleLarge) }
                        items(result.mustSee, key = { "must ${it.place.id}" }) { PlaceCard(it, cardActions) }
                    }
                    if (result.heritage.isNotEmpty()) {
                        item { Text("Heritage", style = MaterialTheme.typography.titleLarge) }
                        items(result.heritage, key = { "heritage ${it.place.id}" }) { PlaceCard(it, cardActions) }
                    }
                    item {
                        Column {
                            Text(
                                when (result.rankedBy) {
                                    RankedBy.GEMINI -> "Ranked by Gemini"
                                    RankedBy.ON_PHONE -> "Ranked on this phone"
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                            OsmCredit()
                        }
                    }
                }
            }
        }
    }
    Button(
        onClick = suggest,
        enabled = !state.loading,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 56.dp),
    ) { Text("Suggest", style = MaterialTheme.typography.titleMedium) }
    }
}

private const val LEAST_KM = 20.0

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)

/** A switch between the user's vehicles. A type on its own is named by the type, otherwise by name. */
@Composable
fun VehicleChoice(vehicles: List<MyVehicle>, selected: String, onSelect: (MyVehicle) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        vehicles.forEachIndexed { index, vehicle ->
            SegmentedButton(
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.onSurface,
                    activeContentColor = MaterialTheme.colorScheme.surface,
                ),
                icon = {},
                selected = vehicle.id == selected,
                onClick = { onSelect(vehicle) },
                shape = SegmentedButtonDefaults.itemShape(index, vehicles.size),
            ) {
                val alone = vehicles.count { it.type == vehicle.type } == 1 && vehicles.size <= 3
                val short = if (vehicle.type == VehicleType.CAR) "Car" else vehicle.type.label
                Text(if (alone) short else vehicle.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun ExtraSwitches(extras: Extras, onChange: (Extras) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceChip("Heritage", extras.heritage) { onChange(extras.copy(heritage = !extras.heritage)) }
        ChoiceChip("Must not miss", extras.mustSee) { onChange(extras.copy(mustSee = !extras.mustSee)) }
    }
}

/** Black when chosen; outlined, so it still looks tappable, when not. */
@Composable
internal fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.onSurface,
            selectedLabelColor = MaterialTheme.colorScheme.surface,
            labelColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface),
    )
}

/** Compact until tapped. */
@Composable
private fun PlaceCard(suggestion: Suggestion, actions: @Composable (Suggestion) -> Unit) {
    val place = suggestion.place
    var open by rememberSaveable(place.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 10.dp).animateContentSize(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        SquareIcon(categoryIcon(suggestion.kind))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(place.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                suggestion.fit?.let {
                    Text("$it%", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            val road = suggestion.road?.km?.let { " · ${it.roundToInt()} km by road" }.orEmpty()
            Text(
                suggestion.kind + String.format(Locale.US, " · %.0f km straight", place.distanceKm) + road,
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                if (open) suggestion.reason else suggestion.reason.substringBefore(". ").removeSuffix(".") + ".",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (open) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (open) {
                if (place.address.isNotBlank()) Text(place.address, style = MaterialTheme.typography.bodySmall)
                actions(suggestion)
            }
        }
        }
        RowDivider()
    }
}
