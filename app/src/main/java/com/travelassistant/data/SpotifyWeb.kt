package com.travelassistant.data

import com.travelassistant.core.Account
import com.travelassistant.core.Match
import com.travelassistant.core.MusicList
import com.travelassistant.core.Song
import com.travelassistant.core.TrackSource
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal const val SPOTIFY_REDIRECT = "com.travelassistant://spotify"

/**
 * Each one is used: replace what is playing, find this phone among the devices, and list the
 * listener's playlists, top tracks and recently played.
 */
internal const val SPOTIFY_SCOPES = "user-modify-playback-state user-read-playback-state playlist-read-private " +
    "user-top-read user-read-recently-played"

internal const val SEARCH_PAGE = 10
private const val TOP_PAGE = 20

/** Sign-in values kept on the phone. */
internal interface SpotifyTokens {
    var access: String?
    var accessUntilMs: Long
    var refresh: String?

    /** The permissions that came with them. */
    var scope: String?

    /** Set while a sign-in is in the browser. */
    var verifier: String?
    var state: String?
}

internal class NotSignedIn : Exception()

/** Spotify has no device to play on. */
internal class NoDevice : Exception()

/** Spotify said no. [code] is its HTTP status and [reason] its own word for why, if it gave one. */
internal class SpotifyRefused(val code: Int, val reason: String) : Exception("Spotify refused ($code $reason)")

/** The search results for one song. [sure] is set only if it can be played without asking. */
internal class Found(val sure: Match?, val matches: List<Match>)

/**
 * Sign-in (authorisation code with PKCE, so there is no client secret), search and playback. What
 * Spotify returns is shown and played, and nothing else: it is not stored or sent anywhere.
 */
internal class SpotifyWeb(
    private val clientId: String,
    private val accounts: HttpUrl,
    private val api: HttpUrl,
    private val client: OkHttpClient,
    private val tokens: SpotifyTokens,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun account(): Account {
        if (tokens.refresh == null) return Account.SIGNED_OUT
        val granted = tokens.scope.orEmpty().split(' ')
        return if (SPOTIFY_SCOPES.split(' ').all { it in granted }) Account.SIGNED_IN else Account.SIGN_IN_AGAIN
    }

    fun signOut() {
        tokens.access = null
        tokens.accessUntilMs = 0
        tokens.refresh = null
        tokens.scope = null
        tokens.verifier = null
        tokens.state = null
    }

    private fun random(): String {
        val bytes = ByteArray(48).also { SecureRandom().nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** The page to open in the browser. */
    fun loginUrl(): String {
        val verifier = random()
        val state = random().take(16)
        tokens.verifier = verifier
        tokens.state = state
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        return accounts.newBuilder().addPathSegment("authorize")
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("redirect_uri", SPOTIFY_REDIRECT)
            .addQueryParameter("state", state)
            .addQueryParameter("scope", SPOTIFY_SCOPES)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("code_challenge", challenge)
            .build().toString()
    }

    /** False if the redirect is not the answer to our own sign-in, or Spotify refused it. */
    suspend fun finishLogin(redirect: String): Boolean {
        val query = redirect.substringAfter('?', "").split('&').associate {
            it.substringBefore('=') to it.substringAfter('=', "")
        }
        val code = query["code"].orEmpty()
        val verifier = tokens.verifier ?: return false
        if (code.isEmpty() || query["state"] != tokens.state) return false
        val done = token(
            FormBody.Builder().add("grant_type", "authorization_code").add("code", code)
                .add("redirect_uri", SPOTIFY_REDIRECT).add("code_verifier", verifier),
        )
        tokens.verifier = null
        tokens.state = null
        return done
    }

    private suspend fun token(form: FormBody.Builder): Boolean {
        val request = Request.Builder().url(accounts.newBuilder().addPathSegments("api/token").build())
            .post(form.add("client_id", clientId).build()).build()
        val reply = client.send(request)
        if (!reply.isSuccessful) return false
        val root = kotlinx.serialization.json.Json.parseToJsonElement(reply.body).asObject() ?: return false
        tokens.access = root["access_token"].asString() ?: return false
        tokens.accessUntilMs = now() + ((root["expires_in"].asDouble() ?: 3600.0) - 60).toLong() * 1000
        root["refresh_token"].asString()?.let { tokens.refresh = it }
        root["scope"].asString()?.let { tokens.scope = it }
        return true
    }

    private suspend fun access(): String {
        // A sign-in from before playback needed these permissions has to be done again.
        val granted = tokens.scope.orEmpty().split(' ')
        if (!SPOTIFY_SCOPES.split(' ').all { it in granted }) throw NotSignedIn()
        tokens.access?.takeIf { now() < tokens.accessUntilMs }?.let { return it }
        val refresh = tokens.refresh ?: throw NotSignedIn()
        if (!token(FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refresh))) {
            tokens.refresh = null
            throw NotSignedIn()
        }
        return tokens.access ?: throw NotSignedIn()
    }

    private fun address(path: String) = api.newBuilder().addPathSegments(path)

    /** Sends a signed-in request and returns the reply body. */
    private suspend fun call(url: HttpUrl, put: String? = null): String {
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${access()}")
        if (put != null) request.put(put.toRequestBody(JSON_MEDIA_TYPE))
        val reply = client.send(request.build())
        if (reply.code == 401) {
            tokens.access = null
            throw NotSignedIn()
        }
        if (reply.isSuccessful) return reply.body
        val error = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(reply.body) }.getOrNull()
            .asObject()?.get("error").asObject()
        throw SpotifyRefused(reply.code, error?.get("reason").asString() ?: error?.get("message").asString().orEmpty())
    }

    private fun parsed(body: String) = kotlinx.serialization.json.Json.parseToJsonElement(body).asObject()

    /** A track as its artists and what is shown and played. */
    private fun track(item: JsonObject?): Pair<List<String>, Match>? {
        val name = item?.get("name").asString() ?: return null
        val uri = item?.get("uri").asString() ?: return null
        val artists = item?.get("artists").asArray().orEmpty().mapNotNull { it.asObject()?.get("name").asString() }
        val link = item?.get("external_urls").asObject()?.get("spotify").asString()
            ?: "https://open.spotify.com/track/" + uri.substringAfterLast(':')
        return artists to Match(name, artists.joinToString(", "), uri, link)
    }

    suspend fun userName(): String? =
        parsed(call(address("v1/me").build()))?.get("display_name").asString()?.takeIf { it.isNotBlank() }

    /** One page of tracks and whether there are more. */
    suspend fun tracks(source: TrackSource, query: String, offset: Int): Pair<List<Match>, Boolean> {
        val url = when (source) {
            TrackSource.SEARCH -> address("v1/search").addQueryParameter("q", query)
                .addQueryParameter("type", "track").addQueryParameter("limit", "$SEARCH_PAGE")
            TrackSource.TOP -> address("v1/me/top/tracks").addQueryParameter("limit", "$TOP_PAGE")
            // Spotify gives only the latest fifty of these.
            TrackSource.RECENT -> address("v1/me/player/recently-played").addQueryParameter("limit", "50")
        }
        if (source != TrackSource.RECENT) url.addQueryParameter("offset", "$offset")
        val root = parsed(call(url.build()))
        val page = if (source == TrackSource.SEARCH) root?.get("tracks").asObject() else root
        val found = page?.get("items").asArray().orEmpty().mapNotNull {
            val item = it.asObject()
            track(if (source == TrackSource.RECENT) item?.get("track").asObject() else item)?.second
        }.distinctBy { it.uri }
        // A search can't be read past its thousandth result.
        val more = source != TrackSource.RECENT && page?.get("next").asString() != null &&
            (source != TrackSource.SEARCH || offset + 2 * SEARCH_PAGE <= 1000)
        return found to more
    }

    suspend fun find(song: Song): Found {
        val url = address("v1/search")
            .addQueryParameter("q", "${song.title} ${song.artist}")
            .addQueryParameter("type", "track")
            .addQueryParameter("limit", "10")
            .build()
        val tracks = parsed(call(url))?.get("tracks").asObject()?.get("items").asArray().orEmpty()
            .mapNotNull { track(it.asObject()) }
        // Spotify lists the most likely first, so ties keep its order.
        val ranked = tracks.sortedByDescending { (artists, match) ->
            titleScore(song.title, match.title) * 2 + artistScore(song.artist, artists)
        }
        val sure = ranked.firstOrNull { (artists, match) -> isSure(song, match.title, artists) }
        // Spotify often lists one recording several times, from a single and an album.
        val shown = ranked.map { it.second }.distinctBy { songKey(Song(it.title, it.artist)) }.take(5)
        return Found(sure?.second, shown)
    }

    /** The id of this phone as Spotify knows it, or of another phone, or null. */
    suspend fun phone(model: String): String? {
        val phones = parsed(call(address("v1/me/player/devices").build()))?.get("devices").asArray().orEmpty()
            .mapNotNull { it.asObject() }
            .filter { it["type"].asString().equals("smartphone", ignoreCase = true) }
        val mine = phones.firstOrNull { it["name"].asString().equals(model, ignoreCase = true) }
            ?: phones.firstOrNull { it["is_active"].toString() == "true" }
            ?: phones.firstOrNull()
        return mine?.get("id").asString()
    }

    /** Replaces what is playing with [uris], from the first. Spotify then carries on by itself. */
    suspend fun play(uris: List<String>, device: String?) = start(
        buildJsonObject {
            putJsonArray("uris") { uris.forEach { add(it) } }
            putJsonObject("offset") { put("position", 0) }
        }.toString(),
        device,
    )

    /** Replaces what is playing with a playlist. */
    suspend fun playContext(uri: String, device: String?) =
        start(buildJsonObject { put("context_uri", uri) }.toString(), device)

    private suspend fun start(body: String, device: String?) {
        val url = address("v1/me/player/play")
        if (device != null) url.addQueryParameter("device_id", device)
        try {
            call(url.build(), put = body)
        } catch (e: SpotifyRefused) {
            if (e.code == 404) throw NoDevice()
            throw e
        }
    }

    suspend fun playlists(): List<MusicList> {
        val url = address("v1/me/playlists").addQueryParameter("limit", "50").build()
        return parsed(call(url))?.get("items").asArray().orEmpty().mapNotNull { element ->
            val item = element.asObject() ?: return@mapNotNull null
            val name = item["name"].asString() ?: return@mapNotNull null
            val uri = item["uri"].asString() ?: return@mapNotNull null
            val link = item["external_urls"].asObject()?.get("spotify").asString()
                ?: "https://open.spotify.com/playlist/" + uri.substringAfterLast(':')
            MusicList(name, uri, link)
        }
    }
}
