package com.travelassistant.ui

import androidx.compose.ui.Alignment
import com.travelassistant.core.MusicList
import com.travelassistant.core.NowPlaying

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import com.travelassistant.data.songKey
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.lazy.LazyRow
import com.travelassistant.core.Account
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.travelassistant.data.spotifyLink

@Composable
fun SongsScreen(viewModel: SongsViewModel) {
    val playlist by viewModel.playlist.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val playing by viewModel.nowPlaying.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val stale = viewModel.isStale(playlist)
    LaunchedEffect(viewModel.openUrl) {
        viewModel.openUrl?.let {
            openInSpotify(context, it)
            viewModel.opened()
        }
    }

    Column(Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = Modifier.weight(1f),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { PageTitle("Songs for the ride") }
        val account = viewModel.account
        val signedOut = account == Account.SIGNED_OUT
        if (signedOut) {
            item {
                Text(
                    "Unverified: without Spotify signed in, Gemini picks the songs and can get them wrong.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            item { AddInProfile("Connect in Profile") }
            item {
                OutlinedTextField(
                    value = viewModel.taste,
                    onValueChange = viewModel::type,
                    label = { Text("Your music taste") },
                    placeholder = { Text("Languages, singers, composers, moods") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        focus.clearFocus()
                        viewModel.suggest()
                    }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Button(
                    onClick = {
                        focus.clearFocus()
                        viewModel.suggest()
                    },
                    enabled = viewModel.taste.isNotBlank() && (!viewModel.loading || stale),
                ) {
                    Text(if (stale || playlist.songs.isEmpty()) "Suggest 10 songs" else "Suggest different songs")
                }
            }
        }
        if (account == Account.SIGN_IN_AGAIN) item { AddInProfile("Connect in Profile") }
        if (account == Account.SIGNED_IN) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(SpotifyView.entries) { view ->
                        FilterChip(
                            selected = viewModel.view == view,
                            onClick = { viewModel.show(view) },
                            label = { Text(view.label) },
                        )
                    }
                }
            }
            if (viewModel.view == SpotifyView.SEARCH) {
                item {
                    OutlinedTextField(
                        value = viewModel.query,
                        onValueChange = viewModel::typeQuery,
                        label = { Text("Search Spotify") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            focus.clearFocus()
                            viewModel.search()
                        }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        if (viewModel.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        viewModel.message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        if (viewModel.starting) item { Text("Asking Spotify...") }
        viewModel.choice?.let { choice ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Which one is ${choice.song.title}?", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (choice.matches.isEmpty()) "Spotify found nothing for it." else "Tap one. From Spotify.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        choice.matches.forEach { match ->
                            ListItem(
                                headlineContent = { Text(match.title) },
                                supportingContent = { Text(match.artist) },
                                trailingContent = {
                                    TextButton(onClick = { openInSpotify(context, match.url) }) {
                                        Text("Open in Spotify")
                                    }
                                },
                                modifier = Modifier.clickable { viewModel.pick(match) },
                            )
                        }
                        Row {
                            if (choice.matches.isEmpty()) {
                                TextButton(onClick = { openInSpotify(context, spotifyLink(choice.song)) }) {
                                    Text("Open in Spotify")
                                }
                            }
                            TextButton(onClick = viewModel::cancelChoice) { Text("Close") }
                        }
                    }
                }
            }
        }
        if (account == Account.SIGNED_IN && viewModel.view != SpotifyView.PLAYLISTS) {
            if (viewModel.tracks.isNotEmpty()) {
                item { Text("From Spotify. Tap one to play it and the ones after it.", style = MaterialTheme.typography.bodySmall) }
            }
            val tracks = viewModel.tracks
            items((tracks.indices).chunked(2)) { pair ->
                @Composable
                fun track(index: Int) = Tile(tracks[index].title, tracks[index].artist, { viewModel.playTrack(index) }) {
                    TextButton(onClick = { openInSpotify(context, tracks[index].url) }) { Text("Open in Spotify") }
                }
                TilePair({ track(pair[0]) }, pair.getOrNull(1)?.let { { track(it) } })
            }
            if (viewModel.browsing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (viewModel.more && !viewModel.browsing) {
                item { OutlinedButton(onClick = viewModel::loadMore) { Text("Load more") } }
            }
        }
        if (signedOut && stale && playlist.songs.isNotEmpty()) {
            item { Text("Press Done for songs that match what you typed.") }
        }
        if (signedOut && !stale && playlist.songs.isNotEmpty()) {
            item {
                Text(
                    "Tap a song to play it and the ones after it. Gemini picked these and can get one wrong.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            itemsIndexed(playlist.songs) { index, song ->
                val liked = playlist.liked.any { songKey(it) == songKey(song) }
                Column(Modifier.fillMaxWidth()) {
                    ListItem(
                        leadingContent = { Text("${index + 1}") },
                        headlineContent = { Text(song.title) },
                        supportingContent = { Text(song.artist) },
                        modifier = Modifier.clickable { viewModel.play(index) },
                    )
                    Row {
                        TextButton(onClick = { viewModel.like(song) }) { Text(if (liked) "Liked" else "Like") }
                        TextButton(onClick = { viewModel.skip(song) }) { Text("Skip") }
                        TextButton(onClick = { openInSpotify(context, spotifyLink(song)) }) { Text("Open in Spotify") }
                    }
                }
            }
        }
        viewModel.spotifyLists?.takeIf { account == Account.SIGNED_IN && viewModel.view == SpotifyView.PLAYLISTS }?.let { lists ->
            item { Text("Your playlists, from Spotify", style = MaterialTheme.typography.titleMedium) }
            items(lists.chunked(2)) { pair ->
                @Composable
                fun playlist(list: MusicList) = Tile(list.name, "Playlist", { viewModel.play(list) }) {
                    TextButton(onClick = { openInSpotify(context, list.url) }) { Text("Open in Spotify") }
                }
                TilePair({ playlist(pair[0]) }, pair.getOrNull(1)?.let { { playlist(it) } })
            }
        }
    }
    playing?.let { MiniPlayer(it, viewModel::togglePause, viewModel::next) }
    }
}

/** What is playing, kept in reach above the bottom bar. */
@Composable
private fun MiniPlayer(now: NowPlaying, onPause: () -> Unit, onNext: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        RowDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(now.title, maxLines = 1, style = MaterialTheme.typography.titleSmall)
                Text(now.artist + " · From Spotify", maxLines = 1, style = MaterialTheme.typography.bodySmall)
                if (!now.canSkip) Text("Spotify isn't allowing a skip right now.", style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = onPause) { Text(if (now.paused) "Play" else "Pause") }
            TextButton(onClick = onNext, enabled = now.canSkip) { Text("Next") }
        }
    }
}

/** Spotify pages open in the Spotify app, or in the browser when it isn't installed. */
private fun openInSpotify(context: Context, url: String) {
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    // The sign-in page must stay in the browser, which hands the answer back to this app.
    if (url.startsWith("https://open.spotify.com/")) {
        val inApp = Intent(view).setPackage("com.spotify.music")
        if (runCatching { context.startActivity(inApp) }.isSuccess) return
    }
    runCatching { context.startActivity(view) }
}
