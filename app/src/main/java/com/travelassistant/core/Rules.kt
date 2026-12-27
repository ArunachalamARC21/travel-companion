package com.travelassistant.core

/**
 * A road or place element carrying access tags. [onRoute] is true if the route runs along it, and
 * [near] names the stop it is beside.
 */
data class RuleElement(
    val name: String,
    val tags: Map<String, String>,
    val onRoute: Boolean = false,
    val near: String? = null,
)

/** Reads the map's access tags along a route and around its stops. */
fun interface RuleFinder {
    suspend fun find(route: List<GeoPoint>, stops: List<Stop>): Result<List<RuleElement>>
}

/**
 * Something to be careful about. [place] is null for one about the road or the area. There is no
 * opposite of this: finding nothing never means that something is allowed.
 */
data class Warning(
    val place: String?,
    val text: String,
    val source: String,
    val url: String? = null,
    val checkedOn: String? = null,
)
