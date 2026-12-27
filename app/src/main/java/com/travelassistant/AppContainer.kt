package com.travelassistant

import com.travelassistant.core.garage
import com.travelassistant.companion.Facts
import com.travelassistant.companion.surroundings
import com.travelassistant.companion.Surroundings
import com.travelassistant.core.NamedPlace
import com.travelassistant.core.HelpKind
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.withTimeoutOrNull
import com.travelassistant.companion.CompanionStore
import com.travelassistant.companion.Talk
import com.travelassistant.core.ProfileStore
import com.travelassistant.data.FileProfileStore

import android.app.Application
import android.content.Context
import com.travelassistant.core.HelpStore
import com.travelassistant.core.LocationProvider
import com.travelassistant.core.Manager
import com.travelassistant.core.OriginResolver
import com.travelassistant.core.PlanHolder
import com.travelassistant.core.OfflineFiles
import com.travelassistant.core.PlaceList
import com.travelassistant.core.PlaylistStore
import com.travelassistant.core.RideStore
import com.travelassistant.core.SongSuggester
import com.travelassistant.spotify.SpotifyPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import com.travelassistant.core.PreferencesRepository
import com.travelassistant.core.TripStore
import com.travelassistant.location.routePlanner
import com.travelassistant.core.RoutePlanner
import com.travelassistant.core.RuleFinder
import com.travelassistant.core.SuggestionRepository
import com.travelassistant.core.TownSearch
import com.travelassistant.data.Services
import com.travelassistant.data.createPreferencesRepository
import com.travelassistant.location.FusedLocationProvider
import java.io.File

/** One instance of each dependency for the whole app. */
class AppContainer(context: Context) {
    val manager = Manager()
    val profile: ProfileStore by lazy {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        FileProfileStore(File(context.filesDir, "profile.json"), existing = info.lastUpdateTime > info.firstInstallTime)
    }
    val plan = PlanHolder()
    val preferencesRepository: PreferencesRepository by lazy { createPreferencesRepository(context) }
    private val services by lazy {
        Services(BuildConfig.GEMINI_API_KEY, File(context.cacheDir, "replies"), manager) { profile.profile.value.geminiKey }
    }
    val suggestionRepository: SuggestionRepository by lazy { services.suggestions() }
    val townSearch: TownSearch by lazy { services.towns() }
    internal val weather by lazy { services.weather() }

    /** Kept where Android never backs up or moves to another phone. */
    internal val companionStore by lazy { CompanionStore(File(context.noBackupFilesDir, "companion")) }
    internal val speech by lazy { services.speech() }
    internal val talk by lazy { Talk(companionStore, services.talk(), surroundings = ::surroundings) }

    /** What the app knows right now, for the companion. Each part that can't be had is left out. */
    private suspend fun surroundings(): Surroundings {
        val here = withTimeoutOrNull(3_000) { locationProvider.current() }?.point
        val now = LocalDateTime.now(ZoneId.of("Asia/Kolkata"))
        val trip = tripStore.trip.value
        val ride = rideStore.ride.value
        val spots = listOfNotNull(here) + trip.stops.take(3).map { it.point }
        suspend fun <T> quickly(get: suspend () -> T?): T? =
            withTimeoutOrNull(4_000) { runCatching { get() }.getOrNull() }
        val help = helpStore.help.value.places
        return surroundings(
            Facts(
                now = now,
                area = here?.let { quickly { services.area(it) } },
                here = here,
                weather = here?.let { quickly { weather.day(it, now.toLocalDate())?.text() } },
                vehicle = (ride.garage().firstOrNull { it.id == ride.vehicleId } ?: ride.garage().firstOrNull())
                    ?.let { "${it.name} (${it.type.name.lowercase()})" },
                trip = trip,
                food = if (spots.isEmpty()) emptyList() else quickly { eating(spots).places }.orEmpty(),
                petrol = help.filter { it.kind == HelpKind.PETROL }.map { it.name to it.point },
                mechanics = help.filter { it.kind == HelpKind.PUNCTURE || it.kind == HelpKind.MECHANIC }
                    .map { NamedPlace(it.name, it.point) },
            ),
        )
    }

    internal suspend fun guide(from: com.travelassistant.core.GeoPoint, to: com.travelassistant.core.GeoPoint, vehicle: com.travelassistant.core.Vehicle) =
        services.guide(from, to, vehicle)

    internal suspend fun eating(spots: List<com.travelassistant.core.GeoPoint>) = services.eating(spots)
    private val offlineDirectory = File(context.filesDir, "offline")
    val routePlanner: RoutePlanner by lazy {
        routePlanner(context, services.routes(), offlineDirectory, manager)
    }
    val tripStore: TripStore by lazy { services.trips(offlineDirectory) }
    val offlineFiles: OfflineFiles by lazy { services.offlineFiles(offlineDirectory) }
    val player: SpotifyPlayer by lazy { SpotifyPlayer(context, BuildConfig.SPOTIFY_CLIENT_ID) }
    /** The address Spotify sent the browser back to, until it has been dealt with. */
    val spotifyRedirect = MutableStateFlow<String?>(null)
    val songs: SongSuggester by lazy { services.songs() }
    val myPlaces: PlaceList by lazy { services.myPlaces(context.filesDir) }
    val rideStore: RideStore by lazy { services.ride(context.filesDir) }
    val helpStore: HelpStore by lazy { services.help(context.filesDir) }
    val rules: RuleFinder by lazy { services.rules() }
    val playlists: PlaylistStore by lazy { services.playlists(context.filesDir) }
    val locationProvider: LocationProvider by lazy { FusedLocationProvider(context) }
    val originResolver by lazy { OriginResolver(preferencesRepository, locationProvider, manager) }
}

class TravelAssistantApplication : Application() {
    val container by lazy { AppContainer(applicationContext) }
}
