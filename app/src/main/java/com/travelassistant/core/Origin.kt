package com.travelassistant.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** A position reading. [accuracyM] is how far off it may be, when the phone says. */
data class Fix(val point: GeoPoint, val accuracyM: Float? = null)

/** What the user chose in "Plan from". */
sealed interface PlanFrom {
    data object MyLocation : PlanFrom
    data class Town(val name: String, val detail: String, val point: GeoPoint) : PlanFrom
}

/** The choice, shared by suggestions, routes and trips. Lasts while the app is running. */
class PlanHolder {
    val from = MutableStateFlow<PlanFrom>(PlanFrom.MyLocation)
    val extras = MutableStateFlow(Extras())
}

enum class StartKind { GPS, APPROXIMATE, TOWN, HOME_NO_PERMISSION, HOME_LOCATION_OFF, HOME_NO_FIX }

/** The point a search or route starts from, and how it was found. */
data class Origin(
    val point: GeoPoint,
    val kind: StartKind,
    /** Town or home base name. Empty for a position reading. */
    val name: String = "",
    val accuracyM: Float? = null,
)

/** Readings less exact than this are called approximate rather than GPS. */
private const val GPS_ACCURACY_M = 100f

/** Takes a new position reading every time, falling back to the home base. */
class OriginResolver(
    private val preferencesRepository: PreferencesRepository,
    private val locationProvider: LocationProvider,
    private val manager: Manager,
) {
    /** A missing position is a normal answer, so it is wrapped rather than treated as a failure. */
    private class Reading(val fix: Fix?)

    suspend fun preferences(): Preferences =
        manager.run(Workers.LOAD_PREFERENCES, fallback = { Preferences.DEFAULT }) {
            preferencesRepository.preferences.first()
        }

    suspend fun resolve(from: PlanFrom, permissionGranted: Boolean, locationOn: Boolean): Origin {
        if (from is PlanFrom.Town) return Origin(from.point, StartKind.TOWN, from.name)
        val prefs = preferences()
        fun home(kind: StartKind) = Origin(prefs.homeLocation, kind, prefs.homeBase)
        if (!permissionGranted) return home(StartKind.HOME_NO_PERMISSION)
        if (!locationOn) return home(StartKind.HOME_LOCATION_OFF)
        val fix = manager.run(Workers.GET_LOCATION, fallback = { Reading(null) }) {
            Reading(locationProvider.current())
        }.fix ?: return home(StartKind.HOME_NO_FIX)
        val exact = fix.accuracyM != null && fix.accuracyM <= GPS_ACCURACY_M
        return Origin(fix.point, if (exact) StartKind.GPS else StartKind.APPROXIMATE, accuracyM = fix.accuracyM)
    }
}
