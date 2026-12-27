package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Stop
import com.travelassistant.core.Warning
import java.time.DayOfWeek
import java.time.LocalDate

/** Day the official pages below were read. */
internal const val RULES_CHECKED_ON = "26 December 2026"

private const val NILGIRIS = "https://nilgiris.nic.in/"
private const val MALAMPUZHA = "https://www.keralatourism.org/destination/malampuzha-dam-garden-palakkad/124/"

/** A rule for places within [radiusKm] of [point]. With [day], it holds only on that day of the week. */
internal class ListedRule(
    val area: String,
    val point: GeoPoint,
    val radiusKm: Double,
    val text: String,
    val source: String,
    val url: String,
    val day: DayOfWeek? = null,
)

private val MALAMPUZHA_AT = GeoPoint(10.8302, 76.6838)

/** Only what an official page says. */
internal val LISTED_RULES = listOf(
    ListedRule(
        "Kalhatti ghat road", GeoPoint(11.4795, 76.6790), 3.0,
        "Tourist vehicles are not permitted. Only TN-43 and local vehicles may use it.",
        "Nilgiris district notice, 29 April 2026",
        NILGIRIS + "p-r-no220-tourist-vehicles-are-not-permitted-to-travel-via-the-kalhatti-mountain-road-in-the-nilgiris-district/",
    ),
    ListedRule(
        "Coonoor (Nilgiris)", GeoPoint(11.3459, 76.7965), 8.0,
        "The Nilgiris district uses an e-pass. Its page doesn't say which vehicles need one, so check before you go.",
        "Nilgiris district website", NILGIRIS,
    ),
    ListedRule(
        "Ooty (Nilgiris)", GeoPoint(11.4127, 76.7031), 8.0,
        "The Nilgiris district uses an e-pass. Its page doesn't say which vehicles need one, so check before you go.",
        "Nilgiris district website", NILGIRIS,
    ),
    ListedRule(
        "Malampuzha", MALAMPUZHA_AT, 1.5,
        "An undated alert says the garden is closed until further notice; the ropeway and dam are open.",
        "Kerala Tourism", MALAMPUZHA,
    ),
    ListedRule(
        "Malampuzha", MALAMPUZHA_AT, 1.5, "The snake park is closed on Mondays.",
        "Kerala Tourism", MALAMPUZHA, DayOfWeek.MONDAY,
    ),
    ListedRule(
        "Malampuzha", MALAMPUZHA_AT, 1.5, "The swimming pool is closed on Tuesdays.",
        "Palakkad district website", "https://palakkad.nic.in/en/gardens/", DayOfWeek.TUESDAY,
    ),
    ListedRule(
        "Silent Valley", GeoPoint(11.0644, 76.5401), 5.0,
        "The Sairandhri visit is by jeep or bus of the forest agency, not your own vehicle.",
        "Kerala Tourism", "https://keralatourism.org/ecotourism/trekking-programs/trek-silent-valley/1/",
    ),
)

/** Listed rules for places the route comes near on [date], put under the stop they are about if there is one. */
internal fun listedWarnings(points: List<GeoPoint>, date: LocalDate, stops: List<Stop> = emptyList()): List<Warning> {
    val line = thinned(points, 0.5).map { it.first }
    return LISTED_RULES
        .filter { rule -> rule.day == null || rule.day == date.dayOfWeek }
        .filter { rule -> line.any { distanceKm(it, rule.point) <= rule.radiusKm } }
        .map { rule ->
            val stop = stops.firstOrNull { distanceKm(it.point, rule.point) <= rule.radiusKm }
            Warning(stop?.name, "${rule.area}: ${rule.text}", rule.source, rule.url, RULES_CHECKED_ON)
        }
        .distinctBy { it.text.substringAfter(": ") }
}
