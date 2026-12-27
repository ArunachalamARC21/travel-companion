package com.travelassistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.travelassistant.core.RideSettings
import com.travelassistant.core.Warning
import com.travelassistant.core.withNote

/** A card only when a rule is known, then one line saying the rest isn't checked. */
@Composable
internal fun RulesCard(
    places: List<String>,
    warnings: List<Warning>,
    /** Null while the map is being read, or if it couldn't be. */
    mapNote: String?,
    travelDay: String,
    ride: RideSettings,
    onRide: RideChange,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val yours = places.mapNotNull { place -> ride.note(place).rule?.let { place to it } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (warnings.isNotEmpty() || yours.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Rules for $travelDay", style = MaterialTheme.typography.titleMedium)
                    warnings.forEach { WarningRow(it) }
                    yours.forEach { (place, rule) ->
                        Text("$place, your rule: $rule", color = MaterialTheme.colorScheme.error)
                    }
                    Text(
                        "Follow signs and officials. The route does not avoid roads banned only at certain " +
                            "times or on certain dates.",
                        style = MaterialTheme.typography.labelSmall,
                    )
            }
        }
        mapNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Other access rules not checked", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { picking = true }) { Text("My rule") }
        }
    }
    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
            title = { Text("Add my rule for") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    places.forEach { place ->
                        TextButton(onClick = {
                            picking = false
                            editing = place
                        }) { Text(place) }
                    }
                }
            },
        )
    }
    editing?.let { place ->
        var text by rememberSaveable(place) { mutableStateOf(ride.note(place).rule.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            confirmButton = { TextButton(onClick = { editing = null }) { Text("Done") } },
            title = { Text(place) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { typed ->
                        text = typed
                        onRide { it.withNote(place) { note -> note.copy(rule = typed.trim().ifEmpty { null }) } }
                    },
                    label = { Text("Your rule, such as \"Closed Fridays\"") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }
}

@Composable
private fun WarningRow(warning: Warning) {
    val opener = LocalUriHandler.current
    Column {
        Text(warning.text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        val url = warning.url
        if (url == null) {
            Text("From ${warning.source}", style = MaterialTheme.typography.labelSmall)
        } else {
            TextButton(onClick = { runCatching { opener.openUri(url) } }) {
                Text("${warning.source} · checked ${warning.checkedOn}")
            }
        }
    }
}
