package com.travelassistant.core

/** Somewhere the companion can point to and guide to. [hours] as the map writes them, or null. */
data class NamedPlace(val name: String, val point: GeoPoint, val hours: String? = null)
