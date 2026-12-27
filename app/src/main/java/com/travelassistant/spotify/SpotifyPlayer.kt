package com.travelassistant.spotify

import android.app.Activity
import android.content.Context
import android.os.Build
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.travelassistant.core.Account
import com.travelassistant.core.Match
import com.travelassistant.core.MusicList
import com.travelassistant.core.NowPlaying
import com.travelassistant.core.PlaylistsResult
import com.travelassistant.core.PlayResult
import com.travelassistant.core.Song
import com.travelassistant.core.SongPlayer
import com.travelassistant.core.TrackSource
import com.travelassistant.core.TracksResult
import com.travelassistant.data.NoDevice
import com.travelassistant.data.NotSignedIn
import com.travelassistant.data.SPOTIFY_REDIRECT
import com.travelassistant.data.SpotifyRefused
import com.travelassistant.data.SpotifyTokens
import com.travelassistant.data.SpotifyWeb
import com.travelassistant.data.songKey
import java.lang.ref.WeakReference
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Long enough for Spotify's own permission screen. */
private const val CONNECT_TIMEOUT_MS = 60_000L
private const val WAKE_MS = 1_500L

private class PhoneTokens(context: Context) : SpotifyTokens {
    private val store = context.getSharedPreferences("spotify", Context.MODE_PRIVATE)
    private fun text(key: String) = store.getString(key, null)
    private fun put(key: String, value: String?) = store.edit().putString(key, value).apply()

    override var access: String?
        get() = text("access")
        set(value) = put("access", value)
    override var accessUntilMs: Long
        get() = store.getLong("until", 0)
        set(value) = store.edit().putLong("until", value).apply()
    override var refresh: String?
        get() = text("refresh")
        set(value) = put("refresh", value)
    override var scope: String?
        get() = text("scope")
        set(value) = put("scope", value)
    override var verifier: String?
        get() = text("verifier")
        set(value) = put("verifier", value)
    override var state: String?
        get() = text("state")
        set(value) = put("state", value)
}

class SpotifyPlayer(context: Context, private val clientId: String) : SongPlayer {
    private val appContext = context.applicationContext
    private val web = SpotifyWeb(
        clientId,
        "https://accounts.spotify.com/".toHttpUrl(),
        "https://api.spotify.com/".toHttpUrl(),
        OkHttpClient(),
        PhoneTokens(appContext),
    )
    private var remote: SpotifyAppRemote? = null

    /** The screen Spotify may show its permission request over. */
    var activity: WeakReference<Activity>? = null

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    override val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    /** The listener's own choices, kept only while the app runs. */
    private val picked = mutableMapOf<String, String>()

    override fun account(): Account = web.account()

    override suspend fun userName(): String? =
        runCatching { withContext(Dispatchers.IO) { web.userName() } }.getOrNull()

    override fun signInUrl(): String = web.loginUrl()

    override fun signOut() {
        web.signOut()
        picked.clear()
        disconnect()
        _nowPlaying.value = null
    }

    override suspend fun tracks(source: TrackSource, query: String, offset: Int): TracksResult = try {
        val (found, more) = withContext(Dispatchers.IO) { web.tracks(source, query, offset) }
        TracksResult.Found(found, more)
    } catch (e: CancellationException) {
        throw e
    } catch (e: NotSignedIn) {
        TracksResult.NeedsLogin(web.loginUrl())
    } catch (e: SpotifyRefused) {
        TracksResult.Failed(why(e))
    } catch (e: Exception) {
        TracksResult.Failed("Couldn't reach Spotify. Check your connection.")
    }

    override suspend fun playTracks(tracks: List<Match>): PlayResult = attempt {
        send { device -> web.play(tracks.map { it.uri }, device) } ?: PlayResult.Playing()
    }

    override suspend fun play(songs: List<Song>): PlayResult = attempt {
        val first = songs.first()
        val uri = picked[songKey(first)] ?: web.find(first).let { found ->
            found.sure?.uri ?: return@attempt PlayResult.Choose(first, found.matches)
        }
        startList(uri, songs.drop(1))
    }

    override suspend fun play(match: Match, rest: List<Song>): PlayResult = attempt { startList(match.uri, rest) }

    /** Remembers which track the listener chose for [song]. */
    override fun chosen(song: Song, match: Match) {
        picked[songKey(song)] = match.uri
    }

    override suspend fun play(list: MusicList): PlayResult = attempt {
        send { device -> web.playContext(list.uri, device) } ?: PlayResult.Playing()
    }

    override suspend fun playlists(): PlaylistsResult = try {
        PlaylistsResult.Found(withContext(Dispatchers.IO) { web.playlists() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: NotSignedIn) {
        PlaylistsResult.NeedsLogin(web.loginUrl())
    } catch (e: SpotifyRefused) {
        PlaylistsResult.Failed(why(e))
    } catch (e: Exception) {
        PlaylistsResult.Failed("Couldn't load your playlists. Check your connection.")
    }

    private suspend fun attempt(action: suspend () -> PlayResult): PlayResult = try {
        when {
            clientId.isBlank() -> PlayResult.Unavailable("This build has no Spotify Client ID.")
            !SpotifyAppRemote.isSpotifyInstalled(appContext) ->
                PlayResult.Unavailable("Spotify isn't installed on this phone.")
            else -> withContext(Dispatchers.IO) { action() }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: NotSignedIn) {
        PlayResult.NeedsLogin(web.loginUrl())
    } catch (e: SpotifyRefused) {
        if (e.code == 403) PlayResult.Unavailable(why(e)) else PlayResult.Failed(why(e))
    } catch (e: Exception) {
        PlayResult.Failed("Couldn't reach Spotify. Check your connection and tap again.")
    }

    private fun why(refused: SpotifyRefused) = when {
        refused.reason == "PREMIUM_REQUIRED" -> "Spotify Premium is needed to play inside the app."
        refused.code == 403 ->
            "Spotify doesn't allow this account to play inside the app. Only the owner and up to 5 added accounts can."
        refused.code == 429 -> "Spotify is busy. Try again later."
        else -> "Spotify refused the request (${refused.code})."
    }

    /** One list, so it replaces the old one and keeps playing with the screen off. */
    private suspend fun startList(first: String, rest: List<Song>): PlayResult {
        var leftOut = 0
        val uris = mutableListOf(first)
        for (song in rest) {
            val uri = picked[songKey(song)] ?: try {
                web.find(song).sure?.uri
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (uri == null) leftOut++ else uris += uri
        }
        return send { device -> web.play(uris, device) } ?: PlayResult.Playing(leftOut)
    }

    /** Null once Spotify has accepted the request. */
    private suspend fun send(request: suspend (String?) -> Unit): PlayResult? {
        // Connecting also wakes Spotify, and gives the now-playing card and its buttons.
        val remote = connect()
        try {
            request(web.phone(Build.MODEL))
        } catch (e: NoDevice) {
            if (remote == null) return PlayResult.Unavailable("Couldn't connect to the Spotify app.")
            // Spotify lists a phone only once it has been active.
            withContext(Dispatchers.Main) { remote.playerApi.resume() }
            delay(WAKE_MS)
            try {
                request(web.phone(Build.MODEL))
            } catch (e: NoDevice) {
                return PlayResult.Failed("Spotify isn't ready. Open it, play anything once, then tap again.")
            }
        }
        return null
    }

    private suspend fun connect(): SpotifyAppRemote? = withContext(Dispatchers.Main) {
        remote?.takeIf { it.isConnected }?.let { return@withContext it }
        val params = ConnectionParams.Builder(clientId).setRedirectUri(SPOTIFY_REDIRECT).showAuthView(true).build()
        withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            suspendCancellableCoroutine { waiting ->
                val context = activity?.get() ?: appContext
                SpotifyAppRemote.connect(
                    context, params,
                    object : Connector.ConnectionListener {
                        override fun onConnected(connected: SpotifyAppRemote) {
                            remote = connected
                            connected.playerApi.subscribeToPlayerState().setEventCallback { state ->
                                val track = state.track
                                _nowPlaying.value = track?.let {
                                    NowPlaying(it.name, it.artist.name, state.isPaused, state.playbackRestrictions.canSkipNext)
                                }
                            }
                            if (waiting.isActive) waiting.resume(connected)
                        }

                        override fun onFailure(error: Throwable) {
                            remote = null
                            _nowPlaying.value = null
                            if (waiting.isActive) waiting.resume(null)
                        }
                    },
                )
            }
        }
    }

    override suspend fun finishLogin(redirect: String): Boolean =
        try {
            withContext(Dispatchers.IO) { web.finishLogin(redirect) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }

    override fun togglePause() {
        val player = remote?.playerApi ?: return
        if (_nowPlaying.value?.paused == true) player.resume() else player.pause()
    }

    override fun next() {
        remote?.playerApi?.skipNext()
    }

    /** Music carries on in Spotify; only the link to it is dropped. */
    fun disconnect() {
        remote?.let(SpotifyAppRemote::disconnect)
        remote = null
    }
}
