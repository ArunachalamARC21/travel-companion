package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_KM = 6371.0088

/** Straight-line (haversine) distance. */
internal fun distanceKm(a: GeoPoint, b: GeoPoint): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLng = Math.toRadians(b.lng - a.lng)
    val h = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2) * sin(dLng / 2)
    return 2 * EARTH_RADIUS_KM * asin(min(1.0, sqrt(h)))
}

internal data class Rectangle(val low: GeoPoint, val high: GeoPoint)

/** A box that contains the circle of [radiusKm] around [center]. Not meant for the poles or date line. */
internal fun boundingBox(center: GeoPoint, radiusKm: Double): Rectangle {
    val dLat = Math.toDegrees(radiusKm / EARTH_RADIUS_KM)
    // Use the latitude edge farthest from the equator so the box is never too narrow.
    val widest = min(89.0, kotlin.math.abs(center.lat) + dLat)
    val dLng = dLat / cos(Math.toRadians(widest))
    return Rectangle(
        low = GeoPoint(center.lat - dLat, center.lng - dLng),
        high = GeoPoint(center.lat + dLat, center.lng + dLng),
    )
}
