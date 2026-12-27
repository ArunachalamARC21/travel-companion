package com.travelassistant.data

import com.travelassistant.core.RuleElement
import com.travelassistant.core.Vehicle
import com.travelassistant.core.Warning
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

private const val MAP = "OpenStreetMap"

/** The access keys that apply to a vehicle, the most particular first. */
private fun keys(vehicle: Vehicle) =
    listOf(if (vehicle.isCar) "motorcar" else "motorcycle", "motor_vehicle", "vehicle", "access")

/** Rules the route service already obeys, so on the route itself they can only be a wrong match. */
private val ROUTED_AROUND = setOf("closed to your vehicle", "public transport only")

private val BARRED = mapOf("no" to "closed to your vehicle", "private" to "private", "permit" to "permit needed")

/** What the plain tags say against this vehicle, or null. That is not the same as allowed. */
private fun plainRule(tags: Map<String, String>, vehicle: Vehicle): String? {
    val value = keys(vehicle).firstNotNullOfOrNull { tags[it] } ?: return null
    val buses = listOf("bus", "psv", "tourist_bus").any { tags[it] == "yes" || tags[it] == "designated" }
    return if (value == "no" && buses) "public transport only" else BARRED[value]
}

private val RULE_BREAK = Regex(";(?![^()]*\\))")

/** What conditional tags such as "no @ (22:00-05:00)" mean on [date]. */
private fun timedRules(tags: Map<String, String>, vehicle: Vehicle, date: LocalDate): List<String> {
    val text = keys(vehicle).firstNotNullOfOrNull { tags["$it:conditional"] } ?: return emptyList()
    val day = date.dayOfWeek
    val dayName = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    return text.split(RULE_BREAK).mapNotNull { rule ->
        val value = rule.substringBefore('@').trim()
        val condition = rule.substringAfter('@', "").trim().removeSurrounding("(", ")").trim()
        val open = value == "yes" || value == "permissive" || value == "designated"
        val barred = BARRED[value]
        if (condition.isEmpty() || (!open && barred == null)) return@mapNotNull "dated rule to check: ${rule.trim()}"
        val hours = parseHours(condition.replace(Regex("\\s*-\\s*"), "-"))
        when {
            // Months, dates and the like are shown as written rather than worked out.
            hours == null -> "dated rule to check: ${rule.trim()}"
            open && !hours.openOn(day) -> "not open to your vehicle on a $dayName ($condition)"
            open -> "open to your vehicle only $condition"
            hours.openOn(day) -> "$barred at these times: $condition"
            else -> null
        }
    }
}

/** Warnings from map tags, for [vehicle] on [date]. */
internal fun mapWarnings(elements: List<RuleElement>, vehicle: Vehicle, date: LocalDate): List<Warning> =
    elements.flatMap { element ->
        val plain = plainRule(element.tags, vehicle)?.takeUnless { element.onRoute && it in ROUTED_AROUND }
        val found = listOfNotNull(plain) + timedRules(element.tags, vehicle, date)
        val surface = "unpaved road or track close by, on the map"
            .takeIf { element.tags[ROUGH_NEARBY] != null && vehicle != Vehicle.ROUGH }
        (found + listOfNotNull(surface)).map { rule ->
            val where = when {
                element.onRoute -> "Road on your route (${element.name})"
                element.near == element.name -> element.name
                else -> "Within 200 m: ${element.name}"
            }
            Warning(element.near, "$where: $rule", MAP)
        }
    }.distinct()

/** A warning if [hours] show the place never open on [date]. */
internal fun closedDay(place: String, hours: String?, date: LocalDate, source: String): Warning? {
    val week = hours?.let(::parseHours) ?: return null
    if (week.openOn(date.dayOfWeek)) return null
    val day = date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    return Warning(place, "Closed on ${day}s ($hours)", source)
}
