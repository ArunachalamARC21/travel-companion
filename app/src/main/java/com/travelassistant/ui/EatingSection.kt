package com.travelassistant.ui

import androidx.compose.runtime.remember
import com.travelassistant.core.breaksOneWay
import com.travelassistant.core.BREAK_MINUTES
import com.travelassistant.data.thinned
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.travelassistant.core.GeoPoint
import com.travelassistant.data.Eatery
import com.travelassistant.data.Eating
import com.travelassistant.data.MealStop
import com.travelassistant.core.clockText
import com.travelassistant.data.distanceKm
import com.travelassistant.data.mealOptions
import com.travelassistant.data.townNear
import java.net.URLEncoder
import java.time.LocalDate

val LocalEating = staticCompositionLocalOf<suspend (List<GeoPoint>) -> Eating> { { Eating(emptyList(), emptyList()) } }

private const val SHOPS = 5

/** Where to eat by the time each area is reached, and local shops near those areas. */
@Composable
internal fun EatingSection(stops: List<MealStop>, destination: String, end: GeoPoint, date: LocalDate) {
    val fetch = LocalEating.current
    val spots = stops.map { it.point } + end
    val result by produceState<Result<Eating>?>(null, spots) {
        value = null
        value = runCatching { fetch(spots) }
    }
    Column {
        Text("Food on the way", style = MaterialTheme.typography.titleMedium)
        val done = result
        if (done == null) return@Column Small("Looking for places to eat...")
        val eating = done.getOrNull() ?: return@Column Small("Food search didn't work. Open this trip again later.")
        mealOptions(eating, stops, date).forEach { (stop, places) ->
            val area = townNear(eating, stop.point)
            Text(
                "${stop.meal.label} · about ${clockText(stop.minute)}" + area?.let { " · near $it" }.orEmpty(),
                Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            if (places.isEmpty()) Small("Nothing open found on the map here.")
            places.forEach { EateryRow(it, stop.point, area) }
        }
        val shops = eating.places.filter { it.isShop }
            .sortedBy { shop -> spots.minOf { distanceKm(it, shop.point) } }
            .distinctBy { it.name }.take(SHOPS)
        Text("Local shops", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
        if (shops.isEmpty()) Small("No shops named on the map near these stops.")
        shops.forEach { EateryRow(it, end.takeIf { e -> distanceKm(e, it.point) < 4 }, townNear(eating, it.point)) }
        Small("From OpenStreetMap; chains left out. Not checked by visiting. Ratings are only in Google Maps.")
    }
}

/** Over 4 hours one way: a reminder, and a place to stop about every 2 hours. */
@Composable
internal fun BreakSection(points: List<GeoPoint>, minutes: Int, start: Int) {
    val count = breaksOneWay(minutes)
    if (count == 0 || points.size < 2) return
    val fetch = LocalEating.current
    val spots = remember(points, minutes) {
        val line = thinned(points, 0.5)
        (1..count).map { n ->
            val at = line.last().second * n / (count + 1)
            (line.firstOrNull { it.second >= at } ?: line.last()).first
        }
    }
    val result by produceState<Result<Eating>?>(null, spots) { value = runCatching { fetch(spots) } }
    Column {
        Text("Take breaks", style = MaterialTheme.typography.titleMedium)
        Small("Over 4 hours one way. Stop for $BREAK_MINUTES minutes about every 2 hours.")
        val eating = result?.getOrNull()
        spots.forEachIndexed { index, spot ->
            val time = start + minutes * (index + 1) / (count + 1)
            val area = eating?.let { townNear(it, spot) }
            Text(
                "Break ${index + 1} · about ${clockText(time)}" + area?.let { " · near $it" }.orEmpty(),
                Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            val stop = eating?.places?.filter { !it.isShop && distanceKm(it.point, spot) <= 4 }
                ?.minByOrNull { distanceKm(it.point, spot) }
            when {
                result == null -> Small("Looking for somewhere to stop...")
                stop == null -> Small("No place to stop found on the map here.")
                else -> EateryRow(stop, spot, area)
            }
        }
    }
}

@Composable
private fun Small(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun EateryRow(place: Eatery, from: GeoPoint?, area: String?) {
    val context = LocalContext.current
    val off = from?.let { " · ${Math.round(distanceKm(it, place.point) * 10) / 10.0} km off" }.orEmpty()
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(place.name, style = MaterialTheme.typography.bodyLarge)
                Small("${place.kind}$off · " + (place.hours ?: "hours not known"))
            }
        }
        OutlinedButton(onClick = {
            val query = listOfNotNull(place.name, area).joinToString(", ")
            openInMaps(
                context,
                "https://www.google.com/maps/search/?api=1&query=" + URLEncoder.encode(query, "UTF-8"),
            )
        }) { Text("See ratings in Google Maps") }
        HorizontalDivider(Modifier.padding(top = 6.dp))
    }
}
