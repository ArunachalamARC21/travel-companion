package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.TemporaryException
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan
import kotlin.math.cos
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Street-level zoom; MapLibre enlarges these tiles when zoomed in further. */
private const val MAP_MAX_ZOOM = 14

/** About 5 km around the trip. */
private const val PADDING_DEGREES = 0.05

/** Widest area that can be saved, so a mistake cannot fill the phone. */
private const val MAX_SPAN_DEGREES = 2.5

/** Tiles this close together in the source are fetched in one request. */
private const val JOIN_GAP_BYTES = 64 * 1024L
private const val MAX_REQUEST_BYTES = 4 * 1024 * 1024L

/** The box around [points] with some room on every side. */
internal fun areaAround(points: List<GeoPoint>): PmTiles.Bounds {
    require(points.isNotEmpty()) { "Nothing to cover" }
    val bounds = PmTiles.Bounds(
        west = points.minOf { it.lng } - PADDING_DEGREES,
        south = points.minOf { it.lat } - PADDING_DEGREES,
        east = points.maxOf { it.lng } + PADDING_DEGREES,
        north = points.maxOf { it.lat } + PADDING_DEGREES,
    )
    require(bounds.east - bounds.west <= MAX_SPAN_DEGREES && bounds.north - bounds.south <= MAX_SPAN_DEGREES) {
        "The trip covers too large an area to save"
    }
    return bounds
}

/** Ids of every tile touching [bounds], for zoom 0 up to [maxZoom]. */
internal fun tilesIn(bounds: PmTiles.Bounds, maxZoom: Int): List<Long> {
    val ids = mutableListOf<Long>()
    for (z in 0..maxZoom) {
        val n = 1 shl z
        fun column(lng: Double) = floor((lng + 180) / 360 * n).toInt().coerceIn(0, n - 1)
        fun row(lat: Double): Int {
            val radians = Math.toRadians(lat)
            return floor((1 - ln(tan(radians) + 1 / cos(radians)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
        }
        for (x in column(bounds.west)..column(bounds.east)) {
            for (y in row(bounds.north)..row(bounds.south)) ids += PmTiles.tileId(z, x, y)
        }
    }
    return ids.sorted()
}

/** Cuts one area out of the public Protomaps build and saves it on the phone as its own map file. */
internal class AreaMapDownloader(
    private val client: OkHttpClient,
    /** Address of the build for a date such as 20261225. */
    private val buildUrl: (String) -> HttpUrl,
    private val today: () -> LocalDate = { LocalDate.now(ZoneOffset.UTC) },
) {
    private fun range(url: HttpUrl, offset: Long, length: Long): ByteArray {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Range", "bytes=$offset-${offset + length - 1}")
            .build()
        client.newCall(request).execute().use { reply ->
            if (reply.code == 429 || reply.code >= 500) throw TemporaryException("Map server is busy")
            check(reply.code == 206) { "Map server did not return the part asked for" }
            return reply.body.bytes()
        }
    }

    /** Builds appear daily and are kept about a week. */
    private fun newestBuild(): Pair<HttpUrl, ByteArray> {
        for (age in 0L..7L) {
            val url = buildUrl(today().minusDays(age).format(DateTimeFormatter.BASIC_ISO_DATE))
            try {
                return url to range(url, 0, PmTiles.FIRST_READ_BYTES.toLong())
            } catch (e: IllegalStateException) {
                continue
            }
        }
        error("No recent map build was found")
    }

    /**
     * Writes the area around [points] to [target], reporting progress from 0 to 1. Blocking: call
     * off the main thread. [keepGoing] is checked between requests so the work can be cancelled.
     */
    fun download(
        points: List<GeoPoint>,
        target: File,
        keepGoing: () -> Unit = {},
        progress: (Float) -> Unit = {},
    ) {
        val bounds = areaAround(points)
        val (url, first) = newestBuild()
        val header = PmTiles.header(first)

        fun directory(offset: Long, length: Long, bytes: ByteArray? = null) = PmTiles.directory(
            PmTiles.decompress(bytes ?: range(url, offset, length), header.internalCompression),
        )

        val root = directory(
            header.rootOffset, header.rootLength,
            first.copyOfRange(header.rootOffset.toInt(), (header.rootOffset + header.rootLength).toInt()),
        )
        val leaves = HashMap<Long, List<PmTiles.Entry>>()
        fun locate(id: Long): PmTiles.Entry? {
            var entries = root
            repeat(4) {
                val entry = PmTiles.find(entries, id) ?: return null
                if (entry.runLength > 0) return entry
                entries = leaves.getOrPut(entry.offset) {
                    keepGoing()
                    directory(header.leavesOffset + entry.offset, entry.length.toLong())
                }
            }
            return null
        }

        val maxZoom = min(MAP_MAX_ZOOM, header.maxZoom)
        val wanted = tilesIn(bounds, maxZoom).mapNotNull { id -> locate(id)?.let { id to it } }
        check(wanted.isNotEmpty()) { "The map has nothing for this area" }

        // Several tiles can share the same bytes (open water), so each piece is fetched once.
        val pieces = wanted.map { it.second }.distinctBy { it.offset }.sortedBy { it.offset }
        val groups = mutableListOf<MutableList<PmTiles.Entry>>()
        for (piece in pieces) {
            val group = groups.lastOrNull()
            if (group != null &&
                piece.offset - (group.last().offset + group.last().length) <= JOIN_GAP_BYTES &&
                piece.offset + piece.length - group.first().offset <= MAX_REQUEST_BYTES
            ) {
                group += piece
            } else {
                groups += mutableListOf(piece)
            }
        }

        target.parentFile?.mkdirs()
        val data = File(target.path + ".data")
        val partial = File(target.path + ".part")
        try {
            val newOffsets = HashMap<Long, Long>()
            data.outputStream().use { out ->
                var written = 0L
                groups.forEachIndexed { index, group ->
                    keepGoing()
                    val start = group.first().offset
                    val length = group.maxOf { it.offset + it.length } - start
                    val bytes = range(url, header.dataOffset + start, length)
                    for (piece in group) {
                        out.write(bytes, (piece.offset - start).toInt(), piece.length)
                        newOffsets[piece.offset] = written
                        written += piece.length
                    }
                    progress((index + 1f) / groups.size)
                }
            }
            val entries = wanted.map { (id, entry) -> PmTiles.Entry(id, newOffsets.getValue(entry.offset), entry.length, 1) }
            val metadata = if (header.metadataLength > 0) {
                range(url, header.metadataOffset, header.metadataLength)
            } else {
                ByteArray(0)
            }
            val saved = PmTiles.Header(
                0, 0, 0, 0, 0, 0, header.internalCompression, header.tileCompression, header.tileType,
                header.minZoom, max(header.minZoom, maxZoom),
            )
            partial.outputStream().use { out ->
                out.write(PmTiles.prefix(saved, metadata, entries, data.length(), bounds))
                data.inputStream().use { it.copyTo(out) }
            }
            if (target.exists()) target.delete()
            check(partial.renameTo(target)) { "Couldn't save the map" }
        } finally {
            data.delete()
            partial.delete()
        }
    }

    /** For tests: reads back the tile stored for [id] in a saved file. */
    internal fun readTile(file: File, id: Long): ByteArray? = RandomAccessFile(file, "r").use { raf ->
        fun read(offset: Long, length: Int) = ByteArray(length).also {
            raf.seek(offset)
            raf.readFully(it)
        }
        val header = PmTiles.header(read(0, PmTiles.HEADER_BYTES))
        var offset = header.rootOffset
        var length = header.rootLength.toInt()
        repeat(4) {
            val entries = PmTiles.directory(PmTiles.decompress(read(offset, length), header.internalCompression))
            val entry = PmTiles.find(entries, id) ?: return null
            if (entry.runLength > 0) return read(header.dataOffset + entry.offset, entry.length)
            offset = header.leavesOffset + entry.offset
            length = entry.length
        }
        null
    }
}
