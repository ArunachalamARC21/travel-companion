package com.travelassistant.companion

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val LANGUAGE = "en-IN"
/** Tried on the phone when it has no Indian English: better than sending the voice away. */
private const val OTHER_ON_PHONE = "en-US"
// From API 31 and 33.
private const val SERVER_DISCONNECTED = 11
private const val RECOGNIZER_BUSY = 8
private const val RECONNECTS = 8

/**
 * The phone's recogniser is kept from one conversation to the next: closing it and making another leaves
 * it "busy" for a while. It only listens between startListening and its result. Main thread only.
 */
private var kept: SpeechRecognizer? = null
private var keptOnPhone = false
private const val LANGUAGE_NOT_SUPPORTED = 12
private const val LANGUAGE_UNAVAILABLE = 13
private val HEADSETS = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
)

/**
 * Android's own speech recogniser and voice. The recogniser on the phone is used where it can be, and
 * the online one only when that fails. Use from the main thread. [lost] is called if something else,
 * such as a call, takes the sound over.
 */
internal class AndroidVoice(
    private val context: Context,
    /** A nicer voice for [String], or null to use the phone's. */
    private val natural: suspend (String) -> ByteArray?,
    private val lost: () -> Unit,
    /** Only for tests on a phone: recorded audio heard in place of the microphone. */
    private val source: (() -> ParcelFileDescriptor)? = null,
) : Voice {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var onPhone =
        Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    override var online = !onPhone
        private set

    /** Why the online service took over, for the phone test. */
    var fellBackOn = 0
        private set

    private var onPhoneLanguage = LANGUAGE
    private var reconnects = 0

    private val headset = connectHeadset()

    private val attributes = AudioAttributes.Builder()
        .setUsage(
            if (headset) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT,
        )
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { change ->
            // The recogniser borrows the sound briefly itself, so only a real loss or a call ends this.
            val call = audio.mode == AudioManager.MODE_RINGTONE || audio.mode == AudioManager.MODE_IN_CALL
            if (change == AudioManager.AUDIOFOCUS_LOSS || call) lost()
        }
        .build()
        .also { audio.requestAudioFocus(it) }

    private val ready = CompletableDeferred<Boolean>()
    private val tts: TextToSpeech = TextToSpeech(context) { ready.complete(it == TextToSpeech.SUCCESS) }
    private var spoken: CompletableDeferred<Unit>? = null

    private fun prepareVoice() {
        val india = Locale.forLanguageTag(LANGUAGE)
        tts.language = india
        runCatching {
            tts.voices?.firstOrNull { it.locale == india && !it.isNetworkConnectionRequired }
                ?.let { tts.voice = it }
        }
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            private fun done() {
                spoken?.complete(Unit)
            }

            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = done()
            override fun onStop(utteranceId: String?, interrupted: Boolean) = done()

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = done()
        })
    }

    private var prepared = false

    override suspend fun speak(text: String, phoneOnly: Boolean) {
        val done = CompletableDeferred<Unit>()
        spoken = done
        if (!phoneOnly) {
            // A tap while it is still being made gives it up.
            val audio = coroutineScope {
                val making = async { natural(text) }
                select {
                    making.onAwait { it }
                    done.onAwait {
                        making.cancel()
                        null
                    }
                }
            }
            if (done.isCompleted) return
            if (audio != null && play(audio, attributes) { done.isCompleted }) return
        }
        if (withTimeoutOrNull(5_000) { ready.await() } != true) return tone()
        if (!prepared) {
            prepareVoice()
            prepared = true
        }
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "talk") != TextToSpeech.SUCCESS) return tone()
        done.await()
    }

    /** All that is left if the voice itself fails. */
    private fun tone() {
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 100).startTone(ToneGenerator.TONE_SUP_ERROR, 800) }
    }

    override fun interrupt() {
        tts.stop()
        spoken?.complete(Unit)
    }

    override suspend fun listen(): Heard {
        val error: Int
        when (val result = recognise()) {
            is Outcome.Heard -> {
                reconnects = 0
                return result.heard
            }
            is Outcome.Error -> error = result.code
        }
        return when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Heard.Silence
            SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                Heard.Failed("I can't use the microphone, so I have to stop.")
            else -> if (onPhone && onPhoneLanguage == LANGUAGE &&
                (error == LANGUAGE_UNAVAILABLE || error == LANGUAGE_NOT_SUPPORTED)
            ) {
                // The online recogniser drops a lone "stop", so the phone's other English comes first.
                onPhoneLanguage = OTHER_ON_PHONE
                listen()
            } else if (onPhone && (error == SERVER_DISCONNECTED || error == RECOGNIZER_BUSY) &&
                reconnects < RECONNECTS
            ) {
                // The phone's recogniser may still be starting up, or finishing the last time.
                reconnects++
                // Making a new one while it is busy only keeps it busy.
                if (error == SERVER_DISCONNECTED) release()
                delay(700)
                listen()
            } else if (onPhone) {
                // Whatever else went wrong on the phone, the online one is tried instead, and shown.
                fellBackOn = error
                onPhone = false
                online = true
                release()
                listen()
            } else if (error == SpeechRecognizer.ERROR_NETWORK ||
                error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT || error == SpeechRecognizer.ERROR_SERVER
            ) {
                Heard.Failed("There's no internet for speech, so I have to stop.")
            } else {
                Heard.Failed("Speech recognition isn't working, so I have to stop.")
            }
        }
    }

    private sealed interface Outcome {
        class Heard(val heard: com.travelassistant.companion.Heard) : Outcome
        class Error(val code: Int) : Outcome
    }

    private suspend fun recognise(): Outcome = suspendCancellableCoroutine { waiting ->
        if (!onPhone && !SpeechRecognizer.isRecognitionAvailable(context)) {
            waiting.resume(Outcome.Heard(Heard.Failed("This phone has no speech recognition, so I have to stop.")))
            return@suspendCancellableCoroutine
        }
        if (kept != null && keptOnPhone != onPhone) release()
        val engine = kept ?: (
            if (onPhone && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else SpeechRecognizer.createSpeechRecognizer(context)
            ).also {
                kept = it
                keptOnPhone = onPhone
            }
        // Words heard before a failure still count, above all for the safety check.
        var partial = ""
        fun finish(result: Outcome) {
            if (waiting.isActive) waiting.resume(result)
        }
        fun words(bundle: Bundle?) =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val text = words(results).ifBlank { partial }
                finish(Outcome.Heard(if (text.isBlank()) Heard.Silence else Heard.Words(text)))
            }

            override fun onPartialResults(results: Bundle?) {
                words(results).takeIf { it.isNotBlank() }?.let { partial = it }
            }

            override fun onError(error: Int) {
                finish(if (partial.isBlank()) Outcome.Error(error) else Outcome.Heard(Heard.Words(partial)))
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val audio = if (Build.VERSION.SDK_INT >= 33) source?.invoke() else null
        engine.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (onPhone) onPhoneLanguage else LANGUAGE)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .apply {
                    if (audio != null && Build.VERSION.SDK_INT >= 33) {
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, audio)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                    }
                },
        )
        waiting.invokeOnCancellation { runCatching { engine.cancel() } }
    }

    private fun connectHeadset(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            val device = audio.availableCommunicationDevices.firstOrNull { it.type in HEADSETS }
            device != null && audio.setCommunicationDevice(device)
        } else {
            @Suppress("DEPRECATION")
            val bluetooth = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            @Suppress("DEPRECATION")
            if (bluetooth) audio.startBluetoothSco()
            bluetooth
        }
    }.getOrDefault(false)

    private fun release() {
        runCatching { kept?.destroy() }
        kept = null
    }

    override fun close() {
        // Stops listening; the recogniser itself is kept.
        runCatching { kept?.cancel() }
        tts.stop()
        tts.shutdown()
        audio.abandonAudioFocusRequest(focus)
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
            else @Suppress("DEPRECATION") audio.stopBluetoothSco()
        }
    }
}
