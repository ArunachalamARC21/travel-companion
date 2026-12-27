package com.travelassistant.ui

import com.travelassistant.data.mustVisit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.travelassistant.core.Drive
import com.travelassistant.core.Extras
import com.travelassistant.core.PlanFrom
import com.travelassistant.core.RouteOption
import com.travelassistant.core.RouteStop
import com.travelassistant.data.farFrom
import com.travelassistant.data.viaPoints
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.Origin
import com.travelassistant.core.OriginResolver
import com.travelassistant.core.PlanHolder
import com.travelassistant.core.RuleElement
import com.travelassistant.core.RuleFinder
import com.travelassistant.core.PlaceList
import com.travelassistant.core.RideSettings
import com.travelassistant.core.RideStore
import com.travelassistant.core.Stop
import com.travelassistant.data.ownAlong
import com.travelassistant.core.PreferencesRepository
import com.travelassistant.core.RoutePlan
import com.travelassistant.core.RoutePlanner
import com.travelassistant.core.TownSearch
import com.travelassistant.core.Vehicle
import com.travelassistant.core.Workers
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Destination(val name: String, val point: GeoPoint, val detail: String = "")

private const val SUGGESTED_OFF_KM = 1.0

data class RoutesUiState(
    val destination: Destination? = null,
    val loading: Boolean = false,
    val plan: RoutePlan? = null,
    /** Which of the plan's routes is shown in detail. */
    val selected: Int = 0,
    val error: String? = null,
    val origin: Origin? = null,
    val startedAtMs: Long = 0,
    val vehicle: Vehicle = Vehicle.SCOOTY,
    /** Names of the places ticked, and of those the drive shown goes through. */
    val ticked: Set<String> = emptySet(),
    val applied: Set<String> = emptySet(),
    /** The road through the applied places. Null when there are none. */
    val drive: Drive? = null,
    val recalculating: Boolean = false,
    val driveError: String? = null,
    /** The town the trip starts from, or null when it starts where the phone is. */
    val startTown: String? = null,
    /** The user's own places beside the shown route. */
    val mine: List<RouteStop> = emptyList(),
    /** Access tags from the map. Null until read, or if they couldn't be. */
    val ruleElements: List<RuleElement>? = null,
    val ruleError: String? = null,
    /** Places added with "Add to trip", which stay in the ride however often it is planned. */
    val included: Set<String> = emptySet(),
) {
    val option: RouteOption? get() = plan?.options?.getOrNull(selected)

    /** The ticked places in the order they are passed. */
    val chosen: List<RouteStop>
        get() = (option?.let {
            it.startPlaces + it.famous + it.stops + it.endPlaces +
                destination?.let { to -> mustVisit(to.name, to.point, it.km) }.orEmpty()
        }.orEmpty() + mine)
            .filter { it.name in ticked }.distinctBy { it.name }.sortedBy { it.atKm }
}

private object NoPlaces : PlaceList {
    override val places = MutableStateFlow(emptyList<Stop>())
    override fun update(change: (List<Stop>) -> List<Stop>) = Unit
}

private class MemoryRide : RideStore {
    override val ride = MutableStateFlow(RideSettings())
    override fun update(change: (RideSettings) -> RideSettings) {
        ride.value = change(ride.value)
    }
}

class RoutesViewModel(
    private val planner: RoutePlanner,
    private val resolver: OriginResolver,
    private val planHolder: PlanHolder,
    private val towns: TownSearch,
    private val preferencesRepository: PreferencesRepository,
    private val manager: Manager = Manager(),
    private val now: () -> Long = System::currentTimeMillis,
    private val myPlaces: PlaceList = NoPlaces,
    private val rideStore: RideStore = MemoryRide(),
    private val ruleFinder: RuleFinder = RuleFinder { _, _ -> Result.success(emptyList()) },
) : ViewModel() {

    private val _state = MutableStateFlow(RoutesUiState())
    val state: StateFlow<RoutesUiState> = _state.asStateFlow()

    private val _search = MutableStateFlow(TownSearchState())
    val search: StateFlow<TownSearchState> = _search.asStateFlow()

    val extras: StateFlow<Extras> = planHolder.extras

    private var job: Job? = null
    private var driveJob: Job? = null
    private var ruleJob: Job? = null

    private val _usualSpots = MutableStateFlow(emptyList<String>())
    val usualSpots: StateFlow<List<String>> = _usualSpots.asStateFlow()

    /** The user's figures for the ride. */
    val ride: StateFlow<RideSettings> = rideStore.ride

    fun updateRide(change: (RideSettings) -> RideSettings) = rideStore.update(change)

    /** Everything saved by the user, for the list they can remove from. */
    val saved: StateFlow<List<Stop>> = myPlaces.places

    init {
        viewModelScope.launch { myPlaces.places.collect { showMine() } }
        viewModelScope.launch {
            preferencesRepository.preferences.collect { prefs ->
                _usualSpots.value = prefs.usualSpots
                _state.update { it.copy(vehicle = prefs.vehicle) }
            }
        }
        // "From" and the switches can also be changed on the other tab.
        viewModelScope.launch {
            combine(planHolder.from, planHolder.extras, ::Pair).drop(1).collect { clear() }
        }
    }

    private fun showMine() = _state.update {
        val points = it.option?.points.orEmpty()
        val saved = myPlaces.places.value
        val near = ownAlong(points, saved)
        // One added to the ride counts however far off the road it is.
        val far = saved.filter { place -> place.name in it.included && near.none { n -> n.name == place.name } }
        it.copy(mine = (near + farFrom(points, far)).sortedBy { stop -> stop.atKm })
    }

    /** Puts a place in the ride: its road, times, saved trip and Maps link. */
    fun include(name: String) {
        _state.update { it.copy(included = it.included + name, ticked = it.ticked + name) }
        showMine()
        recalculate()
    }

    /** Takes a place out of the ride again. */
    fun exclude(name: String) {
        _state.update { it.copy(included = it.included - name, ticked = it.ticked - name) }
        showMine()
        recalculate()
    }

    /** Saves a place found on the map. */
    fun addPlace(place: PlanFrom.Town) = myPlaces.update { list ->
        if (list.any { it.name == place.name }) list else list + Stop(place.name, place.point)
    }

    fun removePlace(name: String) {
        myPlaces.update { list -> list.filterNot { it.name == name } }
        _state.update { it.copy(ticked = it.ticked - name, included = it.included - name) }
    }

    /** Each search dialog starts empty. */
    fun resetSearch() {
        _search.value = TownSearchState()
    }

    /** Typing only changes the text. Nothing is sent until [submit]. */
    fun type(query: String) = _search.update { it.copy(query = query) }

    fun submit() {
        val query = _search.value.query.trim()
        if (query.isEmpty() || _search.value.searching) return
        _search.update { it.copy(searching = true, message = null, results = emptyList()) }
        viewModelScope.launch {
            try {
                val found = manager.run(Workers.SEARCH_TOWN) { towns.search(query, anyPlace = true) }
                _search.update {
                    it.copy(results = found, message = if (found.isEmpty()) "Nothing in India by that name." else null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _search.update { it.copy(message = "Search didn't work. Check your connection.") }
            } finally {
                _search.update { it.copy(searching = false) }
            }
        }
    }

    /** Fills "To" from a usual spot: a saved place of that name, or else the map's first answer. */
    fun openSpot(name: String) {
        if (_search.value.searching) return
        myPlaces.places.value.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?.let { return open(Destination(it.name, it.point)) }
        _search.value = TownSearchState(searching = true)
        viewModelScope.launch {
            val problem = try {
                val found = manager.run(Workers.SEARCH_TOWN) { towns.search(name, anyPlace = true) }.firstOrNull()
                found?.let { open(Destination(it.name, it.point, it.detail)) }
                if (found == null) "Couldn't find $name on the map. Tap Where to? to search." else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Search didn't work. Check your connection."
            }
            if (problem != null) {
                _search.value = TownSearchState()
                _state.update { it.copy(error = problem) }
            }
        }
    }

    fun open(destination: Destination) {
        _search.value = TownSearchState()
        clear(destination)
    }

    /** Drops routes that no longer match what was asked for. */
    fun clear(destination: Destination? = _state.value.destination) {
        job?.cancel()
        driveJob?.cancel()
        ruleJob?.cancel()
        _state.value = RoutesUiState(
            destination = destination, vehicle = _state.value.vehicle, included = _state.value.included,
        )
    }

    /** Shows another route, with its suggested stops ticked. */
    fun select(index: Int) {
        val option = _state.value.plan?.options?.getOrNull(index) ?: return
        if (index == _state.value.selected) return
        _state.update {
            it.copy(
                selected = index, ticked = suggested(option) + it.included, drive = null, applied = emptySet(),
            )
        }
        showMine()
        recalculate()
    }

    fun tick(name: String) = _state.update {
        if (name in it.ticked) it.copy(ticked = it.ticked - name, included = it.included - name)
        else it.copy(ticked = it.ticked + name)
    }

    /** Reads the map's access tags for the shown road and the ticked places. */
    private fun loadRules() {
        ruleJob?.cancel()
        val now = _state.value
        val option = now.option ?: return
        val destination = now.destination ?: return
        val stops = now.chosen.map { Stop(it.name, it.point) } + Stop(destination.name, destination.point)
        _state.update { it.copy(ruleElements = null, ruleError = null) }
        ruleJob = viewModelScope.launch {
            ruleFinder.find(now.drive?.points ?: option.points, stops)
                .onSuccess { found -> _state.update { it.copy(ruleElements = found) } }
                .onFailure { e -> _state.update { it.copy(ruleError = e.message) } }
        }
    }

    /** Works out the road through the ticked places. */
    fun recalculate() {
        val now = _state.value
        val option = now.option ?: return
        val origin = now.origin ?: return
        val destination = now.destination ?: return
        val ticked = now.ticked
        val chosen = now.chosen
        driveJob?.cancel()
        ruleJob?.cancel()
        if (chosen.isEmpty()) {
            _state.update { it.copy(drive = null, applied = ticked, recalculating = false, driveError = null) }
            loadRules()
            return
        }
        _state.update { it.copy(recalculating = true, driveError = null) }
        driveJob = viewModelScope.launch {
            planner.drive(origin.point, destination.point, now.vehicle, viaPoints(option, chosen))
                .onSuccess { drive ->
                    _state.update { it.copy(drive = drive, applied = ticked, recalculating = false) }
                    loadRules()
                }
                .onFailure { e ->
                    _state.update { it.copy(recalculating = false, driveError = e.message) }
                    loadRules()
                }
        }
    }

    /**
     * Only checked places near the road start ticked. A map entry with no details is never ticked for
     * you, and places far off can be far up a side road.
     */
    private fun suggested(option: RouteOption) =
        option.famous.filter { it.why != null && it.offKm <= SUGGESTED_OFF_KM }
            .map { it.name }.toSet()

    fun chooseExtras(extras: Extras) {
        planHolder.extras.value = extras
    }

    fun chooseVehicle(vehicle: Vehicle) {
        if (vehicle == _state.value.vehicle) return
        clear()
        _state.update { it.copy(vehicle = vehicle) }
        viewModelScope.launch {
            runCatching {
                preferencesRepository.save(preferencesRepository.preferences.first().copy(vehicle = vehicle))
            }
        }
    }

    /** Call only from a user tap, after the location questions have been answered. */
    fun find(permissionGranted: Boolean, locationOn: Boolean) {
        val destination = _state.value.destination ?: return
        if (_state.value.loading) return
        val vehicle = _state.value.vehicle
        driveJob?.cancel()
        ruleJob?.cancel()
        _state.value = RoutesUiState(
            destination = destination,
            loading = true,
            startedAtMs = now(),
            vehicle = vehicle,
            startTown = (planHolder.from.value as? PlanFrom.Town)?.name,
            included = _state.value.included,
        )
        job = viewModelScope.launch {
            try {
                val origin = resolver.resolve(planHolder.from.value, permissionGranted, locationOn)
                _state.update { it.copy(origin = origin) }
                planner.plan(origin.point, destination.point, vehicle, planHolder.extras.value)
                    .onSuccess { plan ->
                        val selected = plan.quieter ?: 0
                        val ticked = suggested(plan.options[selected])
                        _state.update { it.copy(plan = plan, selected = selected, ticked = ticked + it.included) }
                        showMine()
                        recalculate()
                    }
                    .onFailure { e -> _state.update { it.copy(error = e.message) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = "Couldn't get routes. Please try again.") }
            }
            _state.update { it.copy(loading = false) }
        }
    }
}
