package com.travelassistant.data

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.NO_FEE
import com.travelassistant.core.TemporaryException
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val RADIUS_KM = 200.0


/** At most this many of each group come back, so one kind cannot crowd out the rest. */
private const val PER_GROUP = 900

/** Saved service replies, so that the same request is not sent twice. */
internal interface PlaceCache {
    class Entry(val body: String, val savedAtMs: Long)

    fun read(key: String): Entry?
    fun write(key: String, body: String)
}

/** Branches the map doesn't always tag as a brand. */
private val CHAINS = Regex(
    "\\b(KFC|McDonald'?s|Domino'?s|Pizza Hut|Subway|Starbucks|Caf[eé] Coffee Day|A2B|Adyar Ananda Bhavan|Saravana Bhavan|Aavin|Anjappar|Thalappakatti|Sangeetha|Annapoorna|Sri Krishna Sweets|Aryaas|Amul|Arun Ice|Baskin|Chai Kings|Barista|Burger King|Dunkin|Wow! ?Momo|KR Bakes|Ibaco)\\b",
    RegexOption.IGNORE_CASE,
)

internal class FilePlaceCache(private val directory: File) : PlaceCache {
    private fun file(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return File(directory, hash.joinToString("") { "%02x".format(it) } + ".json")
    }

    override fun read(key: String): PlaceCache.Entry? =
        try {
            file(key).takeIf { it.isFile }?.let { PlaceCache.Entry(it.readText(), it.lastModified()) }
        } catch (e: IOException) {
            null
        }

    override fun write(key: String, body: String) {
        // A failed save only means the next search asks again.
        try {
            directory.mkdirs()
            val target = file(key)
            val partial = File(directory, target.name + ".part")
            partial.writeText(body)
            if (!partial.renameTo(target)) {
                target.delete()
                partial.renameTo(target)
            }
            val oldest = System.currentTimeMillis() - SAVED_KEEP_MS
            directory.listFiles()?.filter { it.lastModified() < oldest }?.forEach { it.delete() }
        } catch (e: IOException) {
            return
        }
    }
}

internal const val SAVED_FRESH_MS = 7L * 24 * 60 * 60 * 1000
private const val SAVED_KEEP_MS = 30L * 24 * 60 * 60 * 1000

/** The search box is centred on a position rounded by up to about 8 km, so it is made larger. */

internal const val USER_AGENT = "TravelCompanion/1.0 (open-source Android app)"

private val TYPE_KEYS = listOf("waterway", "tourism", "leisure", "boundary", "natural", "amenity", "historic", "shop")

/** The groups searched for. Each is limited on its own. */
private val GROUPS = listOf(
    // Scenic spots and viewpoints.
    """nwr["waterway"~"^(waterfall|dam)$"]["name"];nwr["leisure"="nature_reserve"]["name"];""" +
        """nwr["boundary"~"^(national_park|protected_area)$"]["name"];""" +
        """nwr["tourism"~"^(viewpoint|attraction|picnic_site)$"]["name"];""",
    // Beaches and mountains.
    """nwr["natural"="beach"]["name"];nwr["natural"="peak"]["name"]["wikidata"];""",
    // Heritage.
    """nwr["historic"~"^(fort|monument|archaeological_site|palace|castle|ruins|temple)$"]["name"];""",
    // Famous temples and landmarks.
    """nwr["amenity"="place_of_worship"]["wikipedia"]["name"];nwr["tourism"="museum"]["wikipedia"]["name"];""",
)

/** A position rounded to about 11 km. Only this, or distances from it, may leave the phone. */
internal fun coarse(point: GeoPoint) =
    GeoPoint((point.lat * 10).roundToInt() / 10.0, (point.lng * 10).roundToInt() / 10.0)

/** Extra map searches for likes that the standard kinds of place don't cover. */
private val EXTRA_SEARCHES = mapOf(
    "temple" to """nwr["amenity"="place_of_worship"]["religion"="hindu"]["name"]["wikidata"];""",
    "lake" to """nwr["natural"="water"]["water"="lake"]["name"];""",
)

/** Places from OpenStreetMap through the Overpass API. */
internal class OverpassPlaces(
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val cache: PlaceCache,
    private val now: () -> Long = System::currentTimeMillis,
    private val pauseMs: Long = 1_500,
) {
    /** A damaged saved reply is treated as missing, so it gets downloaded again. */
    private fun readable(body: String, origin: GeoPoint): List<Candidate>? =
        runCatching { parse(body, origin) }.getOrNull()

    /** One request. Throws TemporaryException or IOException when trying again may help. */
    private suspend fun fetch(query: String, origin: GeoPoint): List<Candidate> {
        val request = Request.Builder()
            .url(baseUrl.newBuilder().addPathSegments("api/interpreter").build())
            .header("User-Agent", USER_AGENT)
            .post(FormBody.Builder().add("data", query).build())
            .build()
        val reply = client.send(request)
        if (reply.code == 429 || reply.code >= 500) throw TemporaryException("Place search is busy")
        check(reply.isSuccessful) { "Place search was refused" }
        val places = parse(reply.body, origin)
        cache.write(query, reply.body)
        return places
    }

    private fun query(box: Rectangle, groups: List<String>): String {
        val bounds = String.format(
            Locale.US, "%.3f,%.3f,%.3f,%.3f", box.low.lat, box.low.lng, box.high.lat, box.high.lng,
        )
        return "[out:json][timeout:40][bbox:$bounds];" +
            groups.withIndex().joinToString("") { (i, group) ->
                "($group)->.g$i;.g$i out center tags $PER_GROUP;"
            }
    }

    /**
     * Every place in a box around [routes], for picking stops. The box is rounded outwards to about
     * 11 km, so the map server does not learn the line that will be travelled.
     */
    suspend fun alongside(routes: List<List<GeoPoint>>): List<Candidate> {
        val points = routes.flatten()
        val box = Rectangle(
            // Room for the towns at either end.
            low = GeoPoint(
                floor((points.minOf { it.lat } - 0.05) * 10) / 10,
                floor((points.minOf { it.lng } - 0.05) * 10) / 10,
            ),
            high = GeoPoint(
                ceil((points.maxOf { it.lat } + 0.05) * 10) / 10,
                ceil((points.maxOf { it.lng } + 0.05) * 10) / 10,
            ),
        )
        val query = query(box, GROUPS)
        val start = points.first()
        cache.read(query)?.takeIf { now() - it.savedAtMs < SAVED_FRESH_MS }
            ?.let { readable(it.body, start) }
            ?.let { return visitable(it) }
        return visitable(fetch(query, start))
    }

    /** What a search of a wide circle found, and how many of its parts could be read. */
    class Wide(val places: List<Candidate>, val parts: Int, val read: Int) {
        val partial: Boolean get() = read < parts
    }

    /**
     * Searches a circle in separate squares of a fixed grid, nearest first, one at a time with a pause,
     * so no request is big and saved squares are never asked for again. It gives up asking after two
     * failures in a row or when time runs out, and says how much was read.
     */
    suspend fun wide(origin: GeoPoint, likes: List<String>, radiusKm: Double): Wide {
        val extra = EXTRA_SEARCHES.filterKeys { word -> likes.any { word in it.lowercase() } }.values
        val groups = GROUPS + extra
        val squares = squares(coarse(origin), radiusKm + 10)
        val found = mutableListOf<Candidate>()
        var read = 0
        var failures = 0
        var asked = 0
        val until = now() + WIDE_BUDGET_MS
        for (square in squares) {
            val query = query(square, groups)
            val saved = cache.read(query)
            val fresh = saved?.takeIf { now() - it.savedAtMs < SAVED_FRESH_MS }?.let { readable(it.body, origin) }
            var places = fresh
            if (places == null && failures < 2 && now() < until) {
                if (asked++ > 0) delay(pauseMs)
                places = try {
                    fetch(query, origin).also { failures = 0 }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures++
                    // A busy server is given a rest.
                    delay(pauseMs * 3)
                    null
                }
            }
            places = places ?: saved?.let { readable(it.body, origin) }
            if (places != null) {
                read++
                found += places
            }
        }
        if (read == 0) throw TemporaryException("Place search failed")
        return Wide(found, squares.size, read)
    }

    /** Food and local shops close to [spots]. Only positions rounded to about a kilometre are sent. */
    suspend fun eating(spots: List<GeoPoint>): Eating {
        val near = spots.map { String.format(Locale.US, "%.2f,%.2f", it.lat, it.lng) }.distinct()
        val query = "[out:json][timeout:40];" + near.withIndex().joinToString("") { (i, at) ->
            "nwr[amenity~\"^(restaurant|cafe|fast_food)$\"][name](around:3500,$at)->.f$i;.f$i out center tags 60;" +
                "nwr[shop~\"^(bakery|confectionery|pastry|tea|spices|farm|honey|chocolate)$\"][name]" +
                "(around:3500,$at)->.s$i;.s$i out center tags 20;" +
                "node[place~\"^(city|town|village)$\"][name](around:8000,$at)->.p$i;.p$i out 20;"
        }
        cache.read(query)?.takeIf { now() - it.savedAtMs < SAVED_FRESH_MS }
            ?.let { saved -> runCatching { parseEating(saved.body) }.getOrNull() }
            ?.let { return it }
        val request = Request.Builder()
            .url(baseUrl.newBuilder().addPathSegments("api/interpreter").build())
            .header("User-Agent", USER_AGENT)
            .post(FormBody.Builder().add("data", query).build())
            .build()
        val reply = client.send(request)
        check(reply.isSuccessful) { "Food search failed" }
        val found = parseEating(reply.body)
        cache.write(query, reply.body)
        return found
    }

    private fun parseEating(body: String): Eating {
        val root = Json.parseToJsonElement(body).asObject() ?: error("Unreadable reply")
        val elements = root["elements"].asArray() ?: error("Unreadable reply")
        if (root["remark"].asString()?.contains("error", ignoreCase = true) == true) {
            throw TemporaryException("Food search did not finish")
        }
        val places = mutableListOf<Eatery>()
        val towns = mutableListOf<TownPoint>()
        for (element in elements) {
            val item = element.asObject() ?: continue
            val tags = item["tags"].asObject() ?: continue
            val name = tags["name:en"].asString() ?: tags["name"].asString() ?: continue
            val position = item["center"].asObject() ?: item
            val point = GeoPoint(position["lat"].asDouble() ?: continue, position["lon"].asDouble() ?: continue)
            if ("place" in tags) {
                towns += TownPoint(name, point)
                continue
            }
            // A brand tag marks a chain.
            if ("brand" in tags || "brand:wikidata" in tags || CHAINS.containsMatchIn(name)) continue
            val shop = tags["shop"].asString()
            val kind = shop ?: tags["amenity"].asString() ?: continue
            places += Eatery(
                name, kind.replace('_', ' ').replaceFirstChar { it.uppercase() }, point,
                tags["opening_hours"].asString(), shop != null,
            )
        }
        return Eating(places.distinctBy { it.name to it.point }, towns.distinctBy { it.name })
    }

    private fun visitable(places: List<Candidate>) = places.filterNot { NOISE.containsMatchIn(it.name) }

    /** Throws on a reply that is not usable. Distances are measured from the exact position. */
    private fun parse(body: String, origin: GeoPoint): List<Candidate> {
        val root = Json.parseToJsonElement(body).asObject() ?: error("Unreadable reply")
        val elements = root["elements"].asArray() ?: error("Unreadable reply")
        // Overpass reports its own time and memory limits this way, with HTTP 200.
        if (root["remark"].asString()?.contains("error", ignoreCase = true) == true) {
            throw TemporaryException("Place search did not finish")
        }
        // A place can be in more than one group.
        return elements.distinctBy { it.asObject()?.let { o -> "${o["type"]}${o["id"]}" } }.mapNotNull { element ->
            val item = element.asObject() ?: return@mapNotNull null
            val tags = item["tags"].asObject() ?: return@mapNotNull null
            // Shops and branches of chains are never offered as places to visit.
            if ("shop" in tags || "brand" in tags) return@mapNotNull null
            val name = tags["name:en"].asString() ?: tags["name"].asString() ?: return@mapNotNull null
            if (CHAINS.containsMatchIn(name)) return@mapNotNull null
            val position = item["center"].asObject() ?: item
            val point = GeoPoint(
                position["lat"].asDouble() ?: return@mapNotNull null,
                position["lon"].asDouble() ?: return@mapNotNull null,
            )
            Candidate(
                id = "${item["type"].asString()}/${item["id"].asDouble()?.toLong() ?: return@mapNotNull null}",
                name = name,
                location = point,
                types = TYPE_KEYS.mapNotNull { key ->
                    tags[key].asString()?.let { if (key == "historic") "historic $it" else it }
                },
                // Well-known places tend to be named in many languages.
                fame = tags.keys.count { it.startsWith("name:") } +
                    (if ("wikipedia" in tags) 5 else 0) + (if ("heritage" in tags) 3 else 0),
                notable = "wikipedia" in tags,
                address = listOf("addr:city", "addr:district", "addr:state")
                    .mapNotNull { tags[it].asString() }.joinToString(", "),
                distanceKm = distanceKm(origin, point),
                fee = tags["charge"].asString() ?: NO_FEE.takeIf { tags["fee"].asString() == "no" },
                hours = tags["opening_hours"].asString(),
            )
        }
    }
}

private const val SQUARE_DEGREES = 3.0
private const val WIDE_BUDGET_MS = 75_000L

/** The grid squares that touch a circle, nearest first. The grid is fixed, so saved squares are reused. */
internal fun squares(centre: GeoPoint, radiusKm: Double): List<Rectangle> {
    val box = boundingBox(centre, radiusKm)
    fun start(value: Double) = floor(value / SQUARE_DEGREES).toInt()
    val all = (start(box.low.lat)..start(box.high.lat)).flatMap { y ->
        (start(box.low.lng)..start(box.high.lng)).map { x ->
            Rectangle(
                GeoPoint(y * SQUARE_DEGREES, x * SQUARE_DEGREES),
                GeoPoint((y + 1) * SQUARE_DEGREES, (x + 1) * SQUARE_DEGREES),
            )
        }
    }
    fun away(square: Rectangle) = distanceKm(
        centre,
        GeoPoint(
            centre.lat.coerceIn(square.low.lat, square.high.lat),
            centre.lng.coerceIn(square.low.lng, square.high.lng),
        ),
    )
    return all.filter { away(it) <= radiusKm }.sortedBy(::away)
}
