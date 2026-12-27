package com.travelassistant.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.travelassistant.core.Fuel
import com.travelassistant.core.MyVehicle
import com.travelassistant.core.RideSettings
import com.travelassistant.core.VehicleType
import com.travelassistant.core.garage
import com.travelassistant.core.price
import com.travelassistant.core.withVehicle
import com.travelassistant.core.withoutVehicle
import java.util.UUID

internal fun mileageText(v: MyVehicle): String? = v.mileage?.let {
    when (v.fuel) {
        Fuel.EV -> "${plainNumber(it)} km range"
        else -> "${plainNumber(it)} km a ${v.fuel.unit}"
    }
}

/** The user's vehicles, with a price for each fuel they use. */
@Composable
internal fun VehicleList(ride: RideSettings, onRide: RideChange) {
    var editing by remember { mutableStateOf<MyVehicle?>(null) }
    val all = ride.garage()
    Column {
        all.forEach { v ->
            ListItem(
                headlineContent = { Text(v.name) },
                supportingContent = {
                    Text(
                        listOfNotNull(v.type.label, "${v.seats} seats", v.fuel.label, mileageText(v))
                            .joinToString(" · "),
                    )
                },
                modifier = Modifier.clickable { editing = v },
            )
            HorizontalDivider()
        }
        TextButton(
            onClick = { editing = MyVehicle(UUID.randomUUID().toString(), "", VehicleType.CAR, VehicleType.CAR.seats) },
        ) { Text("Add vehicle") }
        all.map { it.fuel }.distinct().forEach { fuel ->
            val label = if (fuel == Fuel.EV) "EV: price of a full charge (₹)" else "${fuel.label} price (₹ a ${fuel.unit})"
            NumberField(label, ride.price(fuel)) { value ->
                onRide { r -> r.copy(prices = if (value == null) r.prices - fuel else r.prices + (fuel to value)) }
            }
        }
    }
    editing?.let { start ->
        VehicleDialog(
            start,
            removable = all.size > 1 && all.any { it.id == start.id },
            onSave = { v -> onRide { it.withVehicle(v) }; editing = null },
            onRemove = { onRide { it.withoutVehicle(start.id) }; editing = null },
            onDismiss = { editing = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleDialog(
    start: MyVehicle,
    removable: Boolean,
    onSave: (MyVehicle) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(start.name) }
    var type by remember { mutableStateOf(start.type) }
    var seats by remember { mutableStateOf(start.seats.toString()) }
    var fuel by remember { mutableStateOf(start.fuel) }
    var mileage by remember { mutableStateOf(plainNumber(start.mileage)) }
    val number = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (start.name.isEmpty()) "Add vehicle" else start.name) },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && (seats.toIntOrNull() ?: 0) > 0,
                onClick = {
                    onSave(
                        MyVehicle(
                            start.id, name.trim(), type, seats.toInt(), fuel,
                            mileage.toDoubleOrNull()?.takeIf { it > 0 },
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = {
            if (removable) TextButton(onClick = onRemove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(name, { name = it }, label = { Text("Name or model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VehicleType.entries.forEach {
                        FilterChip(type == it, { type = it; seats = it.seats.toString() }, { Text(it.label) })
                    }
                }
                OutlinedTextField(seats, { seats = it.filter(Char::isDigit).take(2) }, label = { Text("Seats") }, singleLine = true, keyboardOptions = number)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Fuel.entries.forEach { FilterChip(fuel == it, { fuel = it }, { Text(it.label) }) }
                }
                OutlinedTextField(
                    mileage, { mileage = it },
                    label = { Text(if (fuel == Fuel.EV) "Range in km on a full charge" else "Mileage (km a ${fuel.unit})") },
                    singleLine = true, keyboardOptions = number,
                )
            }
        },
    )
}
