package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import java.io.File
import java.time.LocalDate
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AreaMapTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val trip = listOf(GeoPoint(11.02, 76.96), GeoPoint(11.10, 76.73))

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    @Test
    fun tileNumbersFollowTheSpecification() {
        assertEquals(0, PmTiles.tileId(0, 0, 0))
        assertEquals(listOf(1L, 2L, 3L, 4L), listOf(0 to 0, 0 to 1, 1 to 1, 1 to 0).map { PmTiles.tileId(1, it.first, it.second) })
        assertEquals(5, PmTiles.tileId(2, 0, 0))
    }

    /** A source file holding every tile the trip needs, each with its own content. */
    private fun sourceFile(bounds: PmTiles.Bounds, maxZoom: Int): Pair<ByteArray, Map<Long, ByteArray>> {
        val ids = tilesIn(bounds, maxZoom)
        val tiles = ids.associateWith { "tile $it;".toByteArray() }
        var offset = 0L
        val entries = ids.map { id ->
            val length = tiles.getValue(id).size
            PmTiles.Entry(id, offset, length, 1).also { offset += length }
        }
        val header = PmTiles.Header(0, 0, 0, 0, 0, 0, 2, 1, 1, 0, maxZoom)
        val data = ids.fold(ByteArray(0)) { all, id -> all + tiles.getValue(id) }
        return PmTiles.prefix(header, ByteArray(0), entries, data.size.toLong(), bounds) + data to tiles
    }

    @Test
    fun savesEveryTileOfTheAreaAndReadsItBack() {
        val bounds = areaAround(trip)
        val (source, tiles) = sourceFile(bounds, 14)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if ("20261224" !in request.url.encodedPath) return MockResponse.Builder().code(404).build()
                val (from, to) = request.headers["Range"]!!.removePrefix("bytes=").split("-").map { it.toInt() }
                val part = source.copyOfRange(from, minOf(to + 1, source.size))
                return MockResponse.Builder().code(206).body(Buffer().write(part)).build()
            }
        }
        val downloader = AreaMapDownloader(OkHttpClient(), { server.url("/$it.pmtiles") }, { LocalDate.of(2026, 12, 26) })
        val target = File(folder.root, "area.pmtiles")
        var last = 0f

        downloader.download(trip, target) { last = it }

        assertEquals(1f, last, 0f)
        assertTrue(tiles.size > 100)
        tiles.forEach { (id, bytes) -> assertArrayEquals(bytes, downloader.readTile(target, id)) }
        assertEquals(listOf("area.pmtiles"), folder.root.list()!!.toList())
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesAHugeArea() {
        areaAround(listOf(GeoPoint(8.0, 72.0), GeoPoint(20.0, 80.0)))
    }

    /** The real map build. Skipped unless LIVE_CHECK is 1. */
    @Test
    fun savesARealArea() {
        assumeTrue(System.getenv("LIVE_CHECK") == "1")
        val services = Services("", folder.newFolder(), com.travelassistant.core.Manager())
        val target = File(folder.root, "live.pmtiles")
        val started = System.currentTimeMillis()
        services.areaMaps().download(trip, target)
        println("Saved ${target.length() / 1_000_000.0} MB in ${(System.currentTimeMillis() - started) / 1000} s")
        assertTrue(target.length() > 100_000)
    }
}
