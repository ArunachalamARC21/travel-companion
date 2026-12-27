package com.travelassistant.data

import com.travelassistant.core.Manager
import com.travelassistant.core.Song
import java.io.File
import java.util.Properties
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SongsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private val songs by lazy { GeminiSongs("key", server.url("/"), OkHttpClient(), Manager()) }

    private fun reply(count: Int) = reply(List(count) { "A" })

    private fun reply(artists: List<String>, named: String = "") {
        val songList = artists.mapIndexed { i, artist -> """{\"title\":\"Song ${i + 1}\",\"artist\":\"$artist\"}""" }
            .joinToString(",", "[", "]")
        val names = if (named.isEmpty()) "[]" else """[\"$named\"]"""
        val list = """{\"namedArtists\":$names,\"songs\":$songList}"""
        server.enqueue(MockResponse.Builder().body("""{"candidates":[{"content":{"parts":[{"text":"$list"}]}}]}""").build())
    }

    private fun suggest(heard: List<Song> = emptyList()) =
        runBlocking { songs.suggest("Tamil melodies", listOf(Song("Liked One", "B")), emptyList(), heard) }

    @Test
    fun givesTenAndAsksAgainEveryTime() {
        reply(12)
        reply(12)
        assertEquals(10, suggest().getOrThrow().size)
        assertEquals(10, suggest().getOrThrow().size)
        assertEquals(2, server.requestCount)
        val sent = server.takeRequest().body!!.utf8()
        assertTrue("Liked One - B" in sent && "greenery" !in sent && "scooter" !in sent)
    }

    @Test
    fun songsHeardBeforeAreLeftOutWhateverTheCapitalsAndPunctuation() {
        reply(12)
        val picked = suggest(listOf(Song("SONG, 1!", "a."))).getOrThrow()
        assertTrue(picked.none { it.title == "Song 1" })
    }

    @Test
    fun theBackupModelIsTriedWhenTheReplyIsShort() {
        reply(3)
        reply(12)
        assertEquals(10, suggest().getOrThrow().size)
        assertTrue(SONG_MODEL in server.takeRequest().url.encodedPath)
        assertTrue(BACKUP_SONG_MODEL in server.takeRequest().url.encodedPath)
    }

    @Test
    fun aNamedArtistGetsMostOfTheListWhateverTheSpelling() {
        val theirs = List(5) { "Sai Abhyankkar" } + "Sai Abhyankar, Paal Dabba" + "Paal Dabba & Sai Abhyankkar"
        val artists = List(8) { "Anirudh Ravichander" } + theirs
        reply(artists, named = "Sai Abhyankar")
        reply(artists, named = "Sai Abhyankar")
        val picked = suggest().getOrThrow()
        assertEquals(10, picked.size)
        assertEquals(7, picked.count { "Sai" in it.artist })
    }

    @Test
    fun noSongByTheNamedArtistIsAFailureAndNotSomeoneElses() {
        repeat(4) { reply(List(12) { "A. R. Rahman" }, named = "Sai Abhyankar") }
        assertTrue(suggest().isFailure)
    }

    @Test
    fun theLinkSearchesSpotify() = assertEquals(
        "https://open.spotify.com/search/Kanne%20Kalaimaane%20K.%20J.%20Yesudas",
        spotifyLink(Song("Kanne Kalaimaane", "K. J. Yesudas")),
    )

    /** The real service. Skipped unless LIVE_CHECK is 1. */
    @Test
    fun choosesRealSongs() {
        assumeTrue(System.getenv("LIVE_CHECK") == "1")
        val properties = Properties()
        File("../local.properties").inputStream().use { properties.load(it) }
        val manager = Manager()
        val real = Services(properties.getProperty("GEMINI_API_KEY", ""), folder.newFolder(), manager).songs()
        val chosen = runBlocking {
            real.suggest(System.getenv("TASTE") ?: "sai abhyankar", emptyList(), emptyList(), emptyList())
        }.getOrThrow()
        chosen.forEach { println("${it.title} | ${it.artist}") }
        manager.log.forEach { println("${it.worker}: ok=${it.ok} ${it.millis} ms") }
        assertTrue(chosen.isNotEmpty())
    }
}
