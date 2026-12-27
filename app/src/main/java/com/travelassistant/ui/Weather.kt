package com.travelassistant.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import com.travelassistant.core.GeoPoint
import com.travelassistant.data.DayWeather
import java.time.LocalDate
import java.time.format.DateTimeFormatter

val LocalWeather = staticCompositionLocalOf<suspend (GeoPoint, LocalDate) -> DayWeather?> { { _, _ -> null } }

/** The forecast at [point] on the day of the ride, with a warning if rain is likely. */
@Composable
internal fun RideWeather(place: String, point: GeoPoint, date: LocalDate) {
    val fetch = LocalWeather.current
    val opener = LocalUriHandler.current
    val result by produceState<Result<DayWeather?>?>(null, point, date) { value = Result.success(fetch(point, date)) }
    val done = result ?: return
    val day = done.getOrNull()
    val on = date.format(DateTimeFormatter.ofPattern("EEE d MMM"))
    Column {
        if (day == null) {
            Text("Weather at $place on $on: not available.", style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        if (day.rainLikely) {
            Text("Rain likely at $place on $on. Take rain gear.", color = MaterialTheme.colorScheme.error)
        }
        Text("Weather at $place, $on: ${day.text()}", style = MaterialTheme.typography.bodySmall)
        Text(
            "Weather data by Open-Meteo.com",
            Modifier.clickable { runCatching { opener.openUri("https://open-meteo.com/") } },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
