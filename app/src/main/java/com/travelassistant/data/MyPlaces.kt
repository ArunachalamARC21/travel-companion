package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.PlaceList
import com.travelassistant.core.RouteStop
import com.travelassistant.core.Stop
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val LIST = ListSerializer(Stop.serializer())

/** One JSON file of the places the user added. */
internal class FilePlaceList(private val file: File) : PlaceList {
    private val state = MutableStateFlow(
        runCatching { Json.decodeFromString(LIST, file.readText()) }.getOrDefault(emptyList()),
    )
    override val places: StateFlow<List<Stop>> = state

    @Synchronized
    override fun update(change: (List<Stop>) -> List<Stop>) {
        state.value = change(state.value)
        try {
            file.parentFile?.mkdirs()
            file.writeText(Json.encodeToString(LIST, state.value))
        } catch (e: IOException) {
            return
        }
    }
}

/** Where [places] well off the road fall along it. */
internal fun farFrom(points: List<GeoPoint>, places: List<Stop>): List<RouteStop> {
    val line = thinned(points, 0.5)
    if (line.isEmpty()) return emptyList()
    return places.map { place ->
        val (nearest, atKm) = line.minBy { distanceKm(it.first, place.point) }
        RouteStop(place.name, "Your place", place.point, atKm, distanceKm(nearest, place.point))
    }
}

/** How far along [points] the road comes nearest to [place]. */
internal fun kmAlong(points: List<GeoPoint>, place: GeoPoint): Double =
    farFrom(points, listOf(Stop("", place))).firstOrNull()?.atKm ?: 0.0

/** The user's own places that lie beside the route, in road order. */
internal fun ownAlong(points: List<GeoPoint>, places: List<Stop>): List<RouteStop> =
    alongRoute(points, places.map { Candidate(it.name, it.name, it.point, emptyList(), "", 0.0) })
        .map { RouteStop(it.place.name, "Your place", it.place.location, it.atKm, it.offKm) }
        .sortedBy { it.atKm }
