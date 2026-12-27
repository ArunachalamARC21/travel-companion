package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.Preferences
import com.travelassistant.core.RoadInfo
import com.travelassistant.core.Suggestion
import kotlin.math.roundToInt

/** How much each earlier pick of the same kind lowers a place, to keep the set varied. */
private const val REPEAT_PENALTY = 0.1

private const val LIKELY = 0.6
private const val VERY_LIKELY = 0.8

/**
 * Picks up to [count] places. Places with Decisions API [scores] come first, best fit first, and
 * any remaining slots are filled by on-phone scoring.
 */
internal fun pickPlaces(
    places: List<Candidate>,
    scores: Map<String, PlaceScores>,
    prefs: Preferences,
    count: Int,
    roads: Map<String, RoadInfo> = emptyMap(),
): List<Suggestion> {
    val remaining = places.filter { it.id in scores }.toMutableList()
    val picked = mutableListOf<Candidate>()
    while (picked.size < count && remaining.isNotEmpty()) {
        val best = remaining.maxWith(
            compareBy<Candidate> { place ->
                val repeats = picked.count { OnPhoneScorer.label(it) == OnPhoneScorer.label(place) }
                val sameOuting = if (picked.any { OnPhoneScorer.sameSpot(it, place) }) 1.0 else 0.0
                val vehicle = VehicleFit.adjust(place, roads[place.id], prefs.vehicle, OnPhoneScorer.isGreen(place))
                scores.getValue(place.id).fit + vehicle - REPEAT_PENALTY * repeats - sameOuting
            }.thenBy { OnPhoneScorer.score(it, prefs, roads[it.id]) },
        )
        remaining.remove(best)
        picked += best
    }
    val scored = picked.map {
        val score = scores.getValue(it.id)
        val road = roads[it.id]
        Suggestion(
            place = it,
            reason = reason(it, score, prefs, road),
            kind = OnPhoneScorer.label(it),
            fit = (score.fit * 100).roundToInt(),
            road = road,
        )
    }
    return scored + OnPhoneScorer.pick(places, prefs, count - scored.size, alreadyPicked = picked, roads = roads)
}

/** Built only from the probabilities and the place data, so nothing is made up. */
private fun reason(place: Candidate, scores: PlaceScores, prefs: Preferences, road: RoadInfo?): String {
    val traits = listOf(
        scores.green to "green surroundings",
        scores.quiet to "away from town crowds",
        scores.dayTrip to "good for a day trip",
    ).mapNotNull { (probability, trait) ->
        when {
            probability == null || probability < LIKELY -> null
            probability < VERY_LIKELY -> "likely $trait"
            else -> "very likely $trait"
        }
    }
    val vehicle = VehicleFit.sentence(place, road, prefs.vehicle, OnPhoneScorer.isGreen(place))
    val summary = "$vehicle ${OnPhoneScorer.label(place)}. " +
        "Fit with your preferences: ${(scores.fit * 100).roundToInt()}%."
    val details = OnPhoneScorer.personalMatches(place, prefs) + traits
    if (details.isEmpty()) return summary
    return summary + " " + details.joinToString(", ").replaceFirstChar { it.uppercase() } + "."
}
