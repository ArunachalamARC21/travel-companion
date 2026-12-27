package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** The forecast for one day. A figure the forecast lacks is null. */
data class DayWeather(val rainPercent: Int?, val rainMm: Double?, val lowC: Int?, val highC: Int?) {
    val rainLikely: Boolean get() = (rainPercent ?: 0) >= 50 || (rainMm ?: 0.0) >= 2.0

    fun text(): String = listOfNotNull(
        if (lowC != null && highC != null) "$lowC to $highC °C" else null,
        rainPercent?.let { "$it% chance of rain" },
        rainMm?.takeIf { it >= 0.1 }?.let { "${(it * 10).roundToInt() / 10.0} mm" },
    ).joinToString(" · ")
}

internal fun parseWeather(body: String): DayWeather? {
    val daily = Json.parseToJsonElement(body).asObject()?.get("daily").asObject() ?: return null
    fun first(key: String) = daily[key].asArray()?.firstOrNull().asDouble()
    val day = DayWeather(
        rainPercent = first("precipitation_probability_max")?.roundToInt(),
        rainMm = first("precipitation_sum"),
        lowC = first("temperature_2m_min")?.roundToInt(),
        highC = first("temperature_2m_max")?.roundToInt(),
    )
    return day.takeIf { it.text().isNotEmpty() }
}

/** Open-Meteo, free with no key. It is sent the place rounded to about a kilometre, and the date. */
internal class OpenMeteo(private val base: HttpUrl, private val client: OkHttpClient) {
    private val saved = ConcurrentHashMap<String, DayWeather>()

    /** Null if there is no forecast: no connection, or the day is too far off. */
    suspend fun day(point: GeoPoint, date: LocalDate): DayWeather? = withContext(Dispatchers.IO) {
        val lat = String.format(Locale.US, "%.2f", point.lat)
        val lng = String.format(Locale.US, "%.2f", point.lng)
        val key = "$lat,$lng,$date"
        saved[key] ?: runCatching {
            val url = base.newBuilder().addPathSegments("v1/forecast")
                .addQueryParameter("latitude", lat)
                .addQueryParameter("longitude", lng)
                .addQueryParameter(
                    "daily",
                    "precipitation_probability_max,precipitation_sum,temperature_2m_max,temperature_2m_min",
                )
                .addQueryParameter("timezone", "Asia/Kolkata")
                .addQueryParameter("start_date", "$date")
                .addQueryParameter("end_date", "$date")
                .build()
            val reply = client.send(Request.Builder().url(url).header("User-Agent", USER_AGENT).build())
            if (reply.isSuccessful) parseWeather(reply.body)?.also { saved[key] = it } else null
        }.getOrNull()
    }
}
