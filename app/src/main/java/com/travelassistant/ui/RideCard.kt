package com.travelassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.travelassistant.core.NO_FEE
import com.travelassistant.core.RideSettings
import com.travelassistant.core.Vehicle
import com.travelassistant.core.costEstimate
import com.travelassistant.core.current
import com.travelassistant.core.price
import com.travelassistant.core.budgetLeft
import com.travelassistant.core.clockText
import com.travelassistant.core.parseClock
import com.travelassistant.core.timeEstimate
import com.travelassistant.core.withNote
import com.travelassistant.data.PlannedStop
import com.travelassistant.data.Ride
import com.travelassistant.data.VehicleTime
import com.travelassistant.data.schedule
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

internal typealias RideChange = ((RideSettings) -> RideSettings) -> Unit

/** Asked before routes are looked for. Every field may be left as it is. */
@Composable
internal fun RideQuestions(ride: RideSettings, onRide: RideChange, onDismiss: () -> Unit, onFind: () -> Unit) {
    var start by rememberSaveable { mutableStateOf(clockText(ride.startMinute)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onFind) { Text("Find routes") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Before planning") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NumberField("How many hours do you have?", ride.hours) { hours -> onRide { it.copy(hours = hours) } }
                NumberField("Your budget in rupees", ride.budget) { budget -> onRide { it.copy(budget = budget) } }
                OutlinedTextField(
                    value = start,
                    onValueChange = { text ->
                        start = text
                        parseClock(text)?.let { minute -> onRide { it.copy(startMinute = minute) } }
                    },
                    label = { Text("Start time (24-hour, like 07:30)") },
                    isError = parseClock(start) == null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Round trip", Modifier.weight(1f))
                    Switch(checked = ride.roundTrip, onCheckedChange = { on -> onRide { it.copy(roundTrip = on) } })
                }
            }
        },
    )
}

/** Ride time plus time at stops, against the hours the user has. */
@Composable
internal fun TimeCard(oneWayMinutes: Int, places: List<String>, ride: RideSettings, onRide: RideChange) {
    val time = timeEstimate(oneWayMinutes, places, ride)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "${if (ride.roundTrip) "Round trip" else "One way"}: about ${VehicleTime.text(time.totalMinutes)}",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            "Riding ${VehicleTime.text(time.rideMinutes)} · at stops ${VehicleTime.text(time.stopMinutes)}",
            style = MaterialTheme.typography.bodyMedium,
        )
        ride.hours?.let { hours ->
            val spare = (hours * 60).roundToInt() - time.totalMinutes
            Text(
                if (spare >= 0) "Fits your ${plainNumber(hours)} h, with ${VehicleTime.text(spare)} to spare."
                else "Over your ${plainNumber(hours)} h by ${VehicleTime.text(-spare)}.",
                color = if (spare >= 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
            )
        }
        places.forEach { place ->
            val minutes = ride.note(place).minutes ?: ride.minutesPerStop
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(place, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(
                    onClick = { onRide { it.withNote(place) { note -> note.copy(minutes = minutes - 15) } } },
                    enabled = minutes > 0,
                ) { Text("−15") }
                Text("$minutes min", style = MaterialTheme.typography.bodySmall)
                TextButton(
                    onClick = { onRide { it.withNote(place) { note -> note.copy(minutes = minutes + 15) } } },
                    enabled = minutes < 600,
                ) { Text("+15") }
            }
        }
    }
}

private fun rupees(amount: Double) = "₹${amount.roundToInt()}"

/** Fuel from the user's own figures, and other costs only where the map or the user gives them. */
@Composable
internal fun CostCard(
    oneWayKm: Double,
    vehicle: Vehicle,
    places: Map<String, String?>,
    ride: RideSettings,
    onRide: RideChange,
) {
    val cost = costEstimate(oneWayKm, vehicle, places, ride)
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Cost", style = MaterialTheme.typography.titleMedium)
        val fuel = cost.fuel
        Text(
            if (fuel == null) {
                "Fuel: unknown."
            } else {
                val mine = ride.current(vehicle)
                "${mine.fuel.label}: about ${rupees(fuel)} (${cost.km.roundToInt()} km at " +
                    "${mileageText(mine)}, ₹${plainNumber(ride.price(mine.fuel))} a ${mine.fuel.unit})"
            },
        )
        if (fuel == null) AddInProfile("Add mileage and fuel price in Profile")
        places.forEach { (name, fee) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val yours = ride.note(name).cost
                val what = when {
                    yours != null -> "${rupees(yours)} (yours)"
                    fee == NO_FEE -> "$NO_FEE (map)"
                    fee != null -> "map says: $fee (not added)"
                    else -> "unknown"
                }
                Text("$name: $what", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { editing = name }) { Text("Edit") }
            }
        }
        Text("Known total: ${rupees(cost.known)}", style = MaterialTheme.typography.titleSmall)
        if (cost.unknown > 0 || fuel == null) {
            Text("This leaves out what is unknown above.", style = MaterialTheme.typography.labelSmall)
        }
        ride.budget?.let { budget ->
            val left = budgetLeft(budget, cost)
            Text(
                when {
                    left == null -> "Fill in your mileage and fuel price in Profile to see what is " +
                        "left of your ${rupees(budget)}."
                    left >= 0 -> "${rupees(left)} of your ${rupees(budget)} is left."
                    else -> "Over your ${rupees(budget)} by ${rupees(-left)}."
                },
                color = if (left != null && left < 0) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
    editing?.let { name -> PlaceDialog(name, ride, onRide) { editing = null } }
}

/** The user's own figures for one place. */
@Composable
private fun PlaceDialog(name: String, ride: RideSettings, onRide: RideChange, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
        title = { Text(name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Cost there in rupees", ride.note(name).cost) { cost ->
                    onRide { it.withNote(name) { note -> note.copy(cost = cost) } }
                }
            }
        },
    )
}

/** When each stop is reached, and whether it is open and light then. */
@Composable
internal fun TimingCard(
    ride: Ride,
    stops: List<PlannedStop>,
    destination: String,
    settings: RideSettings,
    onRide: RideChange,
) {
    val plan = schedule(ride, stops, destination, settings.startMinute)
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Timing, leaving ${clockText(settings.startMinute)}", style = MaterialTheme.typography.titleMedium)
        Text(
            "${ride.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM"))}: sunrise " +
                "${clockText(ride.sun.rise)}, sunset ${clockText(ride.sun.set)}",
            style = MaterialTheme.typography.bodySmall,
        )
        plan.betterStart?.let { start ->
            val change = start - settings.startMinute
            Text(
                "Start ${VehicleTime.text(abs(change))} ${if (change < 0) "earlier" else "later"} " +
                    "(${clockText(start)}) and ${plan.fitsThen} of ${stops.size} stops fit, not ${plan.fits}.",
            )
            TextButton(onClick = { onRide { it.copy(startMinute = start) } }) { Text("Use ${clockText(start)}") }
        }
        plan.visits.forEach { visit ->
            val name = visit.stop.name
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val leg = when {
                        name == destination -> "destination"
                        !ride.roundTrip -> "on the way"
                        visit.returning -> "visit on the way back"
                        else -> "visit on the way there"
                    }
                    Text("${clockText(visit.arrive)} $name · $leg", style = MaterialTheme.typography.bodyMedium)
                    val hours = visit.stop.hours
                    val open = when {
                        hours == null && visit.stop.temple -> "Hours not checked. The temple may be closed."
                        hours == null -> "Hours not checked"
                        visit.open == null -> "Hours not understood: $hours"
                        visit.open == true -> "Open then ($hours)"
                        else -> "Closed then ($hours)"
                    }
                    Text(
                        open + when {
                            !visit.dark -> ""
                            visit.beforeSunrise -> " · before sunrise"
                            else -> " · after dark"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (visit.fits) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    )
                    visit.movedBecause?.let { Text("Moved to the return: $it.", style = MaterialTheme.typography.bodySmall) }
                }
                TextButton(onClick = { editing = name }) { Text("Hours") }
            }
        }
    }
    editing?.let { name -> HoursDialog(name, settings, onRide) { editing = null } }
}

@Composable
private fun HoursDialog(name: String, settings: RideSettings, onRide: RideChange, onClose: () -> Unit) {
    var text by rememberSaveable(name) { mutableStateOf(settings.note(name).hours.orEmpty()) }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
        title = { Text(name) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { typed ->
                    text = typed
                    onRide { it.withNote(name) { note -> note.copy(hours = typed.trim().ifEmpty { null }) } }
                },
                label = { Text("Opening hours, like 09:00-17:00") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    )
}
