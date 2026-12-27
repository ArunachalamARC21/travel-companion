package com.travelassistant.ui

import com.travelassistant.data.mealStops
import com.travelassistant.data.mustVisit
import com.travelassistant.data.nightBan
import com.travelassistant.data.nightBanWarning
import com.travelassistant.data.usesDhimbam
import androidx.compose.runtime.LaunchedEffect

import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.compose.ui.unit.Dp

import androidx.compose.ui.text.style.TextOverflow

import androidx.compose.ui.layout.layout

import com.travelassistant.R
import com.travelassistant.core.Warning
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.platform.LocalContext
import com.travelassistant.core.famousSearchLink
import com.travelassistant.core.mapsLinks
import com.travelassistant.core.VehicleType
import com.travelassistant.core.current
import com.travelassistant.core.garage
import com.travelassistant.core.seatWarning
import kotlin.math.abs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.runtime.remember
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.travelassistant.core.RideSettings
import com.travelassistant.core.RouteOption
import com.travelassistant.data.PlannedStop
import com.travelassistant.data.Ride
import com.travelassistant.data.sunTimes
import com.travelassistant.data.closedDay
import com.travelassistant.data.kmAlong
import com.travelassistant.data.listedWarnings
import com.travelassistant.data.mapWarnings
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.ZoneId
import com.travelassistant.core.RouteStop
import com.travelassistant.core.TownKnown
import com.travelassistant.data.FAMOUS_CHECKED_ON
import androidx.compose.ui.platform.LocalUriHandler
import com.travelassistant.data.VehicleTime
import kotlin.math.roundToInt

/** Start, ticked stops, destination, the road to draw, and the roads to look for help along. */
internal typealias SaveTrip = (Stop, List<Stop>, Stop, List<GeoPoint>, List<List<GeoPoint>>) -> Unit

/** The home screen: from, to, and the roads between. */
@Composable
internal fun RoutesScreen(
    viewModel: RoutesViewModel,
    planFrom: PlanFromViewModel,
    /** Names of places already in the trip. */
    inTrip: Set<String>,
    /** Saves the start, the ticked stops in road order, the destination and the road shown. */
    onSaveTrip: SaveTrip,
    /** Drawn above the route cards once routes are known. */
    map: @Composable (RoutesUiState) -> Unit,
    savedTrips: List<SavedTripRow> = emptyList(),
    name: String = "",
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val extras by viewModel.extras.collectAsStateWithLifecycle()
    val ride by viewModel.ride.collectAsStateWithLifecycle()
    val usualSpots by viewModel.usualSpots.collectAsStateWithLifecycle()
    val find = rememberLocationGate(viewModel::find)
    var asking by rememberSaveable { mutableStateOf(false) }
    val destination = state.destination

    if (asking) {
        RideQuestions(ride, viewModel::updateRide, onDismiss = { asking = false }) {
            asking = false
            find()
        }
    }

    var section by rememberSaveable { mutableStateOf(0) }
    var steps by rememberSaveable { mutableStateOf(false) }

    // Adding a place puts new lines above the list of places. The tapped row is held where it was.
    val list = rememberLazyListState()
    var held by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    fun hold(name: String) {
        held = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "place $name" }?.let { it.index to it.offset }
    }
    LaunchedEffect(state.ticked, state.recalculating, state.drive, state.ruleElements) {
        held?.let { (index, offset) -> list.scrollToItem(index, -offset) }
    }
    // Once the user scrolls, the row is theirs to move.
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) held = null }

    var editing by rememberSaveable { mutableStateOf(false) }
    if (state.plan == null) editing = false
    val collapsed = state.plan != null && destination != null && !editing

    Column(Modifier.fillMaxSize()) {
    LazyColumn(
        state = list,
        modifier = Modifier.weight(1f),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (collapsed) item { SearchLine(state, ride.current(state.vehicle).name) { editing = true } }
        if (!collapsed) {
        item { StartHeader(name) }
        item {
            FromToBlock(
                from = {
                    PlanFromBar(planFrom, onChanged = viewModel::clear) { label, open ->
                        PlaceField(R.drawable.ic_target, label, onClick = open)
                    }
                },
                to = { ToBar(viewModel, destination) },
            )
        }
        val mine = ride.current(state.vehicle)
        item {
            VehicleChoice(ride.garage(), mine.id) { v ->
                viewModel.updateRide { it.copy(vehicleId = v.id) }
                viewModel.chooseVehicle(v.type.routing(ride.roughRoads))
            }
        }
        if (mine.type == VehicleType.FOURBY4) {
            item {
                ChoiceChip("Rough roads", ride.roughRoads) {
                    viewModel.updateRide { it.copy(roughRoads = !ride.roughRoads) }
                    viewModel.chooseVehicle(mine.type.routing(!ride.roughRoads))
                }
            }
        }
        item { ExtraSwitches(extras, viewModel::chooseExtras) }
        state.origin?.let { origin ->
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(originText(origin, state.startedAtMs), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { asking = true }, enabled = !state.loading) { Text("Find again") }
                    if (state.plan != null) TextButton(onClick = { editing = false }) { Text("Done") }
                }
            }
        }
        }
        seatWarning(ride.current(state.vehicle), ride.people)?.let {
            item { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        if (state.loading) {
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Text("Comparing roads and looking for stops...")
                }
            }
        }
        state.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        val plan = state.plan
        if (plan == null && !state.loading) {
            if (usualSpots.isNotEmpty()) item { UsualSpots(usualSpots, viewModel::openSpot) }
            else item { AddInProfile("Add your usual spots in Profile") }
            if (savedTrips.isNotEmpty()) item { SavedTrips(savedTrips.take(3)) }
        }
        if (plan != null && destination != null) {
            item { Box(Modifier.edgeToEdge(16.dp)) { map(state) } }
            item(key = "route cards") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(plan.options) { index, option ->
                        RouteCard(index, option, selected = index == state.selected, onSelect = { viewModel.select(index) })
                    }
                }
            }
            item { Advice(plan.verdict) }
            val must = state.option?.let { mustVisit(destination.name, destination.point, it.km) }.orEmpty()
            item(key = "must title") {
                Text("Must visit in ${destination.name}", style = MaterialTheme.typography.titleMedium)
                if (must.isEmpty()) {
                    Text(
                        "No official source checked for ${destination.name} yet, so none are listed.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            itemsIndexed(must, key = { _, stop -> "place ${stop.name}" }) { _, stop ->
                StopRow(
                    ListedPlace(stop, "hours not known", "${stop.offKm.roundToInt()} km from the centre"),
                    stop.name in state.ticked,
                    onAdd = { hold(it); viewModel.include(it) },
                    onRemove = { hold(it); viewModel.exclude(it) },
                )
            }
            item { RideWeather(destination.name, destination.point, travelDate(ride)) }
            item { DriveSummary(state) }
            item {
                val warnings = ruleWarnings(state, destination, ride).size
                val tabs = listOf("Timing", "Cost", if (warnings == 0) "Rules" else "Rules ($warnings)")
                TabRow(selectedTabIndex = section, containerColor = MaterialTheme.colorScheme.surface) {
                    tabs.forEachIndexed { index, title ->
                        Tab(selected = section == index, onClick = { section = index }, text = { Text(title) })
                    }
                }
            }
            when (section) {
                0 -> {
                    item {
                        TimeCard(
                            oneWayMinutes = state.drive?.minutes ?: state.option?.minutes ?: 0,
                            places = state.chosen.map { it.name } + destination.name,
                            ride = ride,
                            onRide = viewModel::updateRide,
                        )
                    }
                    item { Timing(state, destination, ride, viewModel::updateRide) }
                }
                1 -> item {
                    CostCard(
                        oneWayKm = state.drive?.km ?: state.option?.km ?: 0.0,
                        vehicle = state.vehicle,
                        places = state.chosen.associate { it.name to it.fee } + (destination.name to null),
                        ride = ride,
                        onRide = viewModel::updateRide,
                    )
                }
                else -> item { Rules(state, destination, ride, viewModel::updateRide) }
            }
            state.option?.let { option ->
                item {
                    TextButton(onClick = { steps = !steps }) { Text(if (steps) "Hide steps" else "Turn-by-turn steps") }
                    if (steps) {
                        Column {
                            option.steps.forEachIndexed { n, step ->
                                Text("${n + 1}. $step", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            state.option?.let { option ->
                val shown = mustVisit(destination.name, destination.point, option.km).map { it.name }.toSet()
                val places = routePlaces(option, state.mine, state.startTown ?: "your start", destination.name)
                    .filterNot { it.stop.name in shown }
                    .fewer(state.ticked)
                if (places.isNotEmpty()) {
                    item(key = "places title") { Text("On the way", style = MaterialTheme.typography.titleMedium) }
                }
                itemsIndexed(places, key = { _, place -> "place ${place.stop.name}" }) { _, place ->
                    val name = place.stop.name
                    StopRow(
                        place, name in state.ticked,
                        onAdd = { hold(it); viewModel.include(it) },
                        onRemove = { hold(it); viewModel.exclude(it) },
                    )
                }
                if (option.townKnown.isNotEmpty()) {
                    item { Text("Known in the towns on this route", style = MaterialTheme.typography.titleMedium) }
                    itemsIndexed(option.townKnown, key = { index, _ -> "town $index" }) { _, town -> TownRow(town) }
                }
                if (option.famous.isNotEmpty() || option.townKnown.isNotEmpty()) {
                    item {
                        Text(
                            "Places with a source were checked against it on $FAMOUS_CHECKED_ON, not by visiting. " +
                                "Prices and opening hours are not known.",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            state.option?.let { option ->
                item(key = "breaks") {
                    BreakSection(state.drive?.points ?: option.points, state.drive?.minutes ?: option.minutes, ride.startMinute)
                }
                item(key = "eating") {
                    val minutes = state.drive?.minutes ?: option.minutes
                    val stay = (state.chosen.map { it.name } + destination.name).distinct()
                        .sumOf { ride.note(it).minutes ?: ride.minutesPerStop }
                    EatingSection(
                        mealStops(state.drive?.points ?: option.points, minutes, ride.startMinute, stay, ride.roundTrip),
                        destination.name, destination.point, travelDate(ride),
                    )
                }
            }
            item { SearchButton(state, destination) }
            // Keyed, so its open dialog outlives places being added above it.
            item(key = "my places") { MyPlacesButton(viewModel, state.ticked, viewModel::include) }
            item { DriveActions(state, destination, ride.roundTrip, viewModel::recalculate) }
            item { OsmCredit() }
        }
    }
    // The one main action, pinned above the bottom bar.
    // The mic sits beside the main action, so it covers nothing.
    Row(verticalAlignment = Alignment.Bottom) {
    MicButton(Modifier.padding(start = 16.dp))
    Box(Modifier.weight(1f)) {
    if (state.plan == null || destination == null) {
        PillButton("Find routes", enabled = destination != null && !state.loading) { asking = true }
    } else {
        val warnings = ruleWarnings(state, destination, ride)
        val ban = warnings.firstOrNull { it.text.startsWith("Bannari") }
        val others = warnings.size - if (ban == null) 0 else 1
        // A drag here scrolls the page, as anywhere above it.
        Column(Modifier.scrollable(list, Orientation.Vertical, reverseDirection = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            ban?.let { BanLine(it.text) }
            if (others > 0) {
                Text(
                    "$others more ${if (others == 1) "warning" else "warnings"} in the Rules tab.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        SaveTripButton(state, destination, onSaveTrip)
        }
    }
    }
    }
    }
}

/** The night ban in one line; a tap shows the rest. */
@Composable
private fun BanLine(text: String) {
    var all by rememberSaveable { mutableStateOf(false) }
    val state = if ("CLOSED" in text) "CLOSED when you arrive" else "open at your time"
    Text(
        if (all) "$text  ▴" else "Night ban on this road: $state  ▾",
        Modifier.fillMaxWidth().clickable { all = !all }.padding(vertical = 12.dp),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}

/** What was searched for, on one line. */
@Composable
private fun SearchLine(state: RoutesUiState, vehicle: String, onEdit: () -> Unit) {
    val origin = state.origin
    val from = state.startTown ?: origin?.name ?: "Start"
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$from → ${state.destination?.name} · $vehicle",
                Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onEdit) { Text("Edit") }
        }
        // Starting from home because the position couldn't be read must not go unnoticed.
        if (origin != null && origin.kind.name.startsWith("HOME")) {
            Text(originText(origin, state.startedAtMs), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Advice on the routes, two grey lines with "More" when there is more. */
@Composable
private fun Advice(text: String) {
    var all by rememberSaveable(text) { mutableStateOf(false) }
    var cut by remember(text) { mutableStateOf(false) }
    Column(Modifier.clickable { all = !all }) {
        Text(
            text,
            maxLines = if (all) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!all) cut = it.hasVisualOverflow },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (cut || all) {
            Text(
                if (all) "Less" else "More",
                Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Lets one item reach both sides of a list that is padded by [side]. */
private fun Modifier.edgeToEdge(side: Dp) = layout { measurable, constraints ->
    val extra = side.roundToPx() * 2
    val width = constraints.maxWidth + extra
    val placed = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placed.height) { placed.place(-extra / 2, 0) }
}

@Composable
private fun PillButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 56.dp), enabled = enabled) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** A plain line that opens something, for the less used actions. */
@Composable
private fun QuietRow(text: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text("›", style = MaterialTheme.typography.titleLarge)
        }
        HorizontalDivider()
    }
}

/** A few of the places on the way, spread along it. Added ones always stay. */
internal fun List<ListedPlace>.fewer(added: Set<String>, most: Int = 4): List<ListedPlace> {
    val rest = filterNot { it.stop.name in added }
    val sourced = rest.filter { it.stop.sourceUrl != null }.take(most)
    val others = rest - sourced.toSet()
    val room = (most - sourced.size).coerceAtMost(others.size)
    val spread = (0 until room).map { others[it * others.size / room] }
    return filter { it.stop.name in added || it in sourced || it in spread }
}

/** Opens a search in the browser. The app does not read what comes back. */
@Composable
private fun SearchButton(state: RoutesUiState, destination: Destination) {
    val opener = LocalUriHandler.current
    val from = state.startTown ?: state.origin?.name
    QuietRow("Search on Google") { runCatching { opener.openUri(famousSearchLink(from, destination.name)) } }
}

private val TEMPLE = Regex("temple|kovil|koil", RegexOption.IGNORE_CASE)

private fun isTemple(name: String, kind: String) = TEMPLE.containsMatchIn(name) || TEMPLE.containsMatchIn(kind)

/** Today if the start time is still ahead, else tomorrow. */
internal fun travelDate(ride: RideSettings): LocalDate {
    val now = LocalDateTime.now(ZoneId.of("Asia/Kolkata"))
    val started = now.hour * 60 + now.minute >= ride.startMinute
    return now.toLocalDate().plusDays(if (started) 1 else 0)
}

/** What is known against the shown route on the day of travel. */
@Composable
private fun ruleWarnings(state: RoutesUiState, destination: Destination, ride: RideSettings): List<Warning> {
    val option = state.option ?: return emptyList()
    val date = travelDate(ride)
    val points = state.drive?.points ?: option.points
    val chosen = state.chosen.filter { it.name != destination.name }
    val stops = chosen.map { Stop(it.name, it.point) } + Stop(destination.name, destination.point)
    val listed = remember(points, date, stops) { listedWarnings(points, date, stops) }
    val closed = chosen.mapNotNull {
        val yours = ride.note(it.name).hours
        closedDay(it.name, yours ?: it.hours, date, if (yours == null) "OpenStreetMap hours" else "your hours")
    } + listOfNotNull(closedDay(destination.name, ride.note(destination.name).hours, date, "your hours"))
    val stay = stops.sumOf { ride.note(it.name).minutes ?: ride.minutesPerStop }
    val minutes = state.drive?.minutes ?: option.minutes
    val ban = remember(points, minutes, ride.startMinute, stay, ride.roundTrip) {
        nightBan(points, minutes, ride.startMinute, stay, ride.roundTrip)
    }?.let { found ->
        val other = state.plan?.options?.indexOfFirst { !usesDhimbam(it.points) }?.takeIf { it >= 0 }
        nightBanWarning(found, other?.let { "Route ${'A' + it} (${state.plan.options[it].km.roundToInt()} km)" })
    }
    return listOfNotNull(ban) + listed + mapWarnings(state.ruleElements.orEmpty(), state.vehicle, date) + closed
}

@Composable
private fun Rules(state: RoutesUiState, destination: Destination, ride: RideSettings, onRide: RideChange) {
    val date = travelDate(ride)
    RulesCard(
        places = state.chosen.map { it.name }.filter { it != destination.name } + destination.name,
        warnings = ruleWarnings(state, destination, ride),
        mapNote = state.ruleError ?: if (state.ruleElements == null) "Reading the map's access rules..." else null,
        travelDay = date.format(DateTimeFormatter.ofPattern("EEEE d MMMM")),
        ride = ride,
        onRide = onRide,
    )
}

@Composable
private fun Timing(state: RoutesUiState, destination: Destination, ride: RideSettings, onRide: RideChange) {
    val option = state.option ?: return
    val date = travelDate(ride)
    fun planned(name: String, atKm: Double, mapHours: String?, daylight: Boolean) = PlannedStop(
        name, atKm,
        minutes = ride.note(name).minutes ?: ride.minutesPerStop,
        hours = ride.note(name).hours ?: mapHours,
        daylight = daylight,
    )
    // Times are measured along the road driven, detours and all.
    val road = state.drive?.takeIf { it.points.size > 1 }
    val km = road?.km ?: option.km
    val stops = state.chosen.filter { it.name != destination.name }
        // Food and shops don't need daylight.
        .map {
            val atKm = road?.let { drive -> kmAlong(drive.points, it.point).coerceAtMost(drive.km) } ?: it.atKm
            planned(it.name, atKm, it.hours, it.kind != "Food" && it.kind != "Shop")
                .copy(temple = isTemple(it.name, it.kind))
        }.sortedBy { it.atKm } +
        planned(destination.name, km, null, true).copy(temple = isTemple(destination.name, ""))
    TimingCard(
        Ride(km, state.drive?.minutes ?: option.minutes, ride.roundTrip, date, sunTimes(date, destination.point)),
        stops, destination.name, ride, onRide,
    )
}

@Composable
private fun SaveTripButton(
    state: RoutesUiState,
    destination: Destination,
    onSaveTrip: SaveTrip,
) {
    val origin = state.origin ?: return
    var saved by remember(state.chosen, destination) { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        PillButton(if (saved) "Saved to the Trip tab" else "Save trip", enabled = !state.recalculating) {
                val name = state.startTown
                    ?: if (origin.kind.name.startsWith("HOME")) "Home base" else "My position"
                // A drive worked out for other ticks would not match the saved stops.
                val road = when {
                    state.ticked == state.applied && state.drive != null -> state.drive.points
                    state.chosen.isEmpty() -> state.option?.points.orEmpty()
                    else -> emptyList()
                }
                onSaveTrip(
                    Stop(name, origin.point),
                    state.chosen.map { Stop(it.name, it.point) },
                    Stop(destination.name, destination.point),
                    road,
                    listOf(state.option?.points.orEmpty(), state.drive?.points.orEmpty()),
                )
                saved = true
        }
    }
}

/** Places are added only from a map search, so each one is on the map. */
@Composable
private fun MyPlacesButton(viewModel: RoutesViewModel, ticked: Set<String>, onInclude: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    QuietRow("Add my own place") {
        viewModel.resetSearch()
        open = true
    }
    if (!open) return
    val search by viewModel.search.collectAsStateWithLifecycle()
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        title = { Text("My places") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    OutlinedTextField(
                        value = search.query,
                        onValueChange = viewModel::type,
                        label = { Text("Name of a place") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { viewModel.submit() }),
                    )
                }
                item {
                    Button(onClick = viewModel::submit, enabled = !search.searching && search.query.isNotBlank()) {
                        Text("Search the map")
                    }
                }
                search.message?.let { item { Text(it) } }
                search.results.forEach { found ->
                    item {
                        Column {
                            Text(found.name, style = MaterialTheme.typography.bodyMedium)
                            Text(found.detail, style = MaterialTheme.typography.bodySmall)
                            val added = saved.any { it.name == found.name }
                            TextButton(onClick = { viewModel.addPlace(found) }, enabled = !added) {
                                Text(if (added) "Saved" else "Save this place")
                            }
                        }
                    }
                }
                if (saved.isNotEmpty()) item { Text("Saved", style = MaterialTheme.typography.titleSmall) }
                saved.forEach { place ->
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(place.name, Modifier.weight(1f))
                            val inRide = place.name in ticked
                            TextButton(onClick = { onInclude(place.name) }, enabled = !inRide) {
                                Text(if (inRide) "In trip" else "Add to trip")
                            }
                            TextButton(onClick = { viewModel.removePlace(place.name) }) { Text("Remove") }
                        }
                    }
                }
                item { Text("Add to trip puts a place in this ride. Save trip keeps it.") }
                item { OsmCredit() }
            }
        },
    )
}

/** The "To" chip and its search. Nothing is sent until the search is submitted. */
@Composable
private fun ToBar(viewModel: RoutesViewModel, destination: Destination?) {
    var open by rememberSaveable { mutableStateOf(false) }
    PlaceField(R.drawable.ic_place_pin, destination?.name ?: "Where to?", destination?.detail) {
        viewModel.resetSearch()
        open = true
    }
    if (!open) return
    val search by viewModel.search.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        title = { Text("Going to") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = search.query,
                    onValueChange = viewModel::type,
                    label = { Text("Town or place in India") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { viewModel.submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = viewModel::submit, enabled = !search.searching && search.query.isNotBlank()) {
                    Text("Search")
                }
                if (search.searching) CircularProgressIndicator()
                search.message?.let { Text(it) }
                search.results.forEach { found ->
                    ListItem(
                        headlineContent = { Text(found.name) },
                        supportingContent = { Text(found.detail) },
                        modifier = Modifier.clickable {
                            viewModel.open(Destination(found.name, found.point, found.detail))
                            open = false
                        },
                    )
                }
                OsmCredit()
            }
        },
    )
}

@Composable
private fun RouteCard(index: Int, option: RouteOption, selected: Boolean, onSelect: () -> Unit) {
    Card(
        onClick = onSelect,
        modifier = Modifier.width(280.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) Green
            else if (MaterialTheme.colorScheme.background == Color.White) Color(0xFFE8F0EA)
            else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(Modifier.padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            var more by rememberSaveable { mutableStateOf(false) }
            val title = "Route ${'A' + index}" + if (selected) " · shown" else ""
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(
                "${option.km.roundToInt()} km · ${VehicleTime.text(option.minutes)}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Medium,
            )
            // An unpaved stretch is the thing to know first.
            val rough = option.roughKm?.takeIf { it >= 0.1 }
                ?.let { "About ${(it * 10).roundToInt() / 10.0} km unpaved or track on the map" }
            val reason = rough ?: option.tags.firstOrNull() ?: "Another way there"
            Text(reason, style = MaterialTheme.typography.titleSmall)
            val ghat = remember(option.points) { usesDhimbam(option.points) }
            if (ghat) Text("Night ban: Bannari–Dimbam", style = MaterialTheme.typography.labelLarge)
            if (more) {
                val rest = if (rough == null) option.tags.drop(1) else option.tags
                if (rest.isNotEmpty()) Text(rest.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                option.tradeOff?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                option.townNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (rough == null) Text("Road condition not checked", style = MaterialTheme.typography.bodySmall)
                val city = option.cityKm
                Text(
                    if (city == null) "Town stretches not checked"
                    else "City streets ${city.roundToInt()} km · crowded small roads ${(option.narrowKm ?: 0.0).roundToInt()} km" +
                        " · ${((option.openShare ?: 0.0) * 100).roundToInt()}% open country",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (option.sharedTownKm >= 0.5) {
                    Text(
                        "${option.sharedTownKm.roundToInt()} km of town streets that every route uses are not compared.",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Text("${option.sights} scenic places close by", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                if (more) "Less" else "More",
                Modifier.clickable { more = !more }.padding(vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** The fastest road without stops, against the chosen road with them. */
@Composable
private fun DriveSummary(state: RoutesUiState) {
    val direct = state.plan?.options?.firstOrNull() ?: return
    val option = state.option ?: return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (state.drive != null) {
        Text(
            "Grey dashes, direct: ${direct.km.roundToInt()} km · ${VehicleTime.text(direct.minutes)}",
            style = MaterialTheme.typography.bodyMedium,
        )
        val drive = state.drive
        val count = state.applied.size
        val km = drive?.km ?: option.km
        val minutes = drive?.minutes ?: option.minutes
        val name = when {
            count == 1 -> "with 1 stop"
            else -> "with $count stops"
        }
        Text(
            "Orange line, $name: ${km.roundToInt()} km · ${VehicleTime.text(minutes)}",
            style = MaterialTheme.typography.titleSmall,
        )
        val moreKm = (km - direct.km).roundToInt()
        val moreMinutes = minutes - direct.minutes
        if (moreKm != 0 || moreMinutes != 0) {
            val sign = if (moreMinutes < 0) "−" else "+"
            Text(
                "${if (moreKm < 0) "" else "+"}$moreKm km · $sign${VehicleTime.text(abs(moreMinutes))} against direct",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (drive != null && drive.km > option.km * 1.2) {
            Text(
                "Some stops are far up side roads. Remove some to shorten the trip.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text("Time spent at stops is not included.", style = MaterialTheme.typography.labelSmall)
        }
        if (state.recalculating) Text("Working out the road through your stops...")
        state.driveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

/** A place in the one list, with how far it can be trusted. */
internal class ListedPlace(val stop: RouteStop, val tag: String, val where: String)

/** Every place for the shown route, once each, in road order. */
internal fun routePlaces(
    option: RouteOption,
    mine: List<RouteStop>,
    start: String,
    destination: String,
): List<ListedPlace> {
    fun km(value: Double) = "${Math.round(value * 10) / 10.0} km"
    fun along(stop: RouteStop) =
        "at ${stop.atKm.roundToInt()} km · ${if (stop.offKm < 0.3) "by the road" else "${km(stop.offKm)} off"}"
    fun around(town: String, stop: RouteStop) = "${km(stop.offKm)} from the centre of $town"
    val all = option.famous.map { ListedPlace(it, "time not verified", along(it)) } +
        mine.map { ListedPlace(it, "time not verified", along(it)) } +
        option.stops.map { ListedPlace(it, "not verified", along(it)) } +
        option.startPlaces.map { ListedPlace(it, "not verified", around(start, it)) } +
        option.endPlaces.map { ListedPlace(it, "not verified", around(destination, it)) }
    return all.distinctBy { it.stop.name }.sortedBy { it.stop.atKm }
}

@Composable
private fun StopRow(
    place: ListedPlace,
    added: Boolean,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val stop = place.stop
    Column {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SquareIcon(categoryIcon(stop.kind))
            Column(Modifier.weight(1f)) {
                Text(stop.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                val grey = MaterialTheme.colorScheme.onSurfaceVariant
                Text("${stop.kind} · ${place.where}", style = MaterialTheme.typography.bodySmall, color = grey)
                Text(place.tag, style = MaterialTheme.typography.bodySmall, color = grey)
                stop.what?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                stop.why?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = grey) }
            }
            // Tapping "Added" takes it out again.
            if (added) OutlinedButton(onClick = { onRemove(stop.name) }) { Text("Added") }
            else Button(onClick = { onAdd(stop.name) }) { Text("Add") }
        }
        stop.sourceUrl?.let { SourceLink(stop.source.orEmpty(), it) }
        HorizontalDivider()
    }
}

internal fun categoryIcon(kind: String): Int {
    fun any(vararg words: String) = words.any { kind.contains(it, ignoreCase = true) }
    return when {
        any("temple", "worship") -> R.drawable.ic_place_temple
        any("dam", "water", "lake", "beach") -> R.drawable.ic_place_water
        any("mountain", "hill", "view", "peak") -> R.drawable.ic_place_hill
        any("food", "shop") -> R.drawable.ic_place_food
        any("museum") -> R.drawable.ic_place_museum
        any("castle", "fort", "monument", "palace", "heritage") -> R.drawable.ic_place_fort
        any("forest", "wildlife", "garden", "park") -> R.drawable.ic_place_tree
        else -> R.drawable.ic_place_pin
    }
}

@Composable
private fun SourceLink(name: String, url: String) {
    val opener = LocalUriHandler.current
    TextButton(onClick = { runCatching { opener.openUri(url) } }) { Text("Source (only one): $name") }
}

@Composable
private fun TownRow(town: TownKnown) {
    Column {
        Text("${town.town}: ${town.what}", style = MaterialTheme.typography.bodyMedium)
        Text(town.why, style = MaterialTheme.typography.bodySmall)
        SourceLink(town.source, town.sourceUrl)
    }
}

@Composable
private fun DriveActions(state: RoutesUiState, destination: Destination, roundTrip: Boolean, onRecalculate: () -> Unit) {
    val context = LocalContext.current
    Column {
        if (!state.recalculating && (state.ticked != state.applied || state.driveError != null)) {
            OutlinedButton(onClick = onRecalculate, modifier = Modifier.fillMaxWidth()) {
                Text("OK, recalculate (${state.chosen.size})")
            }
        }
        // Always sent: without a start the Maps app on a phone dropped the destination.
        val start = state.origin?.point
        val there = state.chosen.map { it.point }
        // A round trip comes back through the same places, to where it started.
        val round = roundTrip && start != null
        val links = mapsLinks(
            start,
            if (round) start!! else destination.point,
            if (round) there + destination.point + there.asReversed() else there,
            state.vehicle,
        )
        links.forEachIndexed { index, link ->
            val part = if (links.size > 1) " (part ${index + 1} of ${links.size})" else ""
            QuietRow("Open in Google Maps$part") { openInMaps(context, link) }
        }
        Text(
            "Google receives your start point, the destination and your added stops, and picks its own roads.",
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

internal fun openInMaps(context: Context, link: String) {
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(link))
    try {
        context.startActivity(Intent(view).setPackage("com.google.android.apps.maps"))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No Maps app. A browser keeps only 3 stops.", Toast.LENGTH_LONG).show()
        runCatching { context.startActivity(view) }
    }
}
