package com.travelassistant.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
data class Stop(val name: String, val point: GeoPoint)

/** The itinerary, kept on the phone with its routes so it can be opened without a connection. */
@Serializable
data class Trip(
    val stops: List<Stop> = emptyList(),
    /** Where the saved routes start. */
    val start: GeoPoint? = null,
    /** One saved route per leg: start to first stop, then stop to stop. */
    val legs: List<RouteOption> = emptyList(),
    /** Points the area map on the phone was saved around. Empty if there is none. */
    val mapAround: List<GeoPoint> = emptyList(),
    /** The start chosen with "Save as trip". Null means wherever you are when the trip is saved. */
    val from: Stop? = null,
    /** The road as saved from the route screen, drawn until there are routes for each leg. */
    val line: List<GeoPoint> = emptyList(),
    /** True if the ride comes back the way it went, to where it started. */
    val roundTrip: Boolean = false,
) {
    /** The places passed on the way back, ending at the chosen start. Empty for a one-way trip. */
    fun returnStops(): List<Stop> =
        if (roundTrip && stops.isNotEmpty()) stops.dropLast(1).reversed() + listOfNotNull(from) else emptyList()

    /** Every point the saved map has to cover. */
    fun area(): List<GeoPoint> =
        listOfNotNull(from?.point, start) + stops.map { it.point } + legs.flatMap { it.points } + line

    /** True if all of [points] lie inside the box the saved map was cut around. */
    fun mapCovers(points: List<GeoPoint>): Boolean = mapAround.isNotEmpty() && points.all { p ->
        p.lat in mapAround.minOf { it.lat }..mapAround.maxOf { it.lat } &&
            p.lng in mapAround.minOf { it.lng }..mapAround.maxOf { it.lng }
    }

    val mapSaved: Boolean get() = stops.isNotEmpty() && mapCovers(area())

    /** Changing the stops makes the saved routes out of date. The map file stays usable. */
    private fun changed(stops: List<Stop>) =
        Trip(stops = stops, mapAround = mapAround, from = from, roundTrip = roundTrip)

    /** Replaces the trip with a planned drive: [through] in road order, ending at [destination]. */
    fun replacedBy(
        start: Stop,
        through: List<Stop>,
        destination: Stop,
        road: List<GeoPoint>,
        roundTrip: Boolean = false,
    ): Trip = Trip(
        stops = (through.filter { it.name != destination.name } + destination).distinctBy { it.name },
        mapAround = mapAround,
        from = start,
        line = road,
        roundTrip = roundTrip,
    )

    /** Forgets the chosen start, so the trip starts wherever you are. */
    fun withoutStart(): Trip = changed(stops).copy(from = null)

    fun add(stop: Stop): Trip = if (stops.any { it.name == stop.name }) this else changed(stops + stop)

    fun remove(index: Int): Trip = changed(stops.filterIndexed { i, _ -> i != index })

    fun moveUp(index: Int): Trip =
        if (index !in 1 until stops.size) this
        else changed(stops.toMutableList().apply { add(index - 1, removeAt(index)) })
}

/** The places the user added themselves, kept on the phone. */
interface PlaceList {
    val places: StateFlow<List<Stop>>
    fun update(change: (List<Stop>) -> List<Stop>)
}

/** The most trips kept. */
const val MAX_TRIPS = 15

/** One trip in the list. [savedAtMs] is when it was first saved. */
@Serializable
data class SavedTrip(val id: String, val name: String, val savedAtMs: Long, val trip: Trip)

/** [trip] is the one open now. Editing it changes its entry in [saved] rather than making another. */
interface TripStore {
    val trip: StateFlow<Trip>
    fun update(change: (Trip) -> Trip)

    /** Newest first. */
    val saved: StateFlow<List<SavedTrip>> get() = MutableStateFlow(emptyList())

    /**
     * Makes [next] the open trip. It takes the place of the open one if both go from the same start to
     * the same destination, and is otherwise listed as another. Returns the name of a trip dropped to
     * make room, or null.
     */
    fun save(next: Trip): String? {
        update { next }
        return null
    }

    fun open(id: String) {}
    fun rename(id: String, name: String) {}
    fun delete(id: String) {}
}

/** The offline map and road files on the phone. */
interface OfflineFiles {
    val mapPath: String
    /** Saves the map around [points]. Failure messages are safe to show. */
    suspend fun saveMap(points: List<GeoPoint>, progress: (Float) -> Unit): Result<Unit>
    fun mapBytes(): Long
    fun roadBytes(): Long
    /** Copies an imported road file into the app. Failure messages are safe to show. */
    suspend fun importRoads(source: () -> java.io.InputStream): Result<Unit>
}
