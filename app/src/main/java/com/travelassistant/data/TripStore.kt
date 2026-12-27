package com.travelassistant.data

import com.travelassistant.core.MAX_TRIPS
import com.travelassistant.core.SavedTrip
import com.travelassistant.core.Trip
import com.travelassistant.core.TripStore
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val json = Json { ignoreUnknownKeys = true }

@Serializable
private data class Library(val openId: String? = null, val trips: List<SavedTrip> = emptyList())

/**
 * The open trip in [file] and every saved one in trips.json beside it. A missing or damaged file means
 * an empty trip.
 */
internal class FileTripStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) : TripStore {
    private val libraryFile = File(file.parentFile, "trips.json")
    private val state = MutableStateFlow(
        runCatching { json.decodeFromString(Trip.serializer(), file.readText()) }.getOrDefault(Trip()),
    )
    private var library =
        runCatching { json.decodeFromString(Library.serializer(), libraryFile.readText()) }.getOrDefault(Library())
    private val list = MutableStateFlow(library.trips)
    override val trip: StateFlow<Trip> = state
    override val saved: StateFlow<List<SavedTrip>> = list

    init {
        // The trip from before there was a list is kept as its first entry.
        if (!libraryFile.exists() && state.value.stops.isNotEmpty()) add(state.value)
    }

    @Synchronized
    override fun update(change: (Trip) -> Trip) {
        val next = change(state.value)
        show(next)
        val open = library.trips.firstOrNull { it.id == library.openId }
        if (open != null) {
            keep(library.copy(trips = library.trips.map { if (it.id == open.id) it.copy(trip = next) else it }))
        } else if (next.stops.isNotEmpty()) {
            add(next)
        }
    }

    @Synchronized
    override fun save(next: Trip): String? {
        val open = library.trips.firstOrNull { it.id == library.openId }?.trip
        val same = open != null && open.from?.name == next.from?.name &&
            open.stops.lastOrNull()?.name == next.stops.lastOrNull()?.name
        if (same) {
            update { next }
            return null
        }
        show(next)
        return add(next)
    }

    @Synchronized
    override fun open(id: String) {
        val found = library.trips.firstOrNull { it.id == id } ?: return
        // There is one map file, and it covers whatever was saved last.
        show(found.trip.copy(mapAround = state.value.mapAround))
        keep(library.copy(openId = id))
    }

    @Synchronized
    override fun rename(id: String, name: String) {
        if (name.isBlank()) return
        keep(library.copy(trips = library.trips.map { if (it.id == id) it.copy(name = name.trim()) else it }))
    }

    @Synchronized
    override fun delete(id: String) {
        if (library.openId == id) show(Trip(mapAround = state.value.mapAround))
        keep(Library(library.openId.takeUnless { it == id }, library.trips.filterNot { it.id == id }))
    }

    private fun add(next: Trip): String? {
        val entry = SavedTrip(UUID.randomUUID().toString(), next.stops.lastOrNull()?.name ?: "Trip", now(), next)
        val all = listOf(entry) + library.trips
        keep(Library(entry.id, all.take(MAX_TRIPS)))
        // Newest first, so what falls off the end is the oldest.
        return all.getOrNull(MAX_TRIPS)?.name
    }

    private fun show(next: Trip) {
        state.value = next
        write(file, json.encodeToString(Trip.serializer(), next))
    }

    private fun keep(next: Library) {
        library = next
        list.value = next.trips
        write(libraryFile, json.encodeToString(Library.serializer(), next))
    }

    private fun write(target: File, text: String) {
        try {
            target.parentFile?.mkdirs()
            val partial = File(target.path + ".part")
            partial.writeText(text)
            if (!partial.renameTo(target)) {
                target.delete()
                partial.renameTo(target)
            }
        } catch (e: IOException) {
            return
        }
    }
}
