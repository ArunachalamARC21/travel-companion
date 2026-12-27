package com.travelassistant

import com.travelassistant.companion.Phase
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.NamedPlace
import com.travelassistant.core.mapsLinks
import com.travelassistant.ui.GuideScreen
import com.travelassistant.ui.openInMaps
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateOf
import com.travelassistant.companion.TalkScreen
import com.travelassistant.ui.LocalCompanion
import com.travelassistant.ui.LocalTalk
import android.content.Intent
import android.os.Bundle
import java.lang.ref.WeakReference
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import com.travelassistant.core.current
import com.travelassistant.core.garage
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.travelassistant.core.Stop
import com.travelassistant.ui.AppShell
import com.travelassistant.ui.Destination
import com.travelassistant.ui.MapLine
import com.travelassistant.ui.MapStop
import com.travelassistant.ui.PlanFromViewModel
import com.travelassistant.ui.LocalOpenProfile
import com.travelassistant.ui.LocalEating
import com.travelassistant.ui.LocalWeather
import com.travelassistant.ui.travelDate
import com.travelassistant.ui.ProfileScreen
import com.travelassistant.ui.SetupScreen
import com.travelassistant.core.Appearance
import com.travelassistant.core.PlanFrom
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import com.travelassistant.ui.PreferencesViewModel
import com.travelassistant.ui.RoutesScreen
import com.travelassistant.ui.RoutesViewModel
import com.travelassistant.ui.SavedTripRow
import com.travelassistant.ui.SongsScreen
import com.travelassistant.ui.SongsViewModel
import com.travelassistant.ui.SuggestionsScreen
import com.travelassistant.ui.SuggestionsViewModel
import com.travelassistant.ui.Tab
import com.travelassistant.ui.TravelTheme
import com.travelassistant.ui.TripMap
import com.travelassistant.ui.TripScreen
import com.travelassistant.ui.TripViewModel
import com.travelassistant.ui.tripDetail
import com.travelassistant.ui.hasLocationPermission
import com.travelassistant.ui.rememberPosition

private const val HOME = 0
private const val TRIP = 2
private const val PROFILE = 4

class MainActivity : ComponentActivity() {
    private val container get() = (application as TravelAssistantApplication).container

    private fun takeRedirect(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "com.travelassistant" && data.host == "spotify") {
            container.spotifyRedirect.value = data.toString()
            intent.data = null
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeRedirect(intent)
    }

    override fun onStart() {
        super.onStart()
        container.player.activity = WeakReference(this)
    }

    override fun onDestroy() {
        if (isFinishing) container.player.disconnect()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        takeRedirect(intent)
        val container = container
        setContent {
            val profile by container.profile.profile.collectAsStateWithLifecycle()
            val dark = when (profile.appearance) {
                Appearance.SYSTEM -> isSystemInDarkTheme()
                Appearance.LIGHT -> false
                Appearance.DARK -> true
            }
            TravelTheme(dark) {
                var selected by rememberSaveable { mutableIntStateOf(HOME) }
                val planFrom = viewModel<PlanFromViewModel>(factory = viewModelFactory {
                    initializer { PlanFromViewModel(container.townSearch, container.plan, container.manager) }
                })
                val suggestions = viewModel<SuggestionsViewModel>(factory = viewModelFactory {
                    initializer {
                        SuggestionsViewModel(
                            container.preferencesRepository,
                            container.suggestionRepository,
                            container.originResolver,
                            container.plan,
                        )
                    }
                })
                val preferences = viewModel<PreferencesViewModel>(factory = viewModelFactory {
                    initializer { PreferencesViewModel(container.preferencesRepository) }
                })
                val routes = viewModel<RoutesViewModel>(factory = viewModelFactory {
                    initializer {
                        RoutesViewModel(
                            container.routePlanner,
                            container.originResolver,
                            container.plan,
                            container.townSearch,
                            container.preferencesRepository,
                            container.manager,
                            myPlaces = container.myPlaces,
                            rideStore = container.rideStore,
                            ruleFinder = container.rules,
                        )
                    }
                })
                val trips = viewModel<TripViewModel>(factory = viewModelFactory {
                    initializer {
                        TripViewModel(
                            container.tripStore,
                            container.routePlanner,
                            container.offlineFiles,
                            container.originResolver,
                            container.plan,
                            container.helpStore,
                        )
                    }
                })
                val songs = viewModel<SongsViewModel>(factory = viewModelFactory {
                    initializer {
                        SongsViewModel(
                            container.playlists, container.songs, container.player, container.spotifyRedirect,
                        )
                    }
                })
                val trip by trips.trip.collectAsStateWithLifecycle()
                val saved by trips.saved.collectAsStateWithLifecycle()
                val inTrip = trip.stops.map { it.name }.toSet()
                val routeTo: (Destination) -> Unit = {
                    routes.open(it)
                    selected = HOME
                }

                val ride by container.rideStore.ride.collectAsStateWithLifecycle()
                val vehicle = routes.state.collectAsStateWithLifecycle().value.vehicle
                // Editing or removing a vehicle can change how the chosen one is routed.
                LaunchedEffect(ride, vehicle) {
                    val mine = ride.garage().firstOrNull { it.id == ride.vehicleId } ?: ride.current(vehicle)
                    routes.chooseVehicle(mine.type.routing(ride.roughRoads))
                }

                val towns: suspend (String) -> List<PlanFrom.Town> = { container.townSearch.search(it, anyPlace = true) }
                if (!profile.setupDone) {
                    SetupScreen(container.profile, preferences, ride, container.rideStore::update, songs, towns)
                    return@TravelTheme
                }

                // Back goes to Routes first. A screen with its own back step comes before this.
                BackHandler(enabled = selected != HOME) { selected = HOME }

                var talking by rememberSaveable { mutableStateOf(false) }
                // Name, latitude, longitude and hours of the place being guided to.
                var going by rememberSaveable { mutableStateOf<List<String>?>(null) }
                CompositionLocalProvider(
                    LocalTalk provides { talking = true },
                    LocalOpenProfile provides { selected = PROFILE },
                    LocalCompanion provides (container.companionStore to container.speech),
                    LocalWeather provides container.weather::day,
                    LocalEating provides { spots -> container.eating(spots) },
                ) {
                Box(Modifier.fillMaxSize()) {
                AppShell(
                    dark = dark,
                    tabs = listOf(
                        Tab("Routes", R.drawable.ic_routes) {
                            RoutesScreen(
                                routes, planFrom, inTrip,
                                onSaveTrip = { start, through, destination, road, corridor ->
                                    trips.saveDrive(start, through, destination, road, corridor, ride.roundTrip)
                                },
                                savedTrips = saved.map { entry ->
                                    SavedTripRow(entry.name, tripDetail(entry)) {
                                        trips.open(entry.id)
                                        selected = TRIP
                                    }
                                },
                                name = profile.name,
                                map = { state ->
                                val context = LocalContext.current
                                val plan = state.plan ?: return@RoutesScreen
                                val position = rememberPosition(hasLocationPermission(context))
                                // Offline, only the saved map can be shown.
                                val covered = trip.mapCovers(plan.options.flatMap { it.points })
                                val direct = plan.options.first()
                                val shown = state.drive?.points ?: state.option?.points.orEmpty()
                                TripMap(
                                    savedMap = trips.mapPath.takeIf { covered },
                                    // The chosen drive is drawn over the direct road.
                                    routes = listOf(
                                        MapLine(direct.points, "#6F7570", dashed = true),
                                        MapLine(shown, "#E8710A"),
                                    ),
                                    stops = state.chosen.mapIndexed { index, stop ->
                                        MapStop(stop.point, "${index + 1} ${stop.name}")
                                    } + listOfNotNull(state.destination?.let { MapStop(it.point, it.name) }),
                                    position = position,
                                    modifier = Modifier.fillMaxWidth().height(300.dp),
                                )
                                },
                            )
                        },
                        Tab("Explore", R.drawable.ic_places) {
                            SuggestionsScreen(suggestions, planFrom, ride, container.rideStore::update) { suggestion ->
                                val place = suggestion.place
                                val added = place.name in inTrip
                                Row {
                                    TextButton(onClick = { routeTo(Destination(place.name, place.location)) }) {
                                        Text("Routes")
                                    }
                                    TextButton(
                                        onClick = { trips.add(Stop(place.name, place.location)) },
                                        enabled = !added,
                                    ) { Text(if (added) "In trip" else "Add to trip") }
                                }
                            }
                        },
                        Tab("Trip", R.drawable.ic_trip) {
                            TripScreen(
                                trips, planFrom, vehicle, ride.current(vehicle).fuel,
                                rideDate = travelDate(ride), profile = profile,
                            ) { stop -> routeTo(Destination(stop.name, stop.point)) }
                        },
                        Tab("Songs", R.drawable.ic_songs) { SongsScreen(songs) },
                        Tab("Profile", R.drawable.ic_prefs) {
                            ProfileScreen(container.profile, preferences, ride, container.rideStore::update, songs, towns)
                        },
                    ),
                    selected = selected,
                    onSelect = { selected = it },
                )
                going?.let { (name, lat, lng, hours) ->
                    val context = LocalContext.current
                    val target = NamedPlace(name, GeoPoint(lat.toDouble(), lng.toDouble()), hours.ifEmpty { null })
                    GuideScreen(
                        target,
                        route = { from, to -> container.guide(from, to, vehicle) },
                        companionTalking = { container.talk.state.value.phase != Phase.IDLE },
                        onOpenMaps = {
                            openInMaps(context, mapsLinks(null, target.point, emptyList(), vehicle).first())
                        },
                        onDone = {
                            going = null
                            selected = HOME
                        },
                    )
                }
                if (talking) {
                    TalkScreen(
                        container.companionStore, container.talk, profile.contacts,
                        onClose = { talking = false },
                        onStopped = {
                            talking = false
                            selected = HOME
                        },
                        onGo = {
                            talking = false
                            going = listOf(it.name, it.point.lat.toString(), it.point.lng.toString(), it.hours.orEmpty())
                        },
                    )
                }
                }
                }
            }
        }
    }
}
