package com.travelassistant.core

import java.net.URLEncoder

/** The most stops a Google Maps link takes in the app. A phone browser keeps only 3. */
const val MAPS_MAX_STOPS = 9

/**
 * Links that open the trip in Google Maps, through [stops] in order. More stops than one link takes
 * are split into parts, each starting where the one before ends. A null [origin] means "from where I am".
 */
fun mapsLinks(origin: GeoPoint?, destination: GeoPoint, stops: List<GeoPoint>, vehicle: Vehicle): List<String> {
    fun text(p: GeoPoint) = URLEncoder.encode("${p.lat},${p.lng}", "UTF-8")
    val mode = if (vehicle.isCar) "driving" else "two-wheeler"
    val links = mutableListOf<String>()
    var start = origin
    var left = stops
    while (true) {
        val last = left.size <= MAPS_MAX_STOPS
        val through = left.take(MAPS_MAX_STOPS)
        val end = if (last) destination else left[MAPS_MAX_STOPS]
        links += buildString {
            append("https://www.google.com/maps/dir/?api=1")
            start?.let { append("&origin=").append(text(it)) }
            append("&destination=").append(text(end))
            if (through.isNotEmpty()) {
                append("&waypoints=").append(through.joinToString("%7C", transform = ::text))
            }
            append("&travelmode=").append(mode)
        }
        if (last) return links
        start = end
        left = left.drop(MAPS_MAX_STOPS + 1)
    }
}
