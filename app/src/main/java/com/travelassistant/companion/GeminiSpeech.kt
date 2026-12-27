package com.travelassistant.companion

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.travelassistant.data.asArray
import com.travelassistant.data.asObject
import com.travelassistant.data.asString
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val SPEECH_MODEL = "gemini-3.8-flash-lite-tts"
internal const val PHONE_VOICE = "phone"
internal const val SPEECH_RATE = 24_000

/** Voice id to what it is called here. The descriptions are Google's. */
internal val VOICES = listOf(
    "Aoede" to "Aoede: breezy",
    "Achernar" to "Achernar: soft",
    "Sulafat" to "Sulafat: warm",
    PHONE_VOICE to "Phone voice (works offline)",
)

private const val COOL_MS = 5 * 60 * 1000L
private const val KEPT_SHORT = 40

/**
 * Speech from Gemini, on its free tier. Null means use the phone's voice: not chosen, offline, over the
 * limit or too slow. After a failure it isn't asked again for a few minutes. Audio is held in memory only.
 */
internal class GeminiSpeech(
    private val builtIn: String,
    private val baseUrl: HttpUrl,
    private val client: OkHttpClient,
    private val ownKey: () -> String = { "" },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var coolUntil = 0L

    /** Short fixed lines, such as the greeting, so they are asked for once. */
    private val kept = mutableMapOf<String, ByteArray>()

    suspend fun say(text: String, voice: String, retry: Boolean = false): ByteArray? {
        if (voice == PHONE_VOICE) return null
        kept["$voice $text"]?.let { return it }
        if (!retry && now() < coolUntil) return null
        return try {
            val audio = ask(text, voice)
            if (text.length <= KEPT_SHORT) kept["$voice $text"] = audio
            audio
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            coolUntil = now() + COOL_MS
            null
        }
    }

    private suspend fun ask(text: String, voice: String): ByteArray {
        val body = buildJsonObject {
            put("model", SPEECH_MODEL)
            put("store", false)
            putJsonArray("input") {
                addJsonObject {
                    put("type", "user_input")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            put("text", text)
                        }
                    }
                }
            }
            putJsonObject("response_format") { put("type", "audio") }
            putJsonObject("generation_config") {
                putJsonArray("speech_config") { addJsonObject { put("voice", voice) } }
            }
        }.toString()
        val key = ownKey().ifBlank { builtIn }
        check(key.isNotBlank()) { "No key" }
        val request = Request.Builder()
            .url(baseUrl.newBuilder().addPathSegments("v1beta/interactions").build())
            .header("x-goog-api-key", key)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        // Longer replies take longer to make; past this the phone's voice is quicker.
        val limit = (6_000L + text.length * 10).coerceAtMost(12_000L)
        val call = client.newBuilder().callTimeout(limit, TimeUnit.MILLISECONDS).build().newCall(request)
        val reply = suspendCancellableCoroutine { waiting ->
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) {
                    runCatching {
                        response.use {
                            check(it.isSuccessful) { "Refused" }
                            it.body.string()
                        }
                    }.fold({ waiting.resume(it) }, { waiting.resumeWithException(it) })
                }
            })
        }
        return parseSpeech(reply)
    }
}

/** The samples in a Gemini speech reply: 16-bit mono at [SPEECH_RATE]. Throws if there are none. */
internal fun parseSpeech(body: String): ByteArray {
    val root = Json.parseToJsonElement(body).asObject() ?: error("Unreadable reply")
    val data = root["steps"].asArray().orEmpty()
        .flatMap { it.asObject()?.get("content").asArray().orEmpty() }
        .mapNotNull { it.asObject()?.takeIf { part -> part["type"].asString() == "audio" }?.get("data").asString() }
        .lastOrNull() ?: error("No audio")
    return samples(Base64.getDecoder().decode(data))
}

/** Takes the samples out of a WAV file. Bytes that aren't one are taken to be samples already. */
internal fun samples(bytes: ByteArray): ByteArray {
    fun tag(at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
    if (bytes.size < 12 || tag(0) != "RIFF") return bytes
    var at = 12
    while (at + 8 <= bytes.size) {
        val size = (0..3).sumOf { (bytes[at + 4 + it].toInt() and 0xff) shl (8 * it) }
        if (tag(at) == "data") {
            val end = if (size <= 0 || at + 8 + size > bytes.size) bytes.size else at + 8 + size
            return bytes.copyOfRange(at + 8, end)
        }
        at += 8 + size + size % 2
    }
    error("No audio")
}

/** Plays samples to the end, or until [stopped] says so. False if the phone couldn't play them. */
internal suspend fun play(audio: ByteArray, attributes: AudioAttributes, stopped: () -> Boolean): Boolean {
    val track = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SPEECH_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(audio.size)
            .build()
            .also {
                check(it.write(audio, 0, audio.size) > 0)
                it.play()
            }
    }.getOrNull() ?: return false
    try {
        val frames = audio.size / 2
        var waited = 0L
        val most = frames * 1000L / SPEECH_RATE + 2_000
        while (!stopped() && track.playbackHeadPosition < frames && waited < most) {
            delay(50)
            waited += 50
        }
    } finally {
        runCatching { track.stop() }
        track.release()
    }
    return true
}
