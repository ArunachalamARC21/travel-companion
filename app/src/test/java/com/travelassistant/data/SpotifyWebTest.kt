package com.travelassistant.data

import com.travelassistant.core.Song
import com.travelassistant.core.TrackSource
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SpotifyWebTest {
    private class Tokens : SpotifyTokens {
        override var access: String? = null
        override var accessUntilMs = 0L
        override var refresh: String? = null
        override var scope: String? = null
        override var verifier: String? = null
        override var state: String? = null
    }

    private val server = MockWebServer()
    private val tokens = Tokens()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private fun web() = SpotifyWeb("id", server.url("/"), server.url("/"), OkHttpClient(), tokens, now = { 1000 })

    private fun reply(body: String) = server.enqueue(MockResponse.Builder().code(200).body(body).build())

    private fun signedIn() {
        tokens.access = "a"
        tokens.accessUntilMs = 5000
        tokens.scope = SPOTIFY_SCOPES
    }

    @Test
    fun signingInUsesAChallengeAndNoSecret() = runBlocking {
        val url = web().loginUrl()
        assertTrue("code_challenge_method=S256" in url && "client_secret" !in url)
        // A redirect that isn't ours is ignored without asking Spotify.
        assertFalse(web().finishLogin("$SPOTIFY_REDIRECT?code=x&state=someone-else"))
        assertEquals(0, server.requestCount)

        reply("""{"access_token":"a","expires_in":3600,"refresh_token":"r"}""")
        val verifier = tokens.verifier!!
        assertTrue(web().finishLogin("$SPOTIFY_REDIRECT?code=x&state=${tokens.state}"))
        assertTrue("code_verifier=$verifier" in server.takeRequest().body!!.utf8())
        assertEquals("r", tokens.refresh)
        assertNull(tokens.verifier)
    }

    private fun track(name: String, artist: String, id: String) =
        """{"name":"$name","uri":"spotify:track:$id","artists":[{"name":"$artist"}]}"""

    private fun found(vararg tracks: String) = reply("""{"tracks":{"items":[${tracks.joinToString(",")}]}}""")

    @Test
    fun theTitleAndArtistBothHaveToAgree() = runBlocking {
        signedIn()
        found(
            track("Munbe Vaa", "Some Cover Band", "cover"),
            track("Munbe Va (From \\\"Sillunu\\\")", "Shreya Ghoshal", "yes"),
        )
        assertEquals("spotify:track:yes", web().find(Song("Munbe Vaa", "Shreya Ghoshal")).sure?.uri)
        assertEquals("Bearer a", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun whenUnsureTheMatchesComeBackToPickFrom() = runBlocking {
        signedIn()
        found(track("Another Song", "Shreya Ghoshal", "a"), track("Munbe Vaa", "Some Cover Band", "b"))
        val result = web().find(Song("Munbe Vaa", "Shreya Ghoshal"))
        assertNull(result.sure)
        assertEquals(listOf("spotify:track:b", "spotify:track:a"), result.matches.map { it.uri })
    }

    @Test
    fun artistsWrittenDifferentlyStillAgree() {
        assertEquals(1.0, artistScore("A. R. Rahman", listOf("A.R. Rahman")), 0.0)
        assertEquals(1.0, artistScore("Ilaiyaraaja", listOf("S. Janaki", "Ilaiyaraja")), 0.0)
        assertEquals(0.5, artistScore("Vijay Yesudas", listOf("K. J. Yesudas")), 0.0)
    }

    @Test
    fun aWholeListReplacesWhatIsPlaying() = runBlocking {
        signedIn()
        server.enqueue(MockResponse.Builder().code(204).build())
        web().play(listOf("spotify:track:1", "spotify:track:2"), "phone")
        val sent = server.takeRequest()
        assertEquals("PUT", sent.method)
        assertEquals("/v1/me/player/play?device_id=phone", sent.url.encodedPath + "?" + sent.url.encodedQuery)
        assertEquals(
            """{"uris":["spotify:track:1","spotify:track:2"],"offset":{"position":0}}""",
            sent.body!!.utf8(),
        )
    }

    @Test
    fun refusalsSayWhy() {
        signedIn()
        server.enqueue(MockResponse.Builder().code(403).body("""{"error":{"reason":"PREMIUM_REQUIRED"}}""").build())
        val refused = assertThrows(SpotifyRefused::class.java) { runBlocking { web().play(listOf("x"), null) } }
        assertEquals("PREMIUM_REQUIRED", refused.reason)
        server.enqueue(MockResponse.Builder().code(404).build())
        assertThrows(NoDevice::class.java) { runBlocking { web().play(listOf("x"), null) } }
    }

    @Test
    fun theListenersPhoneIsChosenOverOtherDevices() = runBlocking {
        signedIn()
        reply(
            """{"devices":[{"id":"pc","type":"Computer","name":"PC","is_active":true},""" +
                """{"id":"other","type":"Smartphone","name":"Old","is_active":false},""" +
                """{"id":"mine","type":"Smartphone","name":"Pixel","is_active":false}]}""",
        )
        assertEquals("mine", web().phone("Pixel"))
    }

    @Test
    fun theSameRecordingIsOfferedOnce() = runBlocking {
        signedIn()
        found(track("Katchi Sera", "Sai", "1"), track("Katchi Sera", "Sai", "2"), track("Other", "Sai", "3"))
        assertEquals(2, web().find(Song("Katchi Sera Extended", "Sai")).matches.size)
    }

    @Test
    fun searchComesTenAtATimeAndRecentTracksAreUnwrapped() = runBlocking {
        signedIn()
        reply("""{"tracks":{"next":"more","items":[${track("A", "B", "1")}]}}""")
        assertTrue(web().tracks(TrackSource.SEARCH, "a", 10).second)
        val sent = server.takeRequest().url
        assertEquals("10", sent.queryParameter("limit"))
        assertEquals("10", sent.queryParameter("offset"))

        reply("""{"items":[{"track":${track("A", "B", "1")}},{"track":${track("A", "B", "1")}}]}""")
        assertEquals(1, web().tracks(TrackSource.RECENT, "", 0).first.size)
        assertEquals("/v1/me/player/recently-played", server.takeRequest().url.encodedPath)
    }

    @Test
    fun playlistsAreListed() = runBlocking {
        signedIn()
        reply("""{"items":[{"name":"Rides","uri":"spotify:playlist:p"},null]}""")
        val list = web().playlists().single()
        assertEquals("Rides" to "https://open.spotify.com/playlist/p", list.name to list.url)
    }

    @Test
    fun aSignInWithoutTheNewPermissionsIsAskedAgain() {
        signedIn()
        tokens.scope = null
        assertThrows(NotSignedIn::class.java) { runBlocking { web().find(Song("a", "b")) } }
        assertTrue("user-modify-playback-state" in web().loginUrl())
    }

    @Test
    fun anOldTokenIsRenewedAndWithoutOneASignInIsAsked() {
        assertThrows(NotSignedIn::class.java) { runBlocking { web().find(Song("a", "b")) } }
        tokens.refresh = "r"
        tokens.scope = SPOTIFY_SCOPES
        reply("""{"access_token":"new","expires_in":3600}""")
        found()
        assertNull(runBlocking { web().find(Song("a", "b")) }.sure)
        assertEquals("new", tokens.access)
    }
}
