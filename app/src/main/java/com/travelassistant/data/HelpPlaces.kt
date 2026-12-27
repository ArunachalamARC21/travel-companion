package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.HelpData
import com.travelassistant.core.HelpKind
import com.travelassistant.core.HelpPlace
import com.travelassistant.core.HelpStore
import com.travelassistant.core.Manager
import com.travelassistant.core.TemporaryException
import com.travelassistant.core.Workers
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** How far from the road help places are kept. */
private const val HELP_KM = 5.0
private const val BOX_PIECE_KM = 25.0
private const val LIMIT = 6000

private val json = Json { ignoreUnknownKeys = true }

/** Boxes around stretches of the lines, rounded outwards so the map server doesn't learn the road. */
internal fun helpQuery(lines: List<List<GeoPoint>>): String {
    val boxes = lines.filter { it.isNotEmpty() }.flatMap { line ->
        if (line.size < 2) listOf(line) else pieces(line, BOX_PIECE_KM)
    }.map { piece ->
        val south = floor((piece.minOf { it.lat } - 0.05) * 10) / 10
        val west = floor((piece.minOf { it.lng } - 0.05) * 10) / 10
        val north = ceil((piece.maxOf { it.lat } + 0.05) * 10) / 10
        val east = ceil((piece.maxOf { it.lng } + 0.05) * 10) / 10
        String.format(Locale.US, "%.1f,%.1f,%.1f,%.1f", south, west, north, east)
    }.distinct()
    val wanted = boxes.joinToString("") { box ->
        """nwr["amenity"~"^(fuel|charging_station)$"]($box);""" +
            """nwr["shop"~"^(tyres|motorcycle_repair|car_repair)$"]($box);""" +
            """nwr["name"~"puncture|tyre",i]($box);"""
    }
    return "[out:json][timeout:60];($wanted);out center tags $LIMIT;"
}

private val TYRE_NAME = Regex("puncture|tyre", RegexOption.IGNORE_CASE)

internal fun parseHelp(body: String): List<HelpPlace> {
    val root = Json.parseToJsonElement(body).asObject() ?: error("Unreadable reply")
    val elements = root["elements"].asArray() ?: error("Unreadable reply")
    if (root["remark"].asString()?.contains("error", ignoreCase = true) == true) {
        throw TemporaryException("Help search did not finish")
    }
    return elements.distinctBy { it.asObject()?.let { o -> "${o["type"]}${o["id"]}" } }.mapNotNull { element ->
        val item = element.asObject() ?: return@mapNotNull null
        val tags = item["tags"].asObject() ?: return@mapNotNull null
        fun tag(key: String) = tags[key].asString()?.takeIf { it.isNotBlank() }
        val name = tag("name:en") ?: tag("name")
        val shop = tag("shop")
        val (kind, detail) = when {
            tag("amenity") == "fuel" -> HelpKind.PETROL to "Petrol bunk"
            tag("amenity") == "charging_station" -> HelpKind.CHARGING to "Charging point"
            shop == "tyres" || (name != null && TYRE_NAME.containsMatchIn(name)) -> HelpKind.PUNCTURE to "Tyre or puncture shop"
            shop == "motorcycle_repair" -> HelpKind.MECHANIC to "Motorcycle repair"
            shop == "car_repair" -> HelpKind.MECHANIC to "Car repair"
            else -> return@mapNotNull null
        }
        val position = item["center"].asObject() ?: item
        HelpPlace(
            kind = kind,
            name = name ?: tag("brand") ?: detail,
            detail = detail,
            point = GeoPoint(
                position["lat"].asDouble() ?: return@mapNotNull null,
                position["lon"].asDouble() ?: return@mapNotNull null,
            ),
            phone = (tag("phone") ?: tag("contact:phone") ?: tag("contact:mobile") ?: tag("mobile"))
                ?.substringBefore(';')?.trim(),
            cng = tag("fuel:cng") == "yes",
            noDiesel = tag("fuel:diesel") == "no",
        )
    }
}

internal fun nearLines(places: List<HelpPlace>, lines: List<List<GeoPoint>>): List<HelpPlace> {
    val thin = lines.filter { it.isNotEmpty() }.map { thinned(it, 0.5) }
    return places.filter { place ->
        thin.any { line ->
            if (line.size < 2) distanceKm(place.point, line.first().first) <= HELP_KM
            else (1 until line.size).any { offsetKm(place.point, line[it - 1].first, line[it].first) <= HELP_KM }
        }
    }
}

/** The closest [count] of one kind, with the straight-line distance to each. */
fun nearestHelp(places: List<HelpPlace>, from: GeoPoint, kind: HelpKind, count: Int = 3): List<Pair<HelpPlace, Double>> =
    places.filter { it.kind == kind }.map { it to distanceKm(from, it.point) }.sortedBy { it.second }.take(count)

private val COMPASS = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")

/** Which way [to] lies from [from]. */
fun compassWord(from: GeoPoint, to: GeoPoint): String {
    val east = (to.lng - from.lng) * cos(Math.toRadians(from.lat))
    val degrees = Math.toDegrees(atan2(east, to.lat - from.lat))
    return COMPASS[Math.floorMod((degrees / 45).roundToInt(), 8)]
}

internal class MapHelp(
    private val file: File,
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val manager: Manager,
    private val now: () -> Long = System::currentTimeMillis,
) : HelpStore {
    private val state = MutableStateFlow(
        runCatching { json.decodeFromString(HelpData.serializer(), file.readText()) }.getOrDefault(HelpData()),
    )
    override val help: StateFlow<HelpData> = state

    override suspend fun download(lines: List<List<GeoPoint>>): Result<Int> = withContext(Dispatchers.IO) {
        try {
            require(lines.any { it.isNotEmpty() })
            val request = Request.Builder()
                .url(baseUrl.newBuilder().addPathSegments("api/interpreter").build())
                .header("User-Agent", USER_AGENT)
                .post(FormBody.Builder().add("data", helpQuery(lines)).build())
                .build()
            val found = manager.run(Workers.FETCH_HELP) {
                val reply = client.send(request)
                if (reply.code == 429 || reply.code >= 500) throw TemporaryException("Help search is busy")
                check(reply.isSuccessful) { "Help search was refused" }
                Found(parseHelp(reply.body))
            }.places
            val data = HelpData(now(), nearLines(found, lines))
            file.parentFile?.mkdirs()
            val partial = File(file.path + ".part")
            partial.writeText(json.encodeToString(HelpData.serializer(), data))
            if (!partial.renameTo(file)) {
                file.delete()
                if (!partial.renameTo(file)) throw IOException("Not saved")
            }
            state.value = data
            Result.success(data.places.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception("Help places weren't saved. Check your connection and tap Update help places."))
        }
    }

    private class Found(val places: List<HelpPlace>)
}
