package com.travelassistant.ui

import com.travelassistant.core.MAX_TRIPS
import com.travelassistant.core.SavedTrip

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.HelpData
import com.travelassistant.core.HelpPlace
import com.travelassistant.core.HelpStore
import com.travelassistant.core.Vehicle
import com.travelassistant.core.OfflineFiles
import com.travelassistant.core.OriginResolver
import com.travelassistant.core.PlanHolder
import com.travelassistant.core.RouteOption
import com.travelassistant.core.RoutePlanner
import com.travelassistant.core.StartKind
import com.travelassistant.core.Stop
import com.travelassistant.core.Trip
import com.travelassistant.core.TripStore
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TripUiState(
    /** What is being done, while something is. */
    val busy: String? = null,
    /** 0 to 1 while the map is being saved. */
    val progress: Float? = null,
    val message: String? = null,
    val mapBytes: Long = 0,
    val roadBytes: Long = 0,
    /** How saving the help places went, or is going. */
    val helpNote: String? = null,
)

/** The way to a help place. [option] is null while it is being found or if it can't be. */
data class HelpRoute(
    val name: String,
    val point: GeoPoint,
    val option: RouteOption? = null,
    val message: String? = null,
)

private val HOME_FALLBACKS =
    setOf(StartKind.HOME_NO_PERMISSION, StartKind.HOME_LOCATION_OFF, StartKind.HOME_NO_FIX)

private object NoHelp : HelpStore {
    override val help = MutableStateFlow(HelpData())
    override suspend fun download(lines: List<List<GeoPoint>>) = Result.success(0)
}

class TripViewModel(
    private val store: TripStore,
    private val planner: RoutePlanner,
    private val files: OfflineFiles,
    private val resolver: OriginResolver,
    private val planFrom: PlanHolder,
    private val helpStore: HelpStore = NoHelp,
) : ViewModel() {

    val help: StateFlow<HelpData> = helpStore.help

    var route by mutableStateOf<HelpRoute?>(null)
        private set
    private var routeJob: Job? = null

    val trip: StateFlow<Trip> = store.trip
    val mapPath: String get() = files.mapPath

    val saved: StateFlow<List<SavedTrip>> = store.saved

    fun open(id: String) {
        if (_state.value.busy != null) return
        closeRoute()
        _state.update { it.copy(message = null, helpNote = null) }
        store.open(id)
    }

    fun rename(id: String, name: String) = store.rename(id, name)

    fun delete(id: String) {
        if (_state.value.busy == null) store.delete(id)
    }

    fun setRoundTrip(on: Boolean) = change { it.copy(roundTrip = on) }

    private val _state = MutableStateFlow(TripUiState(mapBytes = files.mapBytes(), roadBytes = files.roadBytes()))
    val state: StateFlow<TripUiState> = _state.asStateFlow()

    fun add(stop: Stop) = change { it.add(stop) }

    /** [corridor] is the road help places are looked for along, even when [road] can't be saved. */
    fun saveDrive(
        start: Stop,
        through: List<Stop>,
        destination: Stop,
        road: List<GeoPoint>,
        corridor: List<List<GeoPoint>> = listOf(road),
        roundTrip: Boolean = false,
    ) {
        if (_state.value.busy != null) return
        val dropped = store.save(store.trip.value.replacedBy(start, through, destination, road, roundTrip))
        _state.update { s ->
            s.copy(message = dropped?.let { "$MAX_TRIPS trips are kept, so the oldest, $it, was removed." })
        }
        saveHelp(corridor)
    }

    /** Looks again for help places along the saved trip. */
    fun updateHelp() {
        val trip = store.trip.value
        val road = trip.line.ifEmpty { trip.legs.flatMap { it.points } }
            .ifEmpty { listOfNotNull(trip.from?.point) + trip.stops.map { it.point } }
        if (road.isNotEmpty()) saveHelp(listOf(road))
    }

    private fun saveHelp(lines: List<List<GeoPoint>>) {
        _state.update { it.copy(helpNote = "Saving petrol bunks, puncture shops and mechanics...") }
        viewModelScope.launch {
            val note = helpStore.download(lines).fold(
                { count -> "$count help places saved for use without internet." },
                { it.message },
            )
            _state.update { it.copy(helpNote = note) }
        }
    }

    /** Uses the server if it can be reached, or the road file on the phone. */
    fun directions(from: GeoPoint, to: HelpPlace, vehicle: Vehicle) {
        routeJob?.cancel()
        route = HelpRoute(to.name, to.point, message = "Finding the way...")
        routeJob = viewModelScope.launch {
            val option = planner.plan(from, to.point, vehicle).getOrNull()?.options?.firstOrNull()
            route = HelpRoute(
                to.name, to.point, option,
                message = if (option == null) {
                    "No turn-by-turn way without internet or a road file for this area. Use the distance and direction."
                } else {
                    "${Math.round(option.km * 10) / 10.0} km by road"
                },
            )
        }
    }

    fun closeRoute() {
        routeJob?.cancel()
        route = null
    }

    fun clearStart() = change { it.withoutStart() }

    fun remove(index: Int) = change { it.remove(index) }

    fun moveUp(index: Int) = change { it.moveUp(index) }

    private fun change(edit: (Trip) -> Trip) {
        if (_state.value.busy != null) return
        _state.update { it.copy(message = null) }
        store.update(edit)
    }

    /**
     * Saves a route for each leg, then the map around them. Call only from a user tap, after the
     * location questions have been answered.
     */
    fun saveForOffline(permissionGranted: Boolean, locationOn: Boolean) {
        val stops = store.trip.value.stops
        if (stops.isEmpty() || _state.value.busy != null) return
        val chosenStart = store.trip.value.from?.point
        _state.update { it.copy(busy = "Finding your position...", message = null) }
        viewModelScope.launch {
            try {
                val origin = if (chosenStart == null) {
                    resolver.resolve(planFrom.from.value, permissionGranted, locationOn)
                } else {
                    null
                }
                // A route and map saved from a guessed start would be useless on the road.
                if (origin != null && origin.kind in HOME_FALLBACKS) {
                    _state.update {
                        it.copy(
                            message = "Your position couldn't be read, so nothing was changed. Turn location on " +
                                "and try again, or choose a town under Plan from.",
                        )
                    }
                    return@launch
                }
                val vehicle = resolver.preferences().vehicle
                val legs = mutableListOf<RouteOption>()
                val startPoint = chosenStart ?: checkNotNull(origin).point
                var from = startPoint
                for ((index, stop) in stops.withIndex()) {
                    _state.update { it.copy(busy = "Planning leg ${index + 1} of ${stops.size}...") }
                    // The route that keeps out of town is the one saved.
                    val plan = planner.plan(from, stop.point, vehicle).getOrNull() ?: break
                    legs += plan.options[plan.quieter ?: 0]
                    from = stop.point
                }
                val before = store.trip.value
                if (legs.size < stops.size && before.legs.size == stops.size) {
                    _state.update { it.copy(message = "Not every route could be planned, so the saved trip was kept.") }
                    return@launch
                }
                val planned = before.copy(start = startPoint, legs = legs)

                _state.update { it.copy(busy = "Saving the map...", progress = 0f) }
                files.saveMap(planned.area()) { done -> _state.update { it.copy(progress = done) } }
                    .onSuccess {
                        store.update { planned.copy(mapAround = planned.area()) }
                        val note = if (legs.size < stops.size) {
                            "The map is saved, but not every route could be planned."
                        } else {
                            "Saved. This trip now opens without a connection."
                        }
                        _state.update { it.copy(message = note) }
                    }
                    .onFailure { e ->
                        // Keep a complete older trip; otherwise the new routes are still worth having.
                        if (before.legs.size < stops.size) store.update { planned }
                        _state.update { it.copy(message = e.message) }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = "Couldn't save the trip. Please try again.") }
            } finally {
                _state.update { it.copy(busy = null, progress = null, mapBytes = files.mapBytes()) }
            }
        }
    }

    fun importRoads(source: () -> InputStream) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = "Copying the road file...", message = null) }
        viewModelScope.launch {
            val result = files.importRoads(source)
            _state.update {
                it.copy(
                    busy = null,
                    message = result.exceptionOrNull()?.message ?: "Road file imported. Routes now work offline there.",
                    roadBytes = files.roadBytes(),
                )
            }
        }
    }
}
