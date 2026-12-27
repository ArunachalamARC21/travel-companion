package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.RouteStop
import com.travelassistant.core.TownKnown

private const val COONOOR_GUIDE = "https://ootytourism.co.in/places-to-visit-in-coonoor"

/** Day the source pages below were read. Nothing here has been checked by visiting. */
const val FAMOUS_CHECKED_ON = "26 December 2026"

/** A town-wide speciality is shown if the route passes this close to the town. */
private const val TOWN_PASS_KM = 6.0

/** A map entry this close to a listed place is the same place. */
private const val SAME_LISTED_KM = 0.5

private fun place(
    name: String,
    kind: String,
    lat: Double,
    lng: Double,
    what: String,
    why: String,
    source: String,
    url: String,
) = RouteStop(name, kind, GeoPoint(lat, lng), 0.0, 0.0, what, why, source, url)

/**
 * Places checked against a source page, for Coimbatore to Malampuzha and to Coonoor. Each line says
 * only what that page says, and rests on that one page. Wikipedia is not used. No prices or opening
 * hours, since they could not be checked.
 */
internal val FAMOUS_PLACES = listOf(
    place(
        "Ramassery (idli village)", "Food", 10.7708, 76.7398, "Ramassery idli",
        "A village known for unusually soft idlis, steamed over a net on an earthen pot.", "Onmanorama",
        "https://www.onmanorama.com/food/features/2020/10/24/" +
            "ramassery-idli-delicacy-that-earned-kerala-village-global-fame.html",
    ),
    place(
        "Indian Bakery (by Coonoor bus stand)", "Food", 11.3437, 76.7947, "Varkey, a crisp flaky biscuit",
        "Recommended for varkey; go to the branch next to the bus stand, where this pin is.",
        "Ooty Tourism", COONOOR_GUIDE,
    ),
    place(
        "Highfield Tea Estate", "Shop", 11.3636, 76.8043, "Tea", "A tea shop on an estate above Coonoor.",
        "Ooty Tourism", COONOOR_GUIDE,
    ),
    place(
        "Sim's Park", "Sight", 11.3564, 76.7997, "Botanical garden",
        "30 acres with thousands of plant species.", "Ooty Tourism", COONOOR_GUIDE,
    ),
)

private fun known(town: String, lat: Double, lng: Double, what: String, why: String, source: String, url: String) =
    TownKnown(town, GeoPoint(lat, lng), what, why, source, url)

/** What a town is known for, where no particular shop could be sourced. */
internal val TOWN_SPECIALITIES = listOf(
    known(
        "Coonoor", 11.3459, 76.7965, "Cheese", "Sold at Nilgiris Store and Baker's Junction near Bedford circle.",
        "Ooty Tourism", COONOOR_GUIDE,
    ),
)

/** Listed places beside the route, in road order. */
internal fun famousAlong(points: List<GeoPoint>): List<RouteStop> =
    alongRoute(points, FAMOUS_PLACES.map(::asCandidate))
        .map { near ->
            FAMOUS_PLACES.first { it.name == near.place.name }.copy(atKm = near.atKm, offKm = near.offKm)
        }
        .sortedBy { it.atKm }

private const val THRISSUR = "https://thrissur.nic.in/%e0%b4%b5%e0%b4%bf%e0%b4%a8%e0%b5%87%e0%b4%be%e0%b4%a6-" +
    "%e0%b4%b8%e0%b4%9e%e0%b5%8d%e0%b4%9a%e0%b4%be%e0%b4%b0-%e0%b4%95%e0%b5%87%e0%b4%a8%e0%b5%8d%e0%b4%a6" +
    "%e0%b5%8d%e0%b4%b0%e0%b4%99%e0%b5%8d%e0%b4%99/"
private const val NILGIRIS = "https://nilgiris.nic.in/tourism/tourist-places/"
private const val MYSURU = "https://mysore.nic.in/en/tourist-places/"
private const val DTPC = "https://www.dtpcpalakkad.com/destination/"

private fun thrissur(name: String, kind: String, lat: Double, lng: Double, why: String) =
    place(name, kind, lat, lng, "", why, "Thrissur district", THRISSUR)

private val malampuzhaDam = place(
    "Malampuzha Dam", "Dam", 10.8285, 76.6857, "",
    "Completed in 1955 on the Malampuzha river; Kerala's second-largest dam and reservoir.",
    "DTPC Palakkad", DTPC + "malampuzha-dam",
)

/** Places official district or tourism-council pages name, with what those pages say. */
private val MUST_VISIT: List<Pair<List<String>, List<RouteStop>>> = listOf(
    listOf("thrissur", "trichur") to listOf(
        thrissur(
            "Athirappilly waterfall", "Waterfall", 10.2881, 76.5585,
            "Called the Niagara of Kerala and the state's most visited; in the district, well outside the city.",
        ),
        thrissur(
            "Shakthan Thampuran Palace", "Palace", 10.5313, 76.2161,
            "Rebuilt in Kerala-Dutch style in 1795 by Raja Rama Varma Thampuran of Kochi.",
        ),
        thrissur(
            "Punnathur Kotta", "Elephant park", 10.6143, 76.0303,
            "Where the Guruvayur Devaswom keeps about 60 elephants, 3 km from Guruvayur temple.",
        ),
    ),
    listOf("coonoor") to listOf(
        place(
            "Sim's Park", "Botanical garden", 11.3564, 76.7997, "",
            "A park and botanical garden laid out over a century ago along the land's contours.",
            "Nilgiris district", NILGIRIS,
        ),
        place(
            "Lamb's Rock", "Viewpoint", 11.3517, 76.8369, "",
            "Among the most popular picnic spots near Coonoor.", "Nilgiris district", NILGIRIS,
        ),
    ),
    listOf("ooty", "udhagamandalam", "udagamandalam") to listOf(
        place(
            "Doddabetta", "Peak", 11.4007, 76.7357, "",
            "The highest peak in Tamil Nadu, 2,623 m.", "Nilgiris district", NILGIRIS,
        ),
    ),
    listOf("mysuru", "mysore") to listOf(
        place(
            "Mysore Palace", "Palace", 12.3053, 76.6539, "",
            "The city's historical palace, also called Amba Vilas.", "Mysuru district", MYSURU,
        ),
        place(
            "Chamundi Hill", "Hill", 12.2724, 76.6704, "",
            "The Chamundeswari temple stands on top, about 3,489 ft up.", "Mysuru district", MYSURU,
        ),
        place(
            "St Philomena's Church", "Church", 12.3210, 76.6583, "",
            "Built in 1804 in Gothic style.", "Mysuru district", MYSURU,
        ),
    ),
    listOf("malampuzha") to listOf(
        malampuzhaDam,
        place(
            "Malampuzha Garden", "Garden", 10.8310, 76.6816, "",
            "A rock garden made from waste bangles and tiles, the Yakshi sculpture and a ropeway, beside the dam.",
            "DTPC Palakkad", DTPC + "malampuzha-dam",
        ),
    ),
    listOf("palakkad", "palghat") to listOf(
        place(
            "Palakkad Fort", "Fort", 10.7637, 76.6559, "",
            "Also called Tipu's Fort; built in its present form around 1766, in the town centre.",
            "DTPC Palakkad", DTPC + "palakkad-fort",
        ),
        malampuzhaDam,
        place(
            "Nelliyampathy", "Hill station", 10.5349, 76.6933, "",
            "Western Ghats hills with tea, coffee and orange gardens, about 60 km from Palakkad.",
            "DTPC Palakkad", DTPC + "nelliyampathy",
        ),
    ),
)

/** The must-visit list for a destination, [atKm] along the road. Empty if none has been sourced. */
internal fun mustVisit(name: String, point: GeoPoint, atKm: Double): List<RouteStop> =
    MUST_VISIT.firstOrNull { (words, _) -> words.any { name.contains(it, ignoreCase = true) } }
        ?.second.orEmpty()
        .map { it.copy(what = null, atKm = atKm, offKm = distanceKm(point, it.point)) }

/** Specialities of the towns the route passes through or ends in. */
internal fun specialitiesAlong(points: List<GeoPoint>): List<TownKnown> {
    if (points.isEmpty()) return emptyList()
    return TOWN_SPECIALITIES.filter { town -> points.any { distanceKm(it, town.point) <= TOWN_PASS_KM } }
}

/** True if a map entry is one of the listed places, so it is not offered twice. */
internal fun isListed(stop: RouteStop, listed: List<RouteStop>): Boolean = listed.any {
    distanceKm(it.point, stop.point) < SAME_LISTED_KM || it.name.startsWith(stop.name, ignoreCase = true)
}

private fun asCandidate(stop: RouteStop) =
    com.travelassistant.core.Candidate(stop.name, stop.name, stop.point, emptyList(), "", 0.0)
