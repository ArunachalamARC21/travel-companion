package com.travelassistant.data

import com.travelassistant.core.Vehicle
import com.travelassistant.companion.GeminiSpeech
import com.travelassistant.companion.Brain
import com.travelassistant.companion.GeminiTalk
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.HelpStore
import com.travelassistant.core.Manager
import com.travelassistant.core.OfflineFiles
import com.travelassistant.core.PlaceList
import com.travelassistant.core.PlaylistStore
import com.travelassistant.core.RideStore
import com.travelassistant.core.SongSuggester
import com.travelassistant.core.RoutePlanner
import com.travelassistant.core.RuleFinder
import com.travelassistant.core.SuggestionRepository
import com.travelassistant.core.TownSearch
import com.travelassistant.core.TripStore
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Builds the services. They share one HTTP client, one reply cache and one throttle per server. */
class Services(
    geminiApiKey: String,
    cacheDir: File,
    private val manager: Manager,
    private val ownKey: () -> String = { "" },
) {
    private val key = geminiApiKey.trim()
    private val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val cache: FilePlaceCache = FilePlaceCache(cacheDir)
    private val gemini = "https://generativelanguage.googleapis.com/".toHttpUrl()
    private val valhalla by lazy {
        ValhallaClient("https://valhalla1.openstreetmap.de/".toHttpUrl(), client, cache)
    }

    private val places by lazy { OverpassPlaces("https://overpass-api.de/".toHttpUrl(), client, cache) }

    fun suggestions(): SuggestionRepository = DefaultSuggestionRepository(
        places = places,
        scorer = DecisionsScorer(key, gemini, client, cache, ownKey = ownKey),
        roads = RoadCheck(valhalla, manager),
        manager = manager,
    )

    fun routes(): RoutePlanner = RoutingService(valhalla, manager, sights = places::alongside)

    /** [directory] holds the trip and the offline files. */
    fun trips(directory: File): TripStore = FileTripStore(File(directory, "trip.json"))

    internal fun areaMaps() = AreaMapDownloader(client, { "https://build.protomaps.com/$it.pmtiles".toHttpUrl() })

    fun offlineFiles(directory: File): OfflineFiles = PhoneFiles(directory, areaMaps(), manager)

    fun songs(): SongSuggester = GeminiSongs(key, gemini, client, manager, ownKey = ownKey)

    fun playlists(directory: File): PlaylistStore = FilePlaylistStore(File(directory, "playlist.json"))

    fun myPlaces(directory: File): PlaceList = FilePlaceList(File(directory, "myplaces.json"))

    fun ride(directory: File): RideStore = FileRideStore(File(directory, "ride.json"))

    fun help(directory: File): HelpStore =
        MapHelp(File(directory, "help.json"), "https://overpass-api.de/".toHttpUrl(), client, manager)

    fun rules(): RuleFinder =
        OverpassRules("https://overpass-api.de/".toHttpUrl(), client, cache, manager)

    internal fun talk(): Brain = GeminiTalk(key, gemini, client, ownKey = ownKey)

    internal fun speech() = GeminiSpeech(key, gemini, client, ownKey = ownKey)

    private val nominatim by lazy {
        NominatimTowns("https://nominatim.openstreetmap.org/".toHttpUrl(), client, cache)
    }

    /** One route to [to] with its turns, for guiding. */
    internal suspend fun guide(from: GeoPoint, to: GeoPoint, vehicle: Vehicle): GuideRoute? =
        valhalla.route(listOf(from, to), costing(vehicle), alternates = 0).firstOrNull()
            ?.let { GuideRoute(it.points, it.maneuvers, it.minutes) }

    internal suspend fun area(point: GeoPoint) = nominatim.area(point)

    internal suspend fun eating(spots: List<GeoPoint>) = places.eating(spots)

    internal fun weather() = OpenMeteo("https://api.open-meteo.com/".toHttpUrl(), client)

    // One instance, so searches and area names share the one-a-second limit.
    fun towns(): TownSearch = nominatim
}
