package com.travelassistant.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.travelassistant.R
import java.time.LocalTime
import java.time.ZoneId

/** A trip kept on the phone, as listed on the start screen. */
internal class SavedTripRow(val title: String, val detail: String, val onOpen: () -> Unit)

internal fun greeting(hour: Int) = when (hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    else -> "Good evening"
}

/** The small app icon with a greeting, then the title with the notes behind an info icon. */
@Composable
internal fun StartHeader(name: String = "") {
    var notes by rememberSaveable { mutableStateOf(false) }
    val hour = remember { LocalTime.now(ZoneId.of("Asia/Kolkata")).hour }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Image(painterResource(R.mipmap.ic_launcher_foreground), null, Modifier.requiredSize(54.dp))
            }
            Text(
                greeting(hour) + if (name.isBlank()) "" else ", ${name.trim()}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Plan a ride",
                Modifier.weight(1f),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Medium,
            )
            IconButton(onClick = { notes = true }) {
                Icon(painterResource(R.drawable.ic_info), "About routes and times")
            }
        }
    }
    if (notes) {
        AlertDialog(
            onDismissRequest = { notes = false },
            confirmButton = { TextButton(onClick = { notes = false }) { Text("Close") } },
            title = { Text("About routes and times") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Routes are worked out by the public Valhalla server, which receives your start point.")
                    Text("Times ignore traffic. A round trip takes the same road back.")
                    Text("Public holidays are not considered. Opening hours come from the map or from you.")
                }
            },
        )
    }
}

/** One of the two rows in the From and To block. */
@Composable
internal fun PlaceField(icon: Int, text: String, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(painterResource(R.drawable.ic_chevron), null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** From and To in one grey block. */
@Composable
internal fun FromToBlock(from: @Composable () -> Unit, to: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        from()
        HorizontalDivider(Modifier.padding(start = 48.dp))
        to()
    }
}

/** The usual spots as text tiles, two to a row. */
@Composable
internal fun UsualSpots(spots: List<String>, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Your usual spots", style = MaterialTheme.typography.titleMedium)
        spots.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { spot ->
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { onPick(spot) }.heightIn(min = 56.dp).padding(14.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(spot, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun SavedTrips(trips: List<SavedTripRow>) {
    Column {
        Text("Saved trips", style = MaterialTheme.typography.titleMedium)
        trips.forEach { trip ->
            PlaceField(R.drawable.ic_trip, trip.title, trip.detail, trip.onOpen)
            HorizontalDivider()
        }
    }
}
