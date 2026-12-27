package com.travelassistant.core

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
data class Song(val title: String, val artist: String)

/** The music taste and the last list, kept so it can be opened again without asking. */
@Serializable
data class Playlist(
    val taste: String = "",
    val songs: List<Song> = emptyList(),
    /** Every song suggested so far, so none comes back, even after a restart. */
    val history: List<Song> = emptyList(),
    val liked: List<Song> = emptyList(),
    val skipped: List<Song> = emptyList(),
)

interface PlaylistStore {
    val playlist: StateFlow<Playlist>
    fun update(change: (Playlist) -> Playlist)
}

interface SongSuggester {
    /**
     * Up to ten songs for [taste], leaving out [heard] and [skipped]. Only the typed taste and songs
     * suggested before are sent, never anything from Spotify. Failure messages are safe to show.
     */
    suspend fun suggest(taste: String, liked: List<Song>, skipped: List<Song>, heard: List<Song>): Result<List<Song>>
}
