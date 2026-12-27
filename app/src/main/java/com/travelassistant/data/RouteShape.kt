package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Preferences
import com.travelassistant.core.RouteOption
import com.travelassistant.core.RouteStop
import com.travelassistant.core.Via
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A place counts as on the way if it is this close to the road. */
private const val BESIDE_ROAD_KM = 3.0

private const val STOP_COUNT = 8

/** Places this near either end are not stops on the way. */
private const val END_MARGIN_KM = 4.0

private const val KM_PER_DEGREE = 111.2

/** How far to one side a detour point is placed, as a share of the straight distance. */
private const val SIDE_SHARE = 0.12

/** A point beside the middle of the trip, used to ask for a different road. */
internal fun beside(from: GeoPoint, to: GeoPoint, side: Double): GeoPoint {
    val dLat = to.lat - from.lat
    val dLng = to.lng - from.lng
    return GeoPoint(
        (from.lat + to.lat) / 2 - dLng * SIDE_SHARE * side,
        (from.lng + to.lng) / 2 + dLat * SIDE_SHARE * side,
    )
}

/** True if a route runs out along a road and comes back along it. */
internal fun doublesBack(points: List<GeoPoint>): Boolean {
    val seen = HashSet<Pair<Int, Int>>()
    var repeats = 0
    var previous: Pair<Int, Int>? = null
    for (p in points) {
        val cell = (p.lat * 10_000).roundToInt() to (p.lng * 10_000).roundToInt()
        if (cell != previous && !seen.add(cell)) repeats++
        previous = cell
    }
    return points.size > 20 && repeats > points.size * 0.05
}

/** Distance from [p] to the straight piece from [a] to [b]. Good enough over a few kilometres. */
internal fun offsetKm(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
    val shrink = cos(Math.toRadians(p.lat))
    val ax = (a.lng - p.lng) * shrink
    val ay = a.lat - p.lat
    val dx = (b.lng - a.lng) * shrink
    val dy = b.lat - a.lat
    val length = dx * dx + dy * dy
    val t = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
    val x = ax + t * dx
    val y = ay + t * dy
    return sqrt(x * x + y * y) * KM_PER_DEGREE
}

/** The route with a point about every [stepKm], and the distance travelled to each. */
internal fun thinned(points: List<GeoPoint>, stepKm: Double): List<Pair<GeoPoint, Double>> {
    if (points.isEmpty()) return emptyList()
    val kept = mutableListOf(points.first() to 0.0)
    var travelled = 0.0
    for (i in 1 until points.size) {
        travelled += distanceKm(points[i - 1], points[i])
        if (travelled - kept.last().second >= stepKm || i == points.lastIndex) kept += points[i] to travelled
    }
    return kept
}

internal class NearRoute(val place: Candidate, val atKm: Double, val offKm: Double)

/** Which of [places] lie beside the route, each once. */
internal fun alongRoute(points: List<GeoPoint>, places: List<Candidate>): List<NearRoute> {
    val line = thinned(points, 0.5)
    if (line.size < 2 || places.isEmpty()) return emptyList()
    val margin = BESIDE_ROAD_KM / KM_PER_DEGREE * 1.2
    val south = points.minOf { it.lat } - margin
    val north = points.maxOf { it.lat } + margin
    val west = points.minOf { it.lng } - margin
    val east = points.maxOf { it.lng } + margin
    return places
        .filter { it.location.lat in south..north && it.location.lng in west..east }
        .mapNotNull { place ->
            var best = Double.MAX_VALUE
            var at = 0.0
            for (i in 1 until line.size) {
                val off = offsetKm(place.location, line[i - 1].first, line[i].first)
                if (off < best) {
                    best = off
                    at = line[i].second
                }
            }
            if (best <= BESIDE_ROAD_KM) NearRoute(place, at, best) else null
        }
        .distinctBy { it.place.name.lowercase() }
}

/** A place this close to an end of the trip belongs to that town, not to the way there. */
private const val TOWN_KM = 5.0

private const val TOWN_COUNT = 4

/** At most this many temples and churches in one list. */
private const val WORSHIP_COUNT = 2

private fun isWorship(place: Candidate) = "place_of_worship" in place.types

internal fun inTown(place: Candidate, from: GeoPoint, to: GeoPoint): Boolean =
    distanceKm(place.location, from) <= TOWN_KM || distanceKm(place.location, to) <= TOWN_KM

private fun stopKind(place: Candidate, prefs: Preferences) =
    if (PlaceKinds.isDefault(place, prefs) && !isWorship(place)) OnPhoneScorer.label(place) else PlaceKinds.word(place)

/** The best known places of the town around [centre]. */
internal fun townPlaces(places: List<Candidate>, centre: GeoPoint, atKm: Double, prefs: Preferences): List<RouteStop> {
    var worship = 0
    return places.asSequence()
        .filter { it.fame > 0 && distanceKm(it.location, centre) <= TOWN_KM }
        .filter { PlaceKinds.isDefault(it, prefs) || PlaceKinds.isHeritage(it) || PlaceKinds.isMustSee(it) }
        .sortedByDescending { it.fame }
        .distinctBy { it.name.lowercase() }
        .filter { !isWorship(it) || ++worship <= WORSHIP_COUNT }
        .take(TOWN_COUNT)
        .map {
            RouteStop(
                it.name, stopKind(it, prefs), it.location, atKm, distanceKm(it.location, centre),
                fee = it.fee, hours = it.hours,
            )
        }
        .toList()
}

/** The points a drive through [chosen] must pass, in road order. */
internal fun viaPoints(route: RouteOption, chosen: List<RouteStop>): List<Via> {
    val stops = chosen.sortedBy { it.atKm }.map { it.atKm to Via(it.point, true) }
    // A few points of the chosen road keep the drive on it where no stop does.
    val line = thinned(route.points, 0.5)
    val shaping = listOf(0.25, 0.5, 0.75).mapNotNull { share ->
        val at = route.km * share
        if (chosen.any { abs(it.atKm - at) < route.km * 0.1 }) return@mapNotNull null
        line.minByOrNull { abs(it.second - at) }?.let { at to Via(it.first, false) }
    }
    return (stops + shaping).sortedBy { it.first }.map { it.second }
}

/** The best known place in each stretch of the route, so stops are spread along it. */
internal fun pickStops(near: List<NearRoute>, routeKm: Double, prefs: Preferences): List<RouteStop> =
    near.asSequence()
        .filter { it.atKm >= END_MARGIN_KM && it.atKm <= routeKm - END_MARGIN_KM }
        .filter {
            PlaceKinds.isDefault(it.place, prefs) ||
                (prefs.extras.heritage && PlaceKinds.isHeritage(it.place)) ||
                (prefs.extras.mustSee && PlaceKinds.isMustSee(it.place))
        }
        .groupBy { (it.atKm * STOP_COUNT / routeKm).toInt() }
        .values
        .let { stretches ->
            var worship = 0
            stretches.mapNotNull { stretch ->
                stretch.sortedWith(compareByDescending<NearRoute> { it.place.fame }.thenBy { it.offKm })
                    .firstOrNull { !isWorship(it.place) || worship < WORSHIP_COUNT }
                    ?.also { if (isWorship(it.place)) worship++ }
            }
        }
        .sortedBy { it.atKm }
        .map {
            RouteStop(
                it.place.name, stopKind(it.place, prefs), it.place.location, it.atKm, it.offKm,
                fee = it.place.fee, hours = it.place.hours,
            )
        }

internal fun isTown(edge: RoadEdge): Boolean =
    edge.density >= CITY_DENSITY || (edge.density >= BUILT_UP_DENSITY && edge.roadClass in SMALL_ROADS)

/** A run of town road: where its middle is, how far along, and how long. */
internal class TownStretch(val middle: GeoPoint, val atKm: Double, val km: Double)

/** Each town edge with the point on the route where it is. */
private fun townEdges(route: ValhallaRoute, edges: List<RoadEdge>): List<Triple<GeoPoint, Double, RoadEdge>> {
    val line = thinned(route.points, 0.1)
    val total = edges.sumOf { it.km }
    if (line.size < 2 || total == 0.0) return emptyList()
    var travelled = 0.0
    var index = 0
    return edges.mapNotNull { edge ->
        val middle = (travelled + edge.km / 2) / total * line.last().second
        travelled += edge.km
        while (index < line.lastIndex && line[index].second < middle) index++
        if (isTown(edge)) Triple(line[index].first, middle, edge) else null
    }
}

/** Town stretches along a route, joined where less than half a kilometre apart. */
internal fun townStretches(route: ValhallaRoute, edges: List<RoadEdge>): List<TownStretch> {
    val runs = mutableListOf<MutableList<Triple<GeoPoint, Double, RoadEdge>>>()
    for (town in townEdges(route, edges)) {
        val last = runs.lastOrNull()?.last()
        if (last != null && town.second - last.second < 0.5 + (town.third.km + last.third.km) / 2) {
            runs.last() += town
        } else {
            runs += mutableListOf(town)
        }
    }
    return runs.map { run ->
        val middle = run[run.size / 2]
        TownStretch(middle.first, middle.second, run.sumOf { it.third.km })
    }
}

/** How much of a route's town riding is on road that every one of [others] also uses. */
internal fun sharedTownKm(route: ValhallaRoute, edges: List<RoadEdge>, others: List<ValhallaRoute>): Double {
    if (others.isEmpty()) return 0.0
    val lines = others.map { thinned(it.points, 0.1) }
    if (lines.any { it.size < 2 }) return 0.0
    return townEdges(route, edges)
        .filter { (point, _, _) ->
            lines.all { line -> (1 until line.size).any { offsetKm(point, line[it - 1].first, line[it].first) < 0.15 } }
        }
        .sumOf { it.third.km }
}

/** True if two routes mostly use the same road: more than [share] of it. */
internal fun sameRoad(a: ValhallaRoute, b: ValhallaRoute, share: Double = 0.85): Boolean {
    if (a.shape == b.shape) return true
    if (a.points.size < 2 || b.points.size < 2) return nearly(a.km, b.km)
    val line = thinned(a.points, 0.5)
    val samples = thinned(b.points, 2.0)
    val shared = samples.count { (p, _) ->
        (1 until line.size).any { offsetKm(p, line[it - 1].first, line[it].first) < 0.4 }
    }
    return shared > samples.size * share
}

/** Cuts a route into pieces no longer than about [maxKm], overlapping by one point. */
internal fun pieces(points: List<GeoPoint>, maxKm: Double): List<List<GeoPoint>> {
    val result = mutableListOf<List<GeoPoint>>()
    var piece = mutableListOf(points.first())
    var length = 0.0
    for (i in 1 until points.size) {
        val step = distanceKm(points[i - 1], points[i])
        if (length + step > maxKm && piece.size > 1) {
            result += piece
            piece = mutableListOf(points[i - 1])
            length = 0.0
        }
        piece += points[i]
        length += step
    }
    if (piece.size > 1) result += piece
    return result
}
