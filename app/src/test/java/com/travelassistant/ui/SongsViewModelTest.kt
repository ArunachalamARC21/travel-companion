package com.travelassistant.ui

import com.travelassistant.core.Account
import com.travelassistant.core.Match
import com.travelassistant.core.TrackSource
import com.travelassistant.core.TracksResult
import com.travelassistant.core.MusicList
import com.travelassistant.core.NowPlaying
import com.travelassistant.core.PlayResult
import com.travelassistant.core.Playlist
import com.travelassistant.core.PlaylistStore
import com.travelassistant.core.PlaylistsResult
import com.travelassistant.core.Song
import com.travelassistant.core.SongPlayer
import com.travelassistant.core.SongSuggester
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SongsViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val songs = listOf(Song("One", "A"), Song("Two", "B"))
    private val fresh = listOf(Song("Three", "C"))
    private val played = mutableListOf<List<Song>>()
    private val match = Match("One", "A", "spotify:track:1", "https://open.spotify.com/track/1")
    private var answer: PlayResult = PlayResult.Playing()
    private var suggestions: Result<List<Song>> = Result.success(fresh)
    private var heardSent = emptyList<Song>()
    private var signedIn = Account.SIGNED_OUT
    private val asked = mutableListOf<Triple<TrackSource, String, Int>>()
    private val redirects = MutableStateFlow<String?>(null)

    private val store = object : PlaylistStore {
        override val playlist = MutableStateFlow(Playlist("x", songs))
        override fun update(change: (Playlist) -> Playlist) {
            playlist.value = change(playlist.value)
        }
    }
    private val suggester = object : SongSuggester {
        override suspend fun suggest(taste: String, liked: List<Song>, skipped: List<Song>, heard: List<Song>) =
            suggestions.also { heardSent = heard }
    }
    private val player = object : SongPlayer {
        override val nowPlaying = MutableStateFlow<NowPlaying?>(null)
        override fun account() = signedIn
        override fun signInUrl() = "https://accounts.spotify.com/authorize"
        override fun signOut() {
            signedIn = Account.SIGNED_OUT
        }
        override suspend fun tracks(source: TrackSource, query: String, offset: Int): TracksResult {
            asked += Triple(source, query, offset)
            return TracksResult.Found(listOf(match.copy(uri = "u$offset")), more = offset == 0)
        }
        override suspend fun playTracks(tracks: List<Match>) = PlayResult.Playing()
        override suspend fun play(songs: List<Song>) = answer.also { played += songs }
        override suspend fun play(match: Match, rest: List<Song>) =
            PlayResult.Playing().also { played += rest }
        override fun chosen(song: Song, match: Match) = Unit
        override suspend fun play(list: MusicList) = answer
        override suspend fun playlists() = PlaylistsResult.Found(listOf(MusicList("Rides", "u", "https://l")))
        override suspend fun finishLogin(redirect: String) = redirect == "good"
        override fun togglePause() = Unit
        override fun next() = Unit
    }

    private fun model() = SongsViewModel(store, suggester, player, redirects)

    @Test
    fun aNewTasteClearsTheOldListAtOnce() = runTest {
        suggestions = Result.failure(Exception("No connection"))
        val model = model()
        model.type("new taste")
        assertTrue(model.isStale(model.playlist.value))
        model.suggest()
        assertTrue(model.playlist.value.songs.isEmpty())
        advanceUntilIdle()
        assertEquals("new taste", model.playlist.value.taste)
        assertEquals("No connection", model.message)
        assertEquals(songs, heardSent)
    }

    @Test
    fun signedInNothingIsAskedOfGeminiAndSearchPagesByTen() = runTest {
        signedIn = Account.SIGNED_IN
        val model = model()
        model.type("new taste")
        model.suggest()
        model.typeQuery("anirudh")
        model.search()
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(0, 10), asked.map { it.third })
        assertEquals(listOf("u0", "u10"), model.tracks.map { it.uri })
        assertEquals(songs, model.playlist.value.songs)
        assertEquals(emptyList<Song>(), heardSent)

        model.signOut()
        assertEquals(Account.SIGNED_OUT, model.account)
        assertTrue(model.tracks.isEmpty())
    }

    @Test
    fun historyOutlivesTheList() = runTest {
        val model = model()
        model.suggest()
        advanceUntilIdle()
        assertEquals(songs + fresh, model.playlist.value.history)
        assertEquals(fresh, model.playlist.value.songs)
    }

    @Test
    fun likeAndSkipAreSaved() = runTest {
        val model = model()
        model.like(songs[0])
        model.skip(songs[1])
        assertEquals(listOf(songs[0]), model.playlist.value.liked)
        assertEquals(listOf(songs[1]), model.playlist.value.skipped)
        assertEquals(listOf(songs[0]), model.playlist.value.songs)
    }

    @Test
    fun anUnsureSongIsAskedAboutInsteadOfOpeningSpotify() = runTest {
        answer = PlayResult.Choose(songs[0], listOf(match))
        val model = model()
        model.play(0)
        advanceUntilIdle()
        assertNull(model.openUrl)
        assertEquals(listOf(match), model.choice!!.matches)
        model.pick(match)
        advanceUntilIdle()
        assertNull(model.choice)
        assertEquals(listOf(songs, songs.drop(1)), played)
    }

    @Test
    fun whenItCannotPlayTheSongLinkOpensWithTheReason() = runTest {
        answer = PlayResult.Unavailable("Spotify isn't installed.")
        val model = model()
        model.play(1)
        advanceUntilIdle()
        assertTrue(model.openUrl!!.startsWith("https://open.spotify.com/search/"))
        assertTrue("Spotify isn't installed." in model.message!!)
    }

    @Test
    fun aPassingFailureDoesNotLeaveTheApp() = runTest {
        answer = PlayResult.Failed("Couldn't reach Spotify.")
        val model = model()
        model.play(0)
        advanceUntilIdle()
        assertNull(model.openUrl)
        assertFalse(model.starting)
    }

    @Test
    fun aSignInNeededPointsToProfileAndOpensTheSong() = runTest {
        answer = PlayResult.NeedsLogin("https://login")
        val model = model()
        model.play(0)
        advanceUntilIdle()
        assertTrue("Profile" in model.message!!)
        assertTrue(model.openUrl!!.startsWith("https://open.spotify.com/search/One"))
    }

    @Test
    fun aRefusedSignInIsExplained() = runTest {
        val model = model()
        redirects.value = "bad"
        advanceUntilIdle()
        assertTrue("added" in model.message!!)
    }
}
