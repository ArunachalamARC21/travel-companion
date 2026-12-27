package com.travelassistant.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.travelassistant.core.Account
import com.travelassistant.core.Match
import com.travelassistant.core.MusicList
import com.travelassistant.core.NowPlaying
import com.travelassistant.core.PlayResult
import com.travelassistant.core.Playlist
import com.travelassistant.core.PlaylistStore
import com.travelassistant.core.PlaylistsResult
import com.travelassistant.core.Song
import com.travelassistant.core.SongPlayer
import com.travelassistant.core.SongSuggester
import com.travelassistant.core.TrackSource
import com.travelassistant.core.TracksResult
import com.travelassistant.data.songKey
import com.travelassistant.data.spotifyLink
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** Enough to stop repeats for a long while without the file growing without end. */
private const val HISTORY_KEPT = 1000

/** The lists a signed-in listener can look at. */
enum class SpotifyView(val label: String) { SEARCH("Search"), TOP("Top tracks"), RECENT("Recent"), PLAYLISTS("Playlists") }

/** A song waiting for the listener to say which track it is, with the songs to play after it. */
data class Choice(val song: Song, val matches: List<Match>, val rest: List<Song>)

class SongsViewModel(
    private val store: PlaylistStore,
    private val suggester: SongSuggester,
    private val player: SongPlayer,
    redirects: MutableStateFlow<String?> = MutableStateFlow(null),
) : ViewModel() {

    val nowPlaying: StateFlow<NowPlaying?> = player.nowPlaying
    val playlist: StateFlow<Playlist> = store.playlist

    var taste by mutableStateOf(store.playlist.value.taste)
        private set
    var loading by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var starting by mutableStateOf(false)
        private set

    /** A web page the screen should open, once. */
    var openUrl by mutableStateOf<String?>(null)
        private set

    var choice by mutableStateOf<Choice?>(null)
        private set

    /** The listener's own Spotify playlists, once asked for. Held only while the app runs. */
    var spotifyLists by mutableStateOf<List<MusicList>?>(null)
        private set

    private var suggestJob: Job? = null

    /** Signed in, songs come from Spotify and nothing is asked of Gemini. */
    var account by mutableStateOf(player.account())
        private set
    var userName by mutableStateOf<String?>(null)
        private set
    var view by mutableStateOf(SpotifyView.SEARCH)
        private set
    var query by mutableStateOf("")
        private set

    /** Tracks from Spotify for the list on show. Held only while the app runs. */
    var tracks by mutableStateOf<List<Match>>(emptyList())
        private set
    var more by mutableStateOf(false)
        private set
    var browsing by mutableStateOf(false)
        private set
    private var browseJob: Job? = null

    init {
        loadName()
        viewModelScope.launch {
            redirects.filterNotNull().collect { redirect ->
                redirects.value = null
                if (player.finishLogin(redirect)) {
                    message = null
                    account = player.account()
                    loadName()
                } else {
                    message = "Spotify sign-in didn't work. Spotify lets in only the app's owner and up to 5 " +
                        "added accounts, so yours may not be added."
                }
            }
        }
    }

    fun type(text: String) {
        taste = text
        message = null
    }

    /** True while the list on show is not for what is typed. */
    fun isStale(shown: Playlist): Boolean = taste.trim() != shown.taste

    fun suggest() {
        val wanted = taste.trim()
        val before = store.playlist.value
        val changed = wanted != before.taste
        if (account != Account.SIGNED_OUT || wanted.isEmpty() || (loading && !changed)) return
        suggestJob?.cancel()
        loading = true
        message = null
        if (changed) {
            choice = null
            // The old songs go at once, so they can't pass for new ones.
            store.update { it.copy(taste = wanted, songs = emptyList(), history = it.heard()) }
        }
        suggestJob = viewModelScope.launch {
            val now = store.playlist.value
            suggester.suggest(wanted, now.liked, now.skipped, now.heard())
                .onSuccess { songs ->
                    store.update {
                        it.copy(taste = wanted, songs = songs, history = (it.heard() + songs).takeLast(HISTORY_KEPT))
                    }
                    if (songs.size < 10) message = "Only ${songs.size} songs this time. There may not be more new ones that fit your taste."
                }
                .onFailure { message = it.message }
            loading = false
        }
    }

    private fun loadName() {
        if (player.account() == Account.SIGNED_IN) viewModelScope.launch { userName = player.userName() }
    }

    /** Only Profile and setup call this. */
    fun signIn() {
        message = null
        openUrl = player.signInUrl()
    }

    fun signOut() {
        browseJob?.cancel()
        player.signOut()
        account = player.account()
        userName = null
        clearTracks()
        query = ""
        spotifyLists = null
        choice = null
        message = null
    }

    private fun clearTracks() {
        tracks = emptyList()
        more = false
        browsing = false
    }

    fun show(wanted: SpotifyView) {
        if (wanted == view) return
        browseJob?.cancel()
        view = wanted
        clearTracks()
        message = null
        when (wanted) {
            SpotifyView.SEARCH -> if (query.isNotBlank()) search()
            SpotifyView.TOP -> browse(TrackSource.TOP, 0)
            SpotifyView.RECENT -> browse(TrackSource.RECENT, 0)
            SpotifyView.PLAYLISTS -> loadPlaylists()
        }
    }

    fun typeQuery(text: String) {
        query = text
    }

    fun search() {
        if (query.isBlank()) return
        clearTracks()
        browse(TrackSource.SEARCH, 0)
    }

    fun loadMore() {
        if (browsing || !more) return
        val source = if (view == SpotifyView.TOP) TrackSource.TOP else TrackSource.SEARCH
        browse(source, nextOffset)
    }

    private var nextOffset = 0

    private fun browse(source: TrackSource, offset: Int) {
        browseJob?.cancel()
        browsing = true
        message = null
        val wanted = query.trim()
        browseJob = viewModelScope.launch {
            when (val result = player.tracks(source, wanted, offset)) {
                is TracksResult.Found -> {
                    tracks = (if (offset == 0) emptyList() else tracks) + result.tracks
                    more = result.more
                    nextOffset = offset + if (source == TrackSource.SEARCH) 10 else 20
                }
                is TracksResult.NeedsLogin -> {
                    account = player.account()
                    message = "Connect Spotify again in Profile."
                }
                is TracksResult.Failed -> message = result.message
            }
            browsing = false
        }
    }

    /** Plays from the tapped track to the end of the list shown. */
    fun playTrack(index: Int) {
        val from = tracks.drop(index).take(50)
        if (from.isNotEmpty()) start(from.first().url, { player.playTracks(from) }, emptyList())
    }

    /** The songs of the current list count as heard, including one saved before history was kept. */
    private fun Playlist.heard(): List<Song> = (history + songs).distinctBy(::songKey)

    fun like(song: Song) = store.update { list ->
        val without = list.liked.filterNot { songKey(it) == songKey(song) }
        if (without.size < list.liked.size) list.copy(liked = without)
        else list.copy(liked = without + song, skipped = list.skipped.filterNot { songKey(it) == songKey(song) })
    }

    fun skip(song: Song) = store.update { list ->
        list.copy(
            songs = list.songs.filterNot { songKey(it) == songKey(song) },
            history = list.heard(),
            liked = list.liked.filterNot { songKey(it) == songKey(song) },
            skipped = list.skipped + song,
        )
    }

    /** Plays from the tapped song to the end of the list. */
    fun play(index: Int) {
        val songs = playlist.value.songs.drop(index)
        if (songs.isEmpty()) return
        val link = spotifyLink(songs.first())
        start(link, { player.play(songs) }, songs.drop(1))
    }

    fun pick(match: Match) {
        val current = choice ?: return
        choice = null
        player.chosen(current.song, match)
        start(match.url, { player.play(match, current.rest) }, current.rest)
    }

    fun cancelChoice() {
        choice = null
    }

    fun play(list: MusicList) {
        start(list.url, { player.play(list) }, emptyList())
    }

    fun loadPlaylists() {
        if (starting) return
        starting = true
        message = null
        viewModelScope.launch {
            when (val result = player.playlists()) {
                is PlaylistsResult.Found -> {
                    spotifyLists = result.lists
                    if (result.lists.isEmpty()) message = "Spotify shows no playlists for this account."
                }
                is PlaylistsResult.NeedsLogin -> {
                    account = player.account()
                    message = "Connect Spotify in Profile."
                }
                is PlaylistsResult.Failed -> message = result.message
            }
            starting = false
        }
    }

    private fun start(link: String, action: suspend () -> PlayResult, rest: List<Song>) {
        if (starting) return
        starting = true
        message = null
        choice = null
        viewModelScope.launch {
            val result = action()
            starting = false
            when (result) {
                is PlayResult.Playing -> {
                    if (result.leftOut > 0) {
                        message = "${result.leftOut} of the later songs had no certain match. Tap one to choose it."
                    }
                }
                is PlayResult.NeedsLogin -> {
                    account = player.account()
                    message = "Connect Spotify in Profile to play here. Opening Spotify instead."
                    openUrl = link
                }
                is PlayResult.Choose -> {
                    choice = Choice(result.song, result.matches, rest)
                }
                // The link that was always there still works.
                is PlayResult.Unavailable -> {
                    message = "${result.message} Opening Spotify instead."
                    openUrl = link
                }
                is PlayResult.Failed -> message = result.message
            }
        }
    }

    fun opened() {
        openUrl = null
    }

    fun togglePause() = player.togglePause()

    fun next() = player.next()
}
