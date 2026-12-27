package com.travelassistant.data

import java.util.Locale
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.PlanFrom
import com.travelassistant.core.TemporaryException
import com.travelassistant.core.TownSearch
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Town search within Nominatim's usage policy: only when the user submits, at most one request a
 * second, an identifying User-Agent, and saved replies so nothing is asked twice.
 */
internal class NominatimTowns(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val cache: PlaceCache,
    private val throttle: Throttle = Throttle(1_100),
) : TownSearch {

    override suspend fun search(query: String, anyPlace: Boolean): List<PlanFrom.Town> {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        val url = baseUrl.newBuilder()
            .addPathSegment("search")
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("countrycodes", "in")
            .apply { if (!anyPlace) addQueryParameter("featureType", "settlement") }
            .addQueryParameter("limit", "6")
            .addQueryParameter("q", text)
            .build()
        val key = "nominatim $anyPlace ${text.lowercase()}"
        cache.read(key)?.let { saved -> runCatching { parse(saved.body) }.getOrNull() }?.let { return it }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en")
            .build()
        val reply = throttle.run { client.send(request) }
        if (reply.code == 429 || reply.code >= 500) throw TemporaryException("Town search is busy")
        check(reply.isSuccessful) { "Town search was refused" }
        val towns = parse(reply.body)
        cache.write(key, reply.body)
        return towns
    }

    /** The name of the area around [point], which is rounded to about a kilometre before it is sent. */
    suspend fun area(point: GeoPoint): String? {
        val at = String.format(Locale.US, "%.2f %.2f", point.lat, point.lng)
        val key = "nominatim area $at"
        val body = cache.read(key)?.body ?: run {
            val url = baseUrl.newBuilder()
                .addPathSegment("reverse")
                .addQueryParameter("format", "jsonv2")
                .addQueryParameter("zoom", "14")
                .addQueryParameter("lat", at.substringBefore(' '))
                .addQueryParameter("lon", at.substringAfter(' '))
                .build()
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Language", "en")
                .build()
            val reply = throttle.run { client.send(request) }
            check(reply.isSuccessful) { "Area search failed" }
            cache.write(key, reply.body)
            reply.body
        }
        return parseArea(body)
    }

    private fun parse(body: String): List<PlanFrom.Town> {
        val rows = Json.parseToJsonElement(body).asArray() ?: error("Unreadable reply")
        return rows.mapNotNull { element ->
            val row = element.asObject() ?: return@mapNotNull null
            val name = row["name"].asString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PlanFrom.Town(
                name = name,
                detail = row["display_name"].asString().orEmpty().removePrefix("$name, "),
                point = GeoPoint(
                    row["lat"].asDouble() ?: return@mapNotNull null,
                    row["lon"].asDouble() ?: return@mapNotNull null,
                ),
            )
        }
    }
}

/** Neighbourhood or village, then town or city, then district. No street or house. */
internal fun parseArea(body: String): String? {
    val address = Json.parseToJsonElement(body).asObject()?.get("address").asObject() ?: return null
    fun first(vararg keys: String) = keys.firstNotNullOfOrNull { address[it].asString()?.takeIf(String::isNotBlank) }
    return listOfNotNull(
        first("suburb", "village", "hamlet", "neighbourhood"),
        first("town", "city", "municipality"),
        first("state_district", "county"),
        first("state"),
    ).distinct().joinToString(", ").ifBlank { null }
}
