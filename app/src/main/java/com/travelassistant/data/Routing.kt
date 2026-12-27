package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.Drive
import com.travelassistant.core.Extras
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.Preferences
import com.travelassistant.core.RouteOption
import com.travelassistant.core.RoutePlan
import com.travelassistant.core.RoutePlanner
import com.travelassistant.core.Vehicle
import com.travelassistant.core.Via
import com.travelassistant.core.WorkerSpec
import com.travelassistant.core.Workers
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Road density, from 0 to 15, at which a stretch counts as city riding. */
internal const val CITY_DENSITY = 8

/** Density at which a small road counts as crowded. */
internal const val BUILT_UP_DENSITY = 5

/** Density at or below which a road is in open country. */
private const val OPEN_DENSITY = 2

internal val SMALL_ROADS = setOf("tertiary", "unclassified", "residential", "service_other", "living_street")

private const val ROUTE_COUNT = 3

/** An alternative much longer than the fastest route is not a sensible choice. */
private const val MAX_DETOUR = 1.6

/** Nor is one that takes far longer. */
private const val MAX_SLOWER = 2.0

/** "Avoids city" must save at least this much town riding, and this share of it, against the others. */
private const val MIN_TOWN_SAVING_KM = 3.0
private const val MAX_TOWN_SHARE = 0.75

/** Routes this close in town riding share the label. */
private const val TOWN_TIE_KM = 1.0

/** A route can only be recommended if it is at most this much longer and slower than the fastest. */
private const val LABEL_DETOUR = 1.2
private const val LABEL_SLOWER = 1.25

/** A town stretch this near either end is shared by every route, so it is not worth avoiding. */
private const val END_KM = 4.0

/** At most this many town stretches are kept out of at once. */
private const val AVOID_COUNT = 3

/** A route that leaves a town out differs only a little from the one through it. */
private const val QUIET_SAME_SHARE = 0.98

/** Differences in town riding below this are called the same. */
private const val SAME_TOWN_KM = 0.5

/** How much higher a longer route must score for scenery to be worth offering. */
private const val SCENIC_MARGIN = 10.0

/** The public server checks road details for at most 200 km at a time. */
private const val CHECK_PIECE_KM = 150.0

/** Where route answers come from: the public server, or the engine on the phone. */
internal interface RouteEngine {
    /** With three [points], the route passes the middle one without stopping. */
    suspend fun route(
        points: List<GeoPoint>,
        costing: String,
        options: Map<String, Double> = emptyMap(),
        alternates: Int = 0,
    ): List<ValhallaRoute>

    suspend fun edges(shape: String, costing: String): List<RoadEdge>

    suspend fun via(from: GeoPoint, to: GeoPoint, via: List<Via>, costing: String): ValhallaRoute =
        error("Stops can't be routed")

    suspend fun avoiding(from: GeoPoint, to: GeoPoint, costing: String, areas: List<GeoPoint>): ValhallaRoute =
        error("Areas can't be avoided")
}

/** Finds the places near a set of routes. */
internal fun interface Sights {
    suspend fun alongside(routes: List<List<GeoPoint>>): List<Candidate>
}

internal class TownRiding(val cityKm: Double, val narrowKm: Double) {
    val total: Double get() = cityKm + narrowKm
}

/** The public server takes at most this many points in one request, start and end included. */
private const val MAX_LOCATIONS = 10

private const val DRIVE_FAILED = "Couldn't work out the road through those stops. Try again, or untick one."

/** City stretches and crowded small roads are counted once each, never both. */
internal fun townRiding(edges: List<RoadEdge>): TownRiding {
    val city = edges.filter { it.density >= CITY_DENSITY }.sumOf { it.km }
    val narrow = edges
        .filter { it.density in BUILT_UP_DENSITY until CITY_DENSITY && it.roadClass in SMALL_ROADS }
        .sumOf { it.km }
    return TownRiding(city, narrow)
}

internal fun openShare(edges: List<RoadEdge>): Double {
    val all = edges.sumOf { it.km }
    return if (all == 0.0) 0.0 else edges.filter { it.density <= OPEN_DENSITY }.sumOf { it.km } / all
}

/** Up to three routes: the fastest, the one that keeps out of town and the most scenic. */
internal class RoutingService(
    private val engine: RouteEngine,
    private val manager: Manager,
    /** True for the engine on the phone: its calls can't be interrupted, so repeating one only adds waiting. */
    private val onPhone: Boolean = false,
    private val sights: Sights? = null,
) : RoutePlanner {

    private fun limits(spec: WorkerSpec) = if (onPhone) spec.copy(timeoutMs = 90_000, retries = 0) else spec

    private class Edges(val list: List<RoadEdge>?)

    private class Extra(val routes: List<ValhallaRoute>)

    private class Places(val list: List<Candidate>)

    override suspend fun plan(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, extras: Extras): Result<RoutePlan> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(run(from, to, vehicle, extras))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(Exception("Couldn't get routes. Check your internet connection and try again."))
            }
        }

    override suspend fun drive(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, via: List<Via>): Result<Drive> =
        withContext(Dispatchers.IO) {
            try {
                // A longer drive is asked for in parts, each starting where the one before ends.
                val places = listOf(Via(from, true)) + via + Via(to, true)
                val parts = (0 until places.lastIndex step MAX_LOCATIONS - 1).map { start ->
                    val part = places.subList(start, minOf(start + MAX_LOCATIONS, places.size))
                    manager.run(limits(Workers.FETCH_ROUTES), check = { it.routes.isNotEmpty() }) {
                        Extra(
                            listOf(
                                engine.via(
                                    part.first().point, part.last().point,
                                    part.subList(1, part.lastIndex), costing(vehicle),
                                ),
                            ),
                        )
                    }.routes.first()
                }
                Result.success(Drive(parts.sumOf { it.km }, parts.sumOf { it.minutes }, parts.flatMap { it.points }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(Exception(DRIVE_FAILED))
            }
        }

    private suspend fun run(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, extras: Extras): RoutePlan {
        val costing = costing(vehicle)
        val found = find(from, to, vehicle)

        val places = sights?.let { source ->
            manager.run(Workers.FETCH_STOPS, fallback = { Places(emptyList()) }) {
                Places(source.alongside(found.map { it.points }))
            }.list
        }.orEmpty()
        val prefs = Preferences.DEFAULT.copy(extras = extras)

        val checked = found.map { it to check(it, costing) }.toMutableList()
        for (new in quieterRoads(from, to, costing, checked)) checked += new to check(new, costing)

        // Town streets that every sensible route uses say nothing about which to take.
        val fastest = found.minBy { it.minutes }
        val compared = checked.map { it.first }.filter { it === fastest || within(fastest, it.km, it.minutes) }

        val options = checked.map { (route, edges) ->
            val town = edges?.let(::townRiding)
            val near = alongRoute(route.points, places)
            val listed = famousAlong(route.points)
            RouteOption(
                km = route.km,
                minutes = route.minutes,
                points = route.points,
                steps = route.steps,
                cityKm = town?.cityKm,
                narrowKm = town?.narrowKm,
                openShare = edges?.let(::openShare),
                roughKm = edges?.filter { it.rough }?.sumOf { it.km },
                sights = near.count { PlaceKinds.isDefault(it.place, prefs) },
                stops = pickStops(near.filterNot { inTown(it.place, from, to) }, route.km, prefs)
                    .filterNot { isListed(it, listed) },
                sharedTownKm = edges?.let { list -> sharedTownKm(route, list, compared.filter { it !== route }) } ?: 0.0,
                startPlaces = townPlaces(places, from, 0.0, prefs).filterNot { isListed(it, listed) },
                endPlaces = townPlaces(places, to, route.km, prefs).filterNot { isListed(it, listed) },
                famous = listed,
                townKnown = specialitiesAlong(route.points),
            )
        }
        return compare(options)
    }

    /** The server often offers one road only, so other choices are tried until there are three. */
    private suspend fun find(from: GeoPoint, to: GeoPoint, vehicle: Vehicle): List<ValhallaRoute> {
        val costing = costing(vehicle)
        val ends = listOf(from, to)
        val found = manager.run(limits(Workers.FETCH_ROUTES), check = { it.routes.isNotEmpty() }) {
            Extra(engine.route(ends, costing, alternates = 2))
        }.routes.take(ROUTE_COUNT).toMutableList()

        val smallerRoads = if (vehicle.isCar) "use_highways" else "use_primary"
        val attempts = listOf(
            ends to mapOf(smallerRoads to 0.0),
            ends to mapOf(smallerRoads to 1.0, "use_hills" to 1.0),
            listOf(from, beside(from, to, 1.0), to) to emptyMap(),
            listOf(from, beside(from, to, -1.0), to) to emptyMap<String, Double>(),
        )
        for ((points, options) in attempts) {
            if (found.size >= ROUTE_COUNT) break
            val more = manager.run(limits(Workers.OTHER_ROUTE), fallback = { Extra(emptyList()) }) {
                Extra(engine.route(points, costing, options))
            }.routes
            val longest = found.minOf { it.km } * MAX_DETOUR
            val slowest = found.minOf { it.minutes } * MAX_SLOWER
            for (new in more) {
                if (found.size < ROUTE_COUNT && new.km <= longest && new.minutes <= slowest &&
                    !doublesBack(new.points) && found.none { sameRoad(it, new) }
                ) {
                    found += new
                }
            }
        }
        return found
    }

    private fun within(fastest: ValhallaRoute, km: Double, minutes: Int) =
        km <= fastest.km * LABEL_DETOUR && minutes <= fastest.minutes * LABEL_SLOWER

    /** Asks for roads that keep out of the towns the fastest route passes through on the way. */
    private suspend fun quieterRoads(
        from: GeoPoint,
        to: GeoPoint,
        costing: String,
        checked: List<Pair<ValhallaRoute, List<RoadEdge>?>>,
    ): List<ValhallaRoute> {
        val (fastest, edges) = checked.minBy { it.first.minutes }
        if (edges == null) return emptyList()
        val towns = townStretches(fastest, edges)
            .filter { it.atKm > END_KM && it.atKm < fastest.km - END_KM }
            .sortedByDescending { it.km }
            .take(AVOID_COUNT)
        if (towns.isEmpty()) return emptyList()
        // All of them, and only the biggest, in case leaving out all costs too much.
        val choices = listOf(towns, towns.take(1)).distinctBy { it.size }
        val added = mutableListOf<ValhallaRoute>()
        for (choice in choices) {
            val route = manager.run(limits(Workers.OTHER_ROUTE), fallback = { Extra(emptyList()) }) {
                Extra(listOf(engine.avoiding(from, to, costing, choice.map { it.middle })))
            }.routes.firstOrNull() ?: continue
            val known = checked.map { it.first } + added
            if (route.km <= fastest.km * MAX_DETOUR && route.minutes <= fastest.minutes * MAX_SLOWER &&
                !doublesBack(route.points) && known.none { sameRoad(it, route, QUIET_SAME_SHARE) }
            ) {
                added += route
            }
        }
        return added
    }

    /** Road details for a whole route, asked for in pieces. Null if any piece fails. */
    private suspend fun check(route: ValhallaRoute, costing: String): List<RoadEdge>? {
        val shapes = if (route.km <= CHECK_PIECE_KM || route.points.size < 2) {
            listOf(route.shape)
        } else {
            pieces(route.points, CHECK_PIECE_KM).map(ValhallaJson::encodeShape)
        }
        return shapes.flatMap { shape ->
            manager.run(limits(Workers.CHECK_ROUTE_ROADS), fallback = { Edges(null) }) {
                Edges(engine.edges(shape, costing))
            }.list ?: return null
        }
    }

    private fun compare(options: List<RouteOption>): RoutePlan {
        fun town(o: RouteOption) = o.cityKm!! + (o.narrowKm ?: 0.0) - o.sharedTownKm
        fun scenery(o: RouteOption) = o.openShare!! * 100 + 2 * minOf(o.sights * 100 / maxOf(o.km, 1.0), 25.0)
        fun saves(a: RouteOption, b: RouteOption) =
            town(b) - town(a) >= MIN_TOWN_SAVING_KM && town(a) <= town(b) * MAX_TOWN_SHARE

        val fastest = options.minBy { it.minutes }
        if (options.size == 1) {
            return RoutePlan(
                listOf(fastest.copy(tags = listOf("Fastest"))),
                verdict = "Only one sensible road was found for this trip.",
            )
        }
        // Labels are compared only among routes without a big detour.
        val (sensible, beyond) = (listOf(fastest) + options.filter { it !== fastest }).partition {
            it === fastest || (it.km <= fastest.km * LABEL_DETOUR && it.minutes <= fastest.minutes * LABEL_SLOWER)
        }
        val checked = sensible.all { it.cityKm != null }
        // At most three are shown: the fastest, the quietest, the most scenic, then the next fastest.
        val within = if (sensible.size <= ROUTE_COUNT) sensible else {
            val kept = listOfNotNull(
                fastest,
                sensible.minByOrNull { if (it.cityKm == null) Double.MAX_VALUE else town(it) },
                sensible.maxByOrNull { if (it.openShare == null) 0.0 else scenery(it) },
            ) + sensible.sortedBy { it.minutes }
            val chosen = kept.fold(emptyList<RouteOption>()) { list, o -> if (list.any { it === o }) list else list + o }
                .take(ROUTE_COUNT)
            sensible.filter { o -> chosen.any { it === o } }
        }

        val quiet = if (!checked) emptyList() else {
            val best = within.minOf(::town)
            val group = within.filter { town(it) - best <= TOWN_TIE_KM }
            val others = within.filter { o -> group.none { it === o } }
            group.filter { one -> others.isNotEmpty() && others.all { saves(one, it) } }
        }
        val scenic = if (checked && within.size > 1) within.maxBy(::scenery) else null

        /** A longer route is offered only if it is clearly better than every other in some way. */
        fun longer(route: RouteOption): RouteOption? {
            if (!checked || route.cityKm == null) return null
            val offers = mutableListOf<String>()
            if (within.all { saves(route, it) }) {
                offers += "${km(town(fastest) - town(route))} less town riding"
            }
            if (scenery(route) >= within.maxOf(::scenery) + SCENIC_MARGIN) {
                offers += if (route.openShare!! >= within.maxOf { it.openShare!! } + 0.1) {
                    "more open country"
                } else {
                    "more scenic places"
                }
            }
            if (offers.isEmpty()) return null
            val moreKm = Math.round(route.km - fastest.km)
            val moreMinutes = route.minutes - fastest.minutes
            val costs = listOfNotNull(
                "+$moreKm km".takeIf { moreKm > 0 },
                "+${VehicleTime.text(moreMinutes)}".takeIf { moreMinutes > 0 },
            )
            return route.copy(
                tags = listOf("Optional longer route"),
                tradeOff = "${offers.joinToString(", ").replaceFirstChar { it.uppercase() }}, " +
                    "${costs.joinToString(", ")} compared with the fastest",
            )
        }

        val tagged = within.map { option ->
            option.copy(
                tags = listOfNotNull(
                    "Fastest".takeIf { option === fastest },
                    "Avoids city".takeIf { quiet.any { it === option } },
                    "Scenic".takeIf { option === scenic },
                ),
            )
        }
        // One longer route is enough: the one saving the most town riding, else the most scenic.
        val offered = beyond.mapNotNull { route -> longer(route)?.let { route to it } }
        val saving = offered.filter { (route, _) -> within.all { saves(route, it) } }.minByOrNull { town(it.first) }
        val extra = (saving ?: offered.maxByOrNull { scenery(it.first) })?.second
        val shown = markQuietest(tagged + listOfNotNull(extra), ::town)
        fun name(o: RouteOption) = "${'A' + within.indexOfFirst { it === o }}"
        val verdict = when {
            shown.size == 1 -> "Only the fastest road is worth offering: the others are longer without being better."
            !checked -> "The town stretches couldn't be checked for these routes."
            quiet.isNotEmpty() -> {
                val who = if (quiet.size == 1) {
                    "Route ${name(quiet[0])} avoids"
                } else {
                    "Routes ${quiet.joinToString(" and ") { name(it) }} avoid"
                }
                val rest = within.filter { o -> quiet.none { it === o } }
                "$who city stretches and crowded town roads: ${km(quiet.maxOf(::town))} of them, " +
                    "against ${km(rest.minOf(::town))} or more otherwise."
            }
            else -> "No route without a big detour saves enough town riding to be recommended over the fastest."
        }
        val scenicLine = scenic?.let { " Route ${name(it)} is the most scenic without a big detour." }.orEmpty()
        val first = quiet.firstOrNull()?.let { q -> within.indexOfFirst { it === q } }
        return RoutePlan(shown, first, verdict + scenicLine)
    }
}

/** Marks the route with the least town riding among those shown, with the numbers. */
private fun markQuietest(shown: List<RouteOption>, town: (RouteOption) -> Double): List<RouteOption> {
    if (shown.size < 2 || shown.any { it.cityKm == null }) return shown
    val least = shown.minOf(town)
    val index = shown.indexOfFirst { town(it) - least < SAME_TOWN_KM }
    // Compared with the fastest, or for the fastest itself with the next quietest.
    val other = if (index == 0) shown.indices.drop(1).minBy { town(shown[it]) } else 0
    val saved = town(shown[other]) - town(shown[index])
    val name = "route ${'A' + other}"
    val extra = shown[index].minutes - shown[other].minutes
    val time = when {
        extra > 0 -> "+${VehicleTime.text(extra)}"
        extra < 0 -> "${VehicleTime.text(-extra)} faster"
        else -> "same time"
    }
    val note = if (saved < SAME_TOWN_KM) "About the same town riding as $name, $time"
    else "${km(saved)} less town riding than $name, $time"
    return shown.mapIndexed { i, option ->
        if (i != index) option else option.copy(tags = option.tags + "Least town riding", townNote = note)
    }
}

internal fun km(value: Double): String =
    if (value < 10) "${Math.round(value * 10) / 10.0} km" else "${Math.round(value)} km"

/** True if two differences in distance are too small to matter. */
internal fun nearly(a: Double, b: Double) = abs(a - b) < 0.3
