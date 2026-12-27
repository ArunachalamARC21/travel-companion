package com.travelassistant.core

import java.net.URLEncoder

/**
 * A Google search for a route, opened in the browser. The app never reads the results. Only town
 * names go in it, never a position. [from] is null when the start has no name.
 */
fun famousSearchLink(from: String?, to: String): String {
    val route = if (from.isNullOrBlank()) "on the road to $to" else "on the road from $from to $to"
    return "https://www.google.com/search?q=" +
        URLEncoder.encode("very famous places, food and shops $route", "UTF-8")
}
