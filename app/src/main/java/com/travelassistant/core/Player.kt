package com.travelassistant.core

import kotlinx.coroutines.flow.StateFlow

data class NowPlaying(val title: String, val artist: String, val paused: Boolean, val canSkip: Boolean = true)

/** A track Spotify found. Held only while it is on screen or being played. */
data class Match(val title: String, val artist: String, val uri: String, val url: String)

/** One of the listener's own Spotify playlists. Never stored or sent anywhere. */
data class MusicList(val name: String, val uri: String, val url: String)

/** Whether Spotify is signed in to. [SIGN_IN_AGAIN] is a sign-in from before the permissions changed. */
enum class Account { SIGNED_OUT, SIGN_IN_AGAIN, SIGNED_IN }

/** Where a list of tracks comes from in Spotify. */
enum class TrackSource { SEARCH, TOP, RECENT }

sealed interface TracksResult {
    /** Held only while on screen. [more] is true if Spotify has a further page. */
    data class Found(val tracks: List<Match>, val more: Boolean) : TracksResult
    data class NeedsLogin(val url: String) : TracksResult
    data class Failed(val message: String) : TracksResult
}

sealed interface PlayResult {
    /** [leftOut] songs had no certain match and are not in the list being played. */
    data class Playing(val leftOut: Int = 0) : PlayResult

    /** The user has to sign in to Spotify at [url] first. */
    data class NeedsLogin(val url: String) : PlayResult

    /** It isn't certain which track [song] is, so the listener picks. */
    data class Choose(val song: Song, val matches: List<Match>) : PlayResult

    /** Playing inside the app isn't possible. The message says why and is safe to show. */
    data class Unavailable(val message: String) : PlayResult

    /** It didn't work this time but may on another tap. The message is safe to show. */
    data class Failed(val message: String) : PlayResult
}

sealed interface PlaylistsResult {
    data class Found(val lists: List<MusicList>) : PlaylistsResult
    data class NeedsLogin(val url: String) : PlaylistsResult
    data class Failed(val message: String) : PlaylistsResult
}

/** Plays songs through the Spotify app on the phone. */
interface SongPlayer {
    val nowPlaying: StateFlow<NowPlaying?>

    fun account(): Account

    /** The name on the signed-in account, or null if it can't be read. */
    suspend fun userName(): String? = null

    /** The page to open in the browser to sign in. */
    fun signInUrl(): String

    /** Forgets the sign-in on this phone. */
    fun signOut()

    /** One page of tracks from [offset]. [query] is only for a search. */
    suspend fun tracks(source: TrackSource, query: String, offset: Int): TracksResult

    /** Replaces whatever Spotify is playing with [tracks], which are Spotify's own. */
    suspend fun playTracks(tracks: List<Match>): PlayResult

    /** Replaces whatever Spotify is playing with [songs], starting at the first. */
    suspend fun play(songs: List<Song>): PlayResult

    /** As [play], with [match] as the listener's choice for the first song. */
    suspend fun play(match: Match, rest: List<Song>): PlayResult

    /** Remembers, while the app runs, that [match] is [song]. */
    fun chosen(song: Song, match: Match)

    suspend fun play(list: MusicList): PlayResult

    suspend fun playlists(): PlaylistsResult

    /** Completes a sign-in from the address Spotify sent the browser back to. */
    suspend fun finishLogin(redirect: String): Boolean

    fun togglePause()
    fun next()
}
