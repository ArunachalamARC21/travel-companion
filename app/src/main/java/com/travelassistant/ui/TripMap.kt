package com.travelassistant.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.travelassistant.core.GeoPoint
import java.io.File
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import kotlinx.serialization.json.JsonPrimitive
import org.maplibre.android.style.sources.GeoJsonSource

/** Free online map for trips that have not been saved yet. No key is needed. */
private const val ONLINE_STYLE = "https://tiles.openfreemap.org/styles/liberty"

private const val EDGE_PADDING_PX = 80

/** A route to draw, in a colour such as "#2F6A3B". */
data class MapLine(val points: List<GeoPoint>, val colour: String, val dashed: Boolean = false)

/** A dot on the map, with a name under it when [label] is not empty. */
data class MapStop(val point: GeoPoint, val label: String = "")

private fun coordinates(p: GeoPoint) = "[${p.lng},${p.lat}]"

private fun collection(features: List<String>) =
    """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""

private fun lines(lines: List<MapLine>) = collection(
    lines.filter { it.points.size > 1 }.map { line ->
        """{"type":"Feature","properties":{"colour":"${line.colour}","dashed":${line.dashed}},""" +
            """"geometry":{"type":"LineString",""" +
            """"coordinates":[${line.points.joinToString(",", transform = ::coordinates)}]}}"""
    },
)

private fun dots(stops: List<MapStop>) = collection(
    stops.map {
        """{"type":"Feature","properties":{"name":${JsonPrimitive(it.label)}},""" +
            """"geometry":{"type":"Point","coordinates":${coordinates(it.point)}}}"""
    },
)

/**
 * A map with routes, stops and the current position. [savedMap] is the path of the area file on the
 * phone; when it is null the map is loaded from the internet.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun TripMap(
    savedMap: String?,
    routes: List<MapLine>,
    stops: List<MapStop>,
    position: GeoPoint?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // "Save again" writes to the same path, so the file's time is part of what makes a map new.
    val version = savedMap?.let { File(it).lastModified() } ?: 0L
    var style by remember(savedMap, version) { mutableStateOf<Style?>(null) }
    val view = remember(savedMap, version) {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(Bundle())
            // Stops a scrolling list from taking over the map's gestures.
            setOnTouchListener { v, _ ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(view, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        view.getMapAsync { map ->
            val builder = if (savedMap == null) {
                Style.Builder().fromUri(ONLINE_STYLE)
            } else {
                val json = context.assets.open("map_style.json").bufferedReader().use { it.readText() }
                Style.Builder().fromJson(json.replace("{TILES}", "pmtiles://file://$savedMap"))
            }
            map.setStyle(builder) { loaded ->
                loaded.addSource(GeoJsonSource("routes", lines(emptyList())))
                loaded.addSource(GeoJsonSource("stops", dots(emptyList())))
                loaded.addSource(GeoJsonSource("me", dots(emptyList())))
                // Dashes cannot be set per line, so dashed and solid lines have a layer each.
                for (dashed in listOf(true, false)) {
                    val layer = LineLayer(if (dashed) "dashed-lines" else "route-lines", "routes").withProperties(
                        PropertyFactory.lineColor(Expression.toColor(Expression.get("colour"))),
                        PropertyFactory.lineWidth(5f),
                    )
                    if (dashed) layer.setProperties(PropertyFactory.lineDasharray(arrayOf(1.5f, 1f)))
                    layer.setFilter(Expression.eq(Expression.get("dashed"), Expression.literal(dashed)))
                    loaded.addLayer(layer)
                }
                loaded.addLayer(dotLayer("stop-dots", "stops", "#B3261E", 7f))
                loaded.addLayer(
                    SymbolLayer("stop-names", "stops").withProperties(
                        PropertyFactory.textField(Expression.get("name")),
                        PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                        PropertyFactory.textSize(12f),
                        PropertyFactory.textColor("#1B1B1B"),
                        PropertyFactory.textHaloColor("#FFFFFF"),
                        PropertyFactory.textHaloWidth(2f),
                        PropertyFactory.textAnchor("top"),
                        PropertyFactory.textOffset(arrayOf(0f, 0.8f)),
                    ),
                )
                loaded.addLayer(dotLayer("me-dot", "me", "#1A73E8", 9f))
                style = loaded
            }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            style = null
            view.onPause()
            view.onStop()
            view.onDestroy()
        }
    }

    // Draw, then frame the routes and stops. Moving position does not move the camera.
    DisposableEffect(style, routes, stops) {
        val loaded = style
        if (loaded != null) {
            loaded.getSourceAs<GeoJsonSource>("routes")?.setGeoJson(lines(routes))
            loaded.getSourceAs<GeoJsonSource>("stops")?.setGeoJson(dots(stops))
            val all = (routes.flatMap { it.points } + stops.map { it.point }).map { LatLng(it.lat, it.lng) }
            view.getMapAsync { map ->
                view.post {
                    if (all.distinct().size > 1) {
                        val bounds = LatLngBounds.Builder().includes(all).build()
                        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, EDGE_PADDING_PX))
                    } else if (all.size > 0) {
                        map.moveCamera(CameraUpdateFactory.newLatLngZoom(all.first(), 12.0))
                    }
                }
            }
        }
        onDispose {}
    }
    DisposableEffect(style, position) {
        style?.getSourceAs<GeoJsonSource>("me")?.setGeoJson(dots(listOfNotNull(position).map { MapStop(it) }))
        onDispose {}
    }

    // Keyed, because AndroidView otherwise keeps showing the first view it made.
    key(view) { AndroidView(factory = { view }, modifier = modifier) }
}

private fun dotLayer(id: String, source: String, colour: String, radius: Float) =
    CircleLayer(id, source).withProperties(
        PropertyFactory.circleColor(colour),
        PropertyFactory.circleRadius(radius),
        PropertyFactory.circleStrokeColor("#FFFFFF"),
        PropertyFactory.circleStrokeWidth(2f),
    )

/** GPS needs precise location permission and the phone's location switch. */
fun canShowPosition(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
        isLocationOn(context)

/** Position from GPS while the screen is open. Works in flight mode. Null until the first reading. */
@SuppressLint("MissingPermission")
@Composable
fun rememberPosition(enabled: Boolean): GeoPoint? {
    val context: Context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var position by remember { mutableStateOf<GeoPoint?>(null) }
    DisposableEffect(enabled, lifecycle) {
        val manager = context.getSystemService(LocationManager::class.java)
        val listener = LocationListener { at: Location -> position = GeoPoint(at.latitude, at.longitude) }
        // Only while the app is on screen.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && enabled && canShowPosition(context)) {
                if (LocationManager.GPS_PROVIDER in manager.allProviders) {
                    runCatching { manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000, 5f, listener) }
                }
            }
            if (event == Lifecycle.Event.ON_STOP) manager.removeUpdates(listener)
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            manager.removeUpdates(listener)
        }
    }
    return position
}
