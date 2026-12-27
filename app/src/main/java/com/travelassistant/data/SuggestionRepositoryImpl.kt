package com.travelassistant.data

import com.travelassistant.core.Reach
import com.travelassistant.core.maxRadiusKm
import com.travelassistant.core.driveMinutes
import com.travelassistant.core.outingMinutes
import com.travelassistant.core.needsOvernight
import com.travelassistant.core.fitsTime
import com.travelassistant.core.breaksOneWay
import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.Preferences
import com.travelassistant.core.RankedBy
import com.travelassistant.core.Suggestion
import com.travelassistant.core.SuggestionRepository
import com.travelassistant.core.SuggestionResult
import com.travelassistant.core.Workers
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SUGGESTION_COUNT = 5

/** Roads here are winding, so this is used until the road distance is known. */
private const val ROAD_PER_STRAIGHT_KM = 1.4

/** How many places get a road check and are sent for scoring, to keep requests small. */
private const val SHORTLIST_SIZE = 18

/** Runs the workers in order through the manager. */
internal class DefaultSuggestionRepository(
    private val places: OverpassPlaces,
    private val scorer: DecisionsScorer,
    private val roads: RoadCheck,
    private val manager: Manager,
) : SuggestionRepository {

    override suspend fun suggest(origin: GeoPoint, prefs: Preferences): Result<SuggestionResult> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(run(origin, prefs))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No cause attached, so nothing from a request can leak to the screen.
                Result.failure(
                    Exception("Couldn't search for places. Check your internet connection and try again."),
                )
            }
        }

    private suspend fun run(origin: GeoPoint, prefs: Preferences): SuggestionResult {
        val notes = mutableListOf<String>()
        val reach = prefs.reach.copy(radiusKm = prefs.reach.radiusKm.coerceAtMost(maxRadiusKm(prefs.vehicle)))
        val search = manager.run(Workers.FETCH_PLACES) { places.wide(origin, prefs.likes, reach.radiusKm) }
        if (search.partial) {
            notes += "Partial search: ${search.read} of ${search.parts} areas could be read. " +
                "Suggest again later to add the rest."
        }

        // Too far for the vehicle or the time there is, judged by estimate until the road is asked for.
        var overnight = 0
        var tooLong = 0
        val within = manager.run(Workers.FILTER_PLACES) { filterPlaces(search.places, reach.radiusKm) }
            .filter { place ->
                val roadKm = place.distanceKm * ROAD_PER_STRAIGHT_KM
                val total = outingMinutes(driveMinutes(roadKm, prefs.vehicle), reach)
                val fits = roadKm <= reach.radiusKm && fitsTime(total, reach)
                if (!fits && roadKm <= reach.radiusKm) {
                    tooLong++
                    if (needsOvernight(total)) overnight++
                }
                fits
            }
        if (tooLong > 0) {
            notes += "$tooLong farther places were left out: they don't fit your ${trim(reach.hours)} h" +
                (if (overnight > 0) ", and $overnight would need an overnight stay." else ".")
        }
        val nearby = within.filter { PlaceKinds.isDefault(it, prefs) }
        val heritage = if (prefs.extras.heritage) extra(within.filter(PlaceKinds::isHeritage)) else emptyList()
        val mustSee = if (prefs.extras.mustSee) extra(within.filter(PlaceKinds::isMustSee)) else emptyList()
        var count = minOf(SUGGESTION_COUNT, nearby.size)
        if (count == 0) {
            notes += "No places found within ${reach.radiusKm.toInt()} km by road that fit."
            return SuggestionResult(emptyList(), RankedBy.ON_PHONE, notes.joinToString(" "), heritage, mustSee)
        }
        if (count < SUGGESTION_COUNT) notes += "Only $count found within ${reach.radiusKm.toInt()} km."

        val shortlist = manager.run(Workers.SCORE_ON_PHONE) {
            OnPhoneScorer.pick(nearby, prefs, SHORTLIST_SIZE).map { it.place }
        }
        val road = roads.check(origin, shortlist, prefs.vehicle)
        if (road.values.none { it.km != null }) notes += "Road distances could not be checked, so they were estimated."
        // Places that do not suit the vehicle are used only if there are not enough that do.
        val (suited, unsuited) = shortlist.partition { VehicleFit.allowed(it, road[it.id], prefs.vehicle) }
        val pool = if (suited.size >= count) suited else suited + unsuited.take(count - suited.size)
        count = minOf(count, pool.size)
        val scores = score(pool, prefs, origin)
        if (scores.isEmpty()) {
            notes += if (scorer.isConfigured) {
                "Gemini couldn't be used, so places were ranked on your phone."
            } else {
                "No Gemini key, so places were ranked on your phone."
            }
        }

        var picks = manager.run(Workers.PICK_PLACES) { pickPlaces(pool, scores, prefs, count, road) }
        // The road check asks about only so many places one by one, so finish the job for the picks.
        val unknown = picks.filter { it.road?.km == null }.map { it.place }
        if (unknown.isNotEmpty() && road.values.any { it.km != null }) {
            val more = roads.singles(origin, unknown, prefs.vehicle)
            if (more.isNotEmpty()) {
                val all = road + more.mapValues { (id, info) -> info.copy(carRoadGapKm = road[id]?.carRoadGapKm) }
                picks = manager.run(Workers.PICK_PLACES) { pickPlaces(pool, scores, prefs, count, all) }
            }
        }
        // Now that roads are known, drop what turns out too far or too long.
        val chosen = picks.size
        picks = picks.filter { pick ->
            val km = pick.road?.km ?: return@filter true
            val minutes = pick.road.minutes ?: driveMinutes(km, prefs.vehicle)
            km <= reach.radiusKm && fitsTime(outingMinutes(minutes, reach), reach)
        }.map { pick -> pick.copy(reason = pick.reason + timeNote(pick, reach, prefs)) }
        if (picks.size < chosen) {
            notes += "${chosen - picks.size} more turned out too far or too long by road and were left out."
        }
        val allScored = picks.all { it.place.id in scores }
        if (scores.isNotEmpty() && !allScored) notes += "Some places were ranked on your phone."
        return SuggestionResult(
            items = picks,
            rankedBy = if (allScored) RankedBy.GEMINI else RankedBy.ON_PHONE,
            note = notes.joinToString(" ").ifEmpty { null },
            heritage = heritage,
            mustSee = mustSee,
        )
    }

    private fun trim(hours: Double?) = hours?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }

    /** What a long way there means: the time, the breaks and whether it is more than a day. */
    private fun timeNote(pick: Suggestion, reach: Reach, prefs: Preferences): String {
        val km = pick.road?.km ?: (pick.place.distanceKm * ROAD_PER_STRAIGHT_KM)
        val minutes = pick.road?.minutes ?: driveMinutes(km, prefs.vehicle)
        val breaks = breaksOneWay(minutes)
        val total = outingMinutes(minutes, reach)
        return buildString {
            if (breaks > 0) {
                append(" Over 4 hours each way: plan $breaks break${if (breaks > 1) "s" else ""} each way.")
            }
            if (needsOvernight(total)) append(" Needs an overnight stay (${VehicleTime.text(total)} in all).")
        }
    }

    /** The best known places of one optional kind. */
    private fun extra(places: List<Candidate>): List<Suggestion> = PlaceKinds.best(places, SUGGESTION_COUNT).map {
        val article = if (it.notable) " It has a Wikipedia article." else ""
        val kind = PlaceKinds.word(it)
        Suggestion(it, "$kind, ${Math.round(it.distanceKm)} km in a straight line.$article", kind)
    }

    /** The main model, then the backup. Empty if neither can be used. */
    private suspend fun score(
        places: List<Candidate>,
        prefs: Preferences,
        origin: GeoPoint,
    ): Map<String, PlaceScores> {
        if (!scorer.isConfigured) return emptyMap()
        val spec = Workers.SCORE_WITH_DECISIONS
        return manager.run(
            spec,
            fallback = {
                manager.run(spec.copy(name = "score with backup model"), fallback = { emptyMap() }) {
                    scorer.score(BACKUP_DECISION_MODEL, places, prefs, origin)
                }
            },
        ) { scorer.score(DECISION_MODEL, places, prefs, origin) }
    }
}
