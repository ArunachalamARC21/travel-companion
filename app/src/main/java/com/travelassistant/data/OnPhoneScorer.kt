package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.Preferences
import com.travelassistant.core.RoadInfo
import com.travelassistant.core.Suggestion

/** Ranks places without any network call. */
internal object OnPhoneScorer {

    private enum class Category(val label: String, val green: Boolean) {
        WATERFALL("Waterfall", true),
        DAM("Dam or reservoir", false),
        VIEWPOINT("Viewpoint", true),
        WILDLIFE("Wildlife area", true),
        FOREST("Forest area", true),
        HILL("Mountain or hill", true),
        BEACH("Beach", true),
        NATURE("Outdoor spot", true),
        OTHER("Place", false),
    }

    private val namePatterns = listOf(
        Category.WATERFALL to Regex("\\b(water ?falls?|falls|aruvi)\\b"),
        Category.DAM to Regex("\\b(dam|reservoir)\\b"),
        Category.VIEWPOINT to Regex("\\bview ?(point|tower)\\b"),
        Category.WILDLIFE to Regex("\\b(wildlife|tiger reserve|national park|bird sanctuary)\\b"),
        Category.FOREST to Regex("\\bforest\\b"),
        Category.HILL to Regex("\\b(hills?|peak|malai|betta)\\b"),
    )

    /** OpenStreetMap tag values, used when the name says nothing. */
    private val typeCategories = mapOf(
        "waterfall" to Category.WATERFALL,
        "dam" to Category.DAM,
        "viewpoint" to Category.VIEWPOINT,
        "national_park" to Category.WILDLIFE,
        "protected_area" to Category.WILDLIFE,
        "nature_reserve" to Category.NATURE,
        "peak" to Category.HILL,
        "beach" to Category.BEACH,
    )

    /** Names that point to a town outing rather than a scenic stop. */
    private val townNames =
        Regex("\\b(museum|statue|mall|theatre|theater|theme park|amusement|zoo|stadium)\\b")

    private fun category(place: Candidate): Category {
        val name = place.name.lowercase()
        namePatterns.firstOrNull { it.second.containsMatchIn(name) }?.let { return it.first }
        return place.types.firstNotNullOfOrNull { typeCategories[it] } ?: Category.OTHER
    }

    private fun usualSpot(place: Candidate, prefs: Preferences): String? {
        val text = "${place.name} ${place.address}"
        return prefs.usualSpots.firstOrNull { it.isNotBlank() && text.contains(it.trim(), ignoreCase = true) }
    }

    private fun likesGreen(prefs: Preferences): String? = prefs.likes.firstOrNull { like ->
        listOf("forest", "green", "scenic", "nature").any { like.contains(it, ignoreCase = true) }
    }

    /** A like such as "temples" or "beaches" found in the place's name or types. */
    private fun matchedLike(place: Candidate, prefs: Preferences): String? {
        val text = "${place.name} ${place.types.joinToString(" ")}".lowercase()
        return prefs.likes.firstOrNull { like ->
            val word = like.trim().lowercase().removeSuffix("es").removeSuffix("s")
            word.length >= 4 && word in text
        }
    }

    /** What kind of place this is, in words. */
    fun label(place: Candidate): String = category(place).label

    /** Which of the user's own likes and usual spots this place matches, in words. */
    fun personalMatches(place: Candidate, prefs: Preferences): List<String> = listOfNotNull(
        matchedLike(place, prefs)?.let { "matches your liking for $it" },
        usualSpot(place, prefs)?.let { "linked to your usual spot $it" },
    )

    /** Two entries this close are most likely one outing, so only one should be suggested. */
    fun sameSpot(a: Candidate, b: Candidate): Boolean = distanceKm(a.location, b.location) < 1.0

    fun isGreen(place: Candidate): Boolean = category(place).green

    fun score(place: Candidate, prefs: Preferences, road: RoadInfo? = null): Double {
        val category = category(place)
        var score = when (category) {
            Category.OTHER -> 0.0
            Category.NATURE -> 20.0
            else -> 30.0
        }
        if (category.green && likesGreen(prefs) != null) score += 10.0
        val wantsForest = prefs.likes.any { it.contains("forest", ignoreCase = true) }
        if (wantsForest && (category == Category.FOREST || category == Category.WILDLIFE)) score += 10.0
        if (prefs.likes.any { it.contains("water", ignoreCase = true) } &&
            (category == Category.WATERFALL || category == Category.DAM)
        ) {
            score += 10.0
        }

        // Very close to the origin usually means in town.
        score += when {
            place.distanceKm < 10 -> -30.0
            place.distanceKm < 20 -> -10.0
            place.distanceKm <= 75 -> 15.0
            else -> 5.0
        }
        score += 100 * VehicleFit.adjust(place, road, prefs.vehicle, category.green)

        if (matchedLike(place, prefs) != null) score += 35.0
        if (usualSpot(place, prefs) != null) score += 12.0
        if (townNames.containsMatchIn(place.name.lowercase())) score -= 40.0
        if (prefs.avoid.any { avoid ->
                val word = avoid.trim().removeSuffix("s")
                word.isNotBlank() && (place.name.contains(word, ignoreCase = true) ||
                    place.types.any { it.contains(word, ignoreCase = true) })
            }) {
            score -= 40.0
        }
        return score
    }

    private fun reason(place: Candidate, prefs: Preferences, road: RoadInfo?): String {
        val category = category(place)
        val parts = mutableListOf(category.label)
        likesGreen(prefs)?.takeIf { category.green }?.let { parts += "suits your liking for $it" }
        parts += personalMatches(place, prefs)
        if (parts.size == 1 && place.distanceKm <= 75) {
            prefs.likes.firstOrNull { it.contains("day trip", ignoreCase = true) }
                ?.let { parts += "close enough for your liking for $it" }
        }
        return VehicleFit.sentence(place, road, prefs.vehicle, category.green) + " " + parts.joinToString("; ") + "."
    }

    /**
     * Picks up to [count] places, lowering the score of categories already chosen so the set is
     * varied. [alreadyPicked] places are skipped but count towards that variety.
     */
    fun pick(
        candidates: List<Candidate>,
        prefs: Preferences,
        count: Int,
        alreadyPicked: List<Candidate> = emptyList(),
        roads: Map<String, RoadInfo> = emptyMap(),
    ): List<Suggestion> {
        val taken = alreadyPicked.map { it.id }.toSet()
        val remaining = candidates.filter { it.id !in taken }.toMutableList()
        val used = alreadyPicked.groupingBy { category(it) }.eachCount().toMutableMap()
        val picks = mutableListOf<Suggestion>()
        while (picks.size < count && remaining.isNotEmpty()) {
            val chosen = alreadyPicked + picks.map { it.place }
            val best = remaining.maxBy { place ->
                score(place, prefs, roads[place.id]) - 15.0 * (used[category(place)] ?: 0) -
                    if (chosen.any { sameSpot(it, place) }) 1000.0 else 0.0
            }
            remaining.remove(best)
            used[category(best)] = (used[category(best)] ?: 0) + 1
            val road = roads[best.id]
            picks += Suggestion(best, reason(best, prefs, road), label(best), road = road)
        }
        return picks
    }
}
