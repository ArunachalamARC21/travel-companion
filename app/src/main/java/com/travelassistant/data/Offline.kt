package com.travelassistant.data

import com.travelassistant.core.Drive
import com.travelassistant.core.Extras
import com.travelassistant.core.Via
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.OfflineFiles
import com.travelassistant.core.RoutePlan
import com.travelassistant.core.RoutePlanner
import com.travelassistant.core.Vehicle
import com.travelassistant.core.Workers
import java.io.File
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class PhoneFiles(
    directory: File,
    private val downloader: AreaMapDownloader,
    private val manager: Manager,
) : OfflineFiles {
    private val map = File(directory, "area.pmtiles")
    val roads = File(directory, "roads.tar")

    override val mapPath: String get() = map.absolutePath
    override fun mapBytes(): Long = map.length()
    override fun roadBytes(): Long = roads.length()

    override suspend fun saveMap(points: List<GeoPoint>, progress: (Float) -> Unit): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                manager.run(Workers.SAVE_AREA_MAP) {
                    // The worker's own scope, so that its time limit stops the download.
                    val job = currentCoroutineContext()
                    downloader.download(points, map, { job.ensureActive() }, progress)
                }
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val cause = e.cause?.message.takeIf { e.cause is IllegalArgumentException }
                Result.failure(Exception(cause ?: "Couldn't save the map. Check your internet connection and try again."))
            }
        }

    override suspend fun importRoads(source: () -> InputStream): Result<Unit> = withContext(Dispatchers.IO) {
        val partial = File(roads.path + ".part")
        try {
            partial.parentFile?.mkdirs()
            source().use { input -> partial.outputStream().use { input.copyTo(it) } }
            require(looksLikeRoadFile(partial)) { "That isn't a road file built for this app." }
            if (roads.exists()) roads.delete()
            check(partial.renameTo(roads))
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            Result.failure(Exception(e.message))
        } catch (e: Exception) {
            Result.failure(Exception("Couldn't copy the road file. Check the free space on the phone."))
        } finally {
            partial.delete()
        }
    }
}

/** A tar archive whose first entry is Valhalla's index or a road tile. */
internal fun looksLikeRoadFile(file: File): Boolean {
    if (file.length() < 512) return false
    val header = ByteArray(512)
    file.inputStream().use { if (it.read(header) < 512) return false }
    val name = String(header, 0, 100).substringBefore('\u0000')
    return String(header, 257, 5) == "ustar" && (name.endsWith("index.bin") || name.endsWith(".gph"))
}

/** Uses the server when it can be reached and the road file on the phone when it can't. */
internal class FallbackPlanner(
    private val online: RoutePlanner,
    /** Null until a road file has been imported. */
    private val offline: () -> RoutePlanner?,
) : RoutePlanner {
    override suspend fun plan(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, extras: Extras): Result<RoutePlan> {
        val first = online.plan(from, to, vehicle, extras)
        if (first.isSuccess) return first
        val local = offline() ?: return first
        return local.plan(from, to, vehicle, extras)
            .map { it.copy(verdict = "Worked out on your phone. ${it.verdict}") }
            .recoverCatching {
                throw Exception("No route: the server can't be reached and the road file doesn't cover this trip.")
            }
    }

    override suspend fun drive(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, via: List<Via>): Result<Drive> {
        val first = online.drive(from, to, vehicle, via)
        if (first.isSuccess) return first
        val local = offline()?.drive(from, to, vehicle, via)
        return local?.takeIf { it.isSuccess } ?: first
    }
}
