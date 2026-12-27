package com.travelassistant.data

import kotlinx.serialization.json.JsonPrimitive

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.TemporaryException
import com.travelassistant.core.Vehicle
import com.travelassistant.core.Via
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal class RoadLeg(val km: Double, val minutes: Int)

internal class ValhallaRoute(
    val km: Double,
    val minutes: Int,
    val points: List<GeoPoint>,
    /** The same line in Valhalla's compact form. */
    val shape: String,
    val steps: List<String>,
    val maneuvers: List<Maneuver> = emptyList(),
)

/** One stretch of road along a route. [density] runs from 0 (open country) to 15 (city centre). */
internal class RoadEdge(val km: Double, val density: Int, val roadClass: String, val rough: Boolean = false)

/** A car that may take unpaved roads and tracks: not a Valhalla name, and sent as "auto". */
private const val ROUGH = "auto_rough"

internal fun costing(vehicle: Vehicle) = when (vehicle) {
    Vehicle.CAR -> "auto"
    Vehicle.ROUGH -> ROUGH
    Vehicle.BIKE -> "motorcycle"
    Vehicle.SCOOTY -> "motor_scooter"
}

private fun sent(costing: String) = if (costing == ROUGH) "auto" else costing

/** A scooty's comfortable top speed; the server's default is much lower. */
private const val SCOOTER_TOP_KMH = 60

/** About 400 m. Three such squares fit the public server's limit on their total edge length. */
private const val AVOID_HALF_SIDE = 0.0035

/** Requests in Valhalla's own JSON, shared by the public server and the on-phone engine. */
internal object ValhallaJson {

    private fun JsonObjectBuilder.points(name: String, points: List<GeoPoint>) =
        putJsonArray(name) {
            points.forEach { p ->
                addJsonObject {
                    put("lat", p.lat)
                    put("lon", p.lng)
                }
            }
        }

    private fun JsonObjectBuilder.costing(costing: String, extra: Map<String, Double>) {
        put("costing", sent(costing))
        putJsonObject("costing_options") {
            putJsonObject(sent(costing)) {
                if (costing == "motor_scooter") put("top_speed", SCOOTER_TOP_KMH)
                // Unpaved roads and tracks are only for a 4x4 that asked for them.
                if (costing == ROUGH) put("use_tracks", 0.5) else {
                    put("exclude_unpaved", true)
                    put("use_tracks", 0)
                }
                extra.forEach { (key, value) -> put(key, value) }
            }
        }
    }

    fun route(
        points: List<GeoPoint>,
        costing: String,
        options: Map<String, Double> = emptyMap(),
        alternates: Int = 0,
    ): JsonObject = buildJsonObject {
        putJsonArray("locations") {
            points.forEachIndexed { index, p ->
                addJsonObject {
                    put("lat", p.lat)
                    put("lon", p.lng)
                    // A middle point only steers the road; it is not a stop.
                    if (index > 0 && index < points.lastIndex) put("type", "through")
                }
            }
        }
        costing(costing, options)
        if (alternates > 0) put("alternates", alternates)
        put("units", "kilometers")
    }

    fun via(from: GeoPoint, to: GeoPoint, via: List<Via>, costing: String): JsonObject = buildJsonObject {
        putJsonArray("locations") {
            (listOf(Via(from, true)) + via + Via(to, true)).forEach { place ->
                addJsonObject {
                    put("lat", place.point.lat)
                    put("lon", place.point.lng)
                    // Turning round is allowed at a stop, not at a point that only steers.
                    put("type", if (place.isStop) "break" else "through")
                }
            }
        }
        costing(costing, emptyMap())
        put("units", "kilometers")
    }

    /** A route that keeps out of a small square around each of [areas]. */
    fun avoiding(from: GeoPoint, to: GeoPoint, costing: String, areas: List<GeoPoint>): JsonObject {
        val plain = route(listOf(from, to), costing)
        val squares = buildJsonArray {
            areas.forEach { centre ->
                addJsonArray {
                    // Longitude first, and the ring closed, as the server expects.
                    for ((east, north) in listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1, -1 to -1)) {
                        addJsonArray {
                            add(centre.lng + east * AVOID_HALF_SIDE)
                            add(centre.lat + north * AVOID_HALF_SIDE)
                        }
                    }
                }
            }
        }
        return JsonObject(plain + ("exclude_polygons" to squares))
    }

    fun matrix(origin: GeoPoint, targets: List<GeoPoint>, costing: String): JsonObject = buildJsonObject {
        points("sources", listOf(origin))
        points("targets", targets)
        costing(costing, emptyMap())
        put("units", "kilometers")
    }

    fun locate(points: List<GeoPoint>): JsonObject = buildJsonObject {
        points("locations", points)
        put("costing", "auto")
        put("verbose", false)
    }

    fun trace(shape: String, costing: String): JsonObject = buildJsonObject {
        put("encoded_polyline", shape)
        put("costing", sent(costing))
        put("shape_match", "map_snap")
        putJsonObject("filters") {
            put("action", "include")
            putJsonArray("attributes") {
                add("edge.length")
                add("edge.road_class")
                add("edge.density")
                add("edge.unpaved")
                add("edge.use")
            }
        }
    }

    fun parseRoutes(reply: String): List<ValhallaRoute> {
        val root = Json.parseToJsonElement(reply).asObject() ?: error("Unreadable reply")
        val trips = listOfNotNull(root["trip"].asObject()) +
            root["alternates"].asArray().orEmpty().mapNotNull { it.asObject()?.get("trip").asObject() }
        check(trips.isNotEmpty()) { "Reply had no route" }
        return trips.map { trip ->
            val summary = trip["summary"].asObject() ?: error("Unreadable reply")
            val legs = trip["legs"].asArray().orEmpty().mapNotNull { it.asObject() }
            val points = legs.flatMap { decodeShape(it["shape"].asString().orEmpty()) }
            ValhallaRoute(
                km = summary["length"].asDouble() ?: error("Unreadable reply"),
                minutes = ((summary["time"].asDouble() ?: error("Unreadable reply")) / 60).roundToInt(),
                points = points,
                shape = if (legs.size == 1) legs[0]["shape"].asString().orEmpty() else encodeShape(points),
                steps = legs.flatMap { leg ->
                    leg["maneuvers"].asArray().orEmpty().mapNotNull { maneuver ->
                        val step = maneuver.asObject() ?: return@mapNotNull null
                        val text = step["instruction"].asString() ?: return@mapNotNull null
                        val km = step["length"].asDouble() ?: 0.0
                        if (km >= 0.1) "$text (${oneDecimal(km)} km)" else text
                    }
                },
                maneuvers = turns(legs),
            )
        }
    }

    /** Each turn with where it is along all the legs together. The first "start" line is not a turn. */
    private fun turns(legs: List<kotlinx.serialization.json.JsonObject>): List<Maneuver> {
        var before = 0
        return legs.flatMap { leg ->
            val at = before
            before += decodeShape(leg["shape"].asString().orEmpty()).size
            leg["maneuvers"].asArray().orEmpty().mapNotNull { element ->
                val turn = element.asObject() ?: return@mapNotNull null
                val type = turn["type"].asDouble()?.toInt() ?: return@mapNotNull null
                val index = turn["begin_shape_index"].asDouble()?.toInt() ?: return@mapNotNull null
                val text = turn["verbal_pre_transition_instruction"].asString()
                    ?: turn["instruction"].asString() ?: return@mapNotNull null
                if (type in 1..3) null else Maneuver(type, text, at + index)
            }
        }
    }

    private fun oneDecimal(value: Double) = (value * 10).roundToInt() / 10.0

    /** One entry per target, null where the server found no answer. */
    fun parseMatrix(reply: String, targets: Int): List<RoadLeg?> {
        val row = Json.parseToJsonElement(reply).asObject()?.get("sources_to_targets").asArray()
            ?.firstOrNull().asArray() ?: error("Unreadable reply")
        return (0 until targets).map { index ->
            val cell = row.getOrNull(index).asObject()
            val km = cell?.get("distance").asDouble() ?: return@map null
            val seconds = cell?.get("time").asDouble() ?: return@map null
            RoadLeg(km, (seconds / 60).roundToInt())
        }
    }

    /** Distance from each asked point to the nearest usable road, null if none was found. */
    fun parseLocate(reply: String, asked: List<GeoPoint>): List<Double?> {
        val rows = Json.parseToJsonElement(reply).asArray() ?: error("Unreadable reply")
        return asked.mapIndexed { index, point ->
            val edge = rows.getOrNull(index).asObject()?.get("edges").asArray()?.firstOrNull().asObject()
            val lat = edge?.get("correlated_lat").asDouble() ?: return@mapIndexed null
            val lng = edge?.get("correlated_lon").asDouble() ?: return@mapIndexed null
            distanceKm(point, GeoPoint(lat, lng))
        }
    }

    fun parseEdges(reply: String): List<RoadEdge> {
        val edges = Json.parseToJsonElement(reply).asObject()?.get("edges").asArray()
            ?: error("Unreadable reply")
        return edges.mapNotNull { element ->
            val edge = element.asObject() ?: return@mapNotNull null
            RoadEdge(
                km = edge["length"].asDouble() ?: return@mapNotNull null,
                density = edge["density"].asDouble()?.toInt() ?: 0,
                roadClass = edge["road_class"].asString().orEmpty(),
                rough = (edge["unpaved"] as? JsonPrimitive)?.content == "true" || edge["use"].asString() == "track",
            )
        }
    }

    /** Valhalla's polyline: six decimal places, latitude first. */
    fun decodeShape(shape: String): List<GeoPoint> {
        var index = 0
        var lat = 0L
        var lng = 0L
        fun next(): Long {
            var shift = 0
            var result = 0L
            while (index < shape.length) {
                val chunk = shape[index++].code - 63
                result = result or ((chunk and 0x1f).toLong() shl shift)
                shift += 5
                if (chunk < 0x20) break
            }
            return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        }
        val points = mutableListOf<GeoPoint>()
        while (index < shape.length) {
            lat += next()
            lng += next()
            points += GeoPoint(lat / 1e6, lng / 1e6)
        }
        return points
    }

    fun encodeShape(points: List<GeoPoint>): String {
        val text = StringBuilder()
        var lastLat = 0L
        var lastLng = 0L
        fun write(delta: Long) {
            var value = if (delta < 0) (delta shl 1).inv() else delta shl 1
            while (value >= 0x20) {
                text.append((((value and 0x1f) or 0x20) + 63).toInt().toChar())
                value = value shr 5
            }
            text.append((value + 63).toInt().toChar())
        }
        points.forEach { point ->
            val lat = Math.round(point.lat * 1e6)
            val lng = Math.round(point.lng * 1e6)
            write(lat - lastLat)
            write(lng - lastLng)
            lastLat = lat
            lastLng = lng
        }
        return text.toString()
    }
}

/** The free public Valhalla server. Replies are saved, so a repeated request is not sent again. */
internal class ValhallaClient(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val cache: PlaceCache,
    private val throttle: Throttle = Throttle(1_100),
    private val now: () -> Long = System::currentTimeMillis,
) : RouteEngine {
    override suspend fun route(
        points: List<GeoPoint>,
        costing: String,
        options: Map<String, Double>,
        alternates: Int,
    ): List<ValhallaRoute> =
        send("route", ValhallaJson.route(points, costing, options, alternates), ValhallaJson::parseRoutes)

    override suspend fun avoiding(from: GeoPoint, to: GeoPoint, costing: String, areas: List<GeoPoint>): ValhallaRoute =
        send("route", ValhallaJson.avoiding(from, to, costing, areas), ValhallaJson::parseRoutes).first()

    override suspend fun via(from: GeoPoint, to: GeoPoint, via: List<Via>, costing: String): ValhallaRoute =
        send("route", ValhallaJson.via(from, to, via, costing), ValhallaJson::parseRoutes).first()

    suspend fun matrix(origin: GeoPoint, targets: List<GeoPoint>, costing: String): List<RoadLeg?> =
        send("sources_to_targets", ValhallaJson.matrix(origin, targets, costing)) {
            ValhallaJson.parseMatrix(it, targets.size)
        }

    suspend fun carRoadGaps(points: List<GeoPoint>): List<Double?> =
        send("locate", ValhallaJson.locate(points)) { ValhallaJson.parseLocate(it, points) }

    override suspend fun edges(shape: String, costing: String): List<RoadEdge> =
        send("trace_attributes", ValhallaJson.trace(shape, costing), ValhallaJson::parseEdges)

    private suspend fun <T> send(path: String, body: JsonObject, parse: (String) -> T): T {
        val text = body.toString()
        val key = "$path $text"
        cache.read(key)
            ?.takeIf { now() - it.savedAtMs < SAVED_FRESH_MS }
            ?.let { saved -> runCatching { parse(saved.body) }.getOrNull() }
            ?.let { return it }
        val request = Request.Builder()
            .url(baseUrl.newBuilder().addPathSegment(path).build())
            .header("User-Agent", USER_AGENT)
            .post(text.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val reply = throttle.run { client.send(request) }
        if (reply.code == 429 || reply.code >= 500) throw TemporaryException("Routing is busy")
        check(reply.isSuccessful) { "Routing was refused" }
        val result = parse(reply.body)
        cache.write(key, reply.body)
        return result
    }
}
