package com.travelassistant.location

import android.content.Context
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Via
import com.travelassistant.data.RoadEdge
import com.travelassistant.data.RouteEngine
import com.travelassistant.data.ValhallaJson
import com.travelassistant.data.ValhallaRoute
import com.valhalla.valhalla.Valhalla
import com.valhalla.valhalla.config.ValhallaConfigFactory
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Valhalla running on the phone over the imported road file. No network is used. */
internal class PhoneRouteEngine(context: Context, private val roads: File) : RouteEngine {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private var engine: Valhalla? = null
    private var builtFor = 0L

    private suspend fun <T> use(block: (Valhalla) -> T): T = withContext(Dispatchers.Default) {
        mutex.withLock {
            // Rebuilt if a newer road file has been imported.
            if (engine == null || builtFor != roads.lastModified()) {
                engine?.close()
                engine = Valhalla(appContext, ValhallaConfigFactory.usingTileExtract(roads.absolutePath))
                builtFor = roads.lastModified()
            }
            block(engine!!)
        }
    }

    override suspend fun route(
        points: List<GeoPoint>,
        costing: String,
        options: Map<String, Double>,
        alternates: Int,
    ): List<ValhallaRoute> {
        val request = ValhallaJson.route(points, costing, options, alternates).toString()
        return use { ValhallaJson.parseRoutes(it.routeRaw(request)) }
    }

    override suspend fun avoiding(from: GeoPoint, to: GeoPoint, costing: String, areas: List<GeoPoint>): ValhallaRoute {
        val request = ValhallaJson.avoiding(from, to, costing, areas).toString()
        return use { ValhallaJson.parseRoutes(it.routeRaw(request)).first() }
    }

    override suspend fun via(from: GeoPoint, to: GeoPoint, via: List<Via>, costing: String): ValhallaRoute {
        val request = ValhallaJson.via(from, to, via, costing).toString()
        return use { ValhallaJson.parseRoutes(it.routeRaw(request)).first() }
    }

    override suspend fun edges(shape: String, costing: String): List<RoadEdge> {
        val request = ValhallaJson.trace(shape, costing).toString()
        return use { ValhallaJson.parseEdges(it.traceAttributesRaw(request)) }
    }
}
