package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.RuleElement
import com.travelassistant.core.RuleFinder
import com.travelassistant.core.Stop
import com.travelassistant.core.TemporaryException
import com.travelassistant.core.Workers
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private const val PIECE_KM = 25.0
private const val NEAR_STOP_M = 200
private const val ON_ROAD_KM = 0.025
/** A shorter match is a junction or a stub beside the route, not a road taken. */
private const val ON_ROAD_MIN_KM = 0.03
private const val LIMIT = 3000

private const val ACCESS_KEYS = "access|vehicle|motor_vehicle|motorcycle|motorcar"
private const val MAIN_ROADS = "motorway|motorway_link|trunk|trunk_link|primary|secondary|tertiary|unclassified"

/** Marks a rough way found beside a stop. Its other tags are left out: they are about the way. */
internal const val ROUGH_NEARBY = "rough_nearby"
private const val ROUGH_SURFACES = "unpaved|dirt|gravel|ground|earth|mud|sand"
private val ROUGH_SURFACE = Regex(ROUGH_SURFACES)

private fun isSight(tags: Map<String, String>) = "tourism" in tags || "historic" in tags || "natural" in tags ||
    "waterway" in tags || tags["leisure"] in setOf("park", "garden", "nature_reserve")

/** Roads with restrictions in rounded boxes along the route, and tagged things beside the stops. */
internal fun ruleQuery(route: List<GeoPoint>, stops: List<Stop>): String {
    val boxes = (if (route.size < 2) emptyList() else pieces(route, PIECE_KM)).map { piece ->
        String.format(
            Locale.US, "%.1f,%.1f,%.1f,%.1f",
            floor((piece.minOf { it.lat } - 0.005) * 10) / 10, floor((piece.minOf { it.lng } - 0.005) * 10) / 10,
            ceil((piece.maxOf { it.lat } + 0.005) * 10) / 10, ceil((piece.maxOf { it.lng } + 0.005) * 10) / 10,
        )
    }.distinct()
    val roads = boxes.joinToString("") { box ->
        val road = """way["highway"~"^($MAIN_ROADS)$"]"""
        """$road["motorcycle"~"^(no|private|permit)$"]($box);""" +
            """$road["motorcar"~"^(no|private|permit)$"]($box);""" +
            """$road["motor_vehicle"~"^(no|private|permit)$"]($box);""" +
            """$road["access"~"^(no|private|permit)$"]($box);""" +
            """way["highway"][~"^($ACCESS_KEYS):conditional$"~"@"]($box);"""
    }
    val beside = stops.joinToString("") { stop ->
        val around = String.format(Locale.US, "around:%d,%.5f,%.5f", NEAR_STOP_M, stop.point.lat, stop.point.lng)
        """nwr[~"^($ACCESS_KEYS)(:conditional)?$"~"^(no|private|permit)|@"]($around);""" +
            """way["highway"="track"]($around);""" +
            """way["highway"]["surface"~"^($ROUGH_SURFACES)$"]($around);"""
    }
    return "[out:json][timeout:60];($roads$beside);out tags geom $LIMIT;"
}

private class Element(val name: String?, val tags: Map<String, String>, val points: List<GeoPoint>)

private fun parse(body: String): List<Element> {
    val root = Json.parseToJsonElement(body).asObject() ?: error("Unreadable reply")
    val elements = root["elements"].asArray() ?: error("Unreadable reply")
    if (root["remark"].asString()?.contains("error", ignoreCase = true) == true) {
        throw TemporaryException("Rule search did not finish")
    }
    fun point(element: kotlinx.serialization.json.JsonElement?): GeoPoint? {
        val o = element.asObject() ?: return null
        return GeoPoint(o["lat"].asDouble() ?: return null, o["lon"].asDouble() ?: return null)
    }
    return elements.mapNotNull { element ->
        val item = element.asObject() ?: return@mapNotNull null
        val tags = item["tags"].asObject()?.mapNotNull { (key, value) -> value.asString()?.let { key to it } }
            ?.toMap() ?: return@mapNotNull null
        val points = item["geometry"].asArray()?.mapNotNull(::point) ?: listOfNotNull(point(item))
        Element(tags["name:en"] ?: tags["name"] ?: tags["ref"], tags, points)
    }
}

/** Sorts what the map returned into roads the route runs along and things beside a stop. */
internal fun ruleElements(body: String, route: List<GeoPoint>, stops: List<Stop>): List<RuleElement> {
    val line = thinned(route, 0.05).map { it.first }
    fun onLine(p: GeoPoint) = (1 until line.size).any {
        val a = line[it - 1]
        val b = line[it]
        // Cheap box test first: a route has thousands of segments.
        p.lat >= minOf(a.lat, b.lat) - 0.001 && p.lat <= maxOf(a.lat, b.lat) + 0.001 &&
            p.lng >= minOf(a.lng, b.lng) - 0.001 && p.lng <= maxOf(a.lng, b.lng) + 0.001 &&
            offsetKm(p, a, b) <= ON_ROAD_KM
    }
    val found = parse(body).mapNotNull { element ->
        val road = element.tags["highway"]
        val name = element.name ?: road?.let { "$it road" } ?: "an unnamed place"
        // A road that only crosses the route touches it once.
        // Private drives where a ride starts or ends are no warning either.
        val along = road != null && road != "service" && element.points.filter(::onLine).let {
            it.size >= 2 && (it.size * 2 >= element.points.size || it.size >= 8) &&
                distanceKm(it.first(), it.last()) >= ON_ROAD_MIN_KM
        }
        if (along) return@mapNotNull RuleElement(name, element.tags, onRoute = true)
        // Private lanes, car parks and buildings nearby say nothing about visiting the stop.
        val rough = road == "track" || (road != null && element.tags["surface"]?.matches(ROUGH_SURFACE) == true)
        if (!rough && (road != null || !isSight(element.tags))) return@mapNotNull null
        val stop = stops.firstOrNull { stop ->
            element.points.any { distanceKm(it, stop.point) <= NEAR_STOP_M / 1000.0 }
        } ?: return@mapNotNull null
        if (rough) RuleElement(stop.name, mapOf(ROUGH_NEARBY to "yes"), near = stop.name)
        else RuleElement(name, element.tags, near = stop.name)
    }
    return found.distinct()
}

internal class OverpassRules(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val cache: PlaceCache,
    private val manager: Manager,
    private val now: () -> Long = System::currentTimeMillis,
) : RuleFinder {

    private class Reply(val body: String)

    override suspend fun find(route: List<GeoPoint>, stops: List<Stop>): Result<List<RuleElement>> =
        withContext(Dispatchers.IO) {
            try {
                val query = ruleQuery(route, stops)
                val saved = cache.read(query)?.takeIf { now() - it.savedAtMs < SAVED_FRESH_MS }?.body
                val body = saved ?: manager.run(Workers.FETCH_RULES) {
                    val request = Request.Builder()
                        .url(baseUrl.newBuilder().addPathSegments("api/interpreter").build())
                        .header("User-Agent", USER_AGENT)
                        .post(FormBody.Builder().add("data", query).build())
                        .build()
                    val reply = client.send(request)
                    if (reply.code == 429 || reply.code >= 500) throw TemporaryException("Rule search is busy")
                    check(reply.isSuccessful) { "Rule search was refused" }
                    parse(reply.body)
                    Reply(reply.body)
                }.body.also { cache.write(query, it) }
                Result.success(ruleElements(body, route, stops))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(Exception("Couldn't read the map's access rules. Rules are not checked."))
            }
        }
}
