package com.travelassistant.companion

import com.travelassistant.core.NamedPlace
import android.media.AudioAttributes
import androidx.compose.foundation.clickable
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.travelassistant.R
import com.travelassistant.core.Contact
import java.text.DateFormat
import java.util.Date

private fun allowed(context: Context, permission: String) =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

private fun dial(context: Context, number: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))) }
}

/** The talking screen. Opening it by tap starts a conversation; nothing has to be read or typed. */
@Composable
internal fun TalkScreen(
    store: CompanionStore,
    talk: Talk,
    trusted: List<Contact>,
    onClose: () -> Unit,
    /** They said or pressed stop. */
    onStopped: () -> Unit,
    /** They said yes, or pressed Go, to a place. */
    onGo: (NamedPlace) -> Unit,
) {
    val context = LocalContext.current
    val settings by store.settings.collectAsStateWithLifecycle()
    val state by talk.state.collectAsStateWithLifecycle()
    var refused by rememberSaveable { mutableStateOf(false) }
    var started by rememberSaveable { mutableStateOf(false) }

    val close = {
        TalkService.stop(context)
        onClose()
    }
    BackHandler(onBack = close)
    LaunchedEffect(state.go) {
        state.go?.let {
            talk.goSeen()
            TalkService.stop(context)
            onGo(it)
        }
    }
    LaunchedEffect(state.closed) {
        if (state.closed) {
            talk.closedSeen()
            onStopped()
        }
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (allowed(context, Manifest.permission.RECORD_AUDIO)) TalkService.start(context) else refused = true
    }
    val begin = {
        refused = false
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filterNot { allowed(context, it) }
        if (wanted.isEmpty()) TalkService.start(context) else ask.launch(wanted.toTypedArray())
    }

    Surface(Modifier.fillMaxSize()) {
        if (!settings.consented) {
            Consent(store, onDecline = close)
            return@Surface
        }
        // The one tap that opened this screen also starts the conversation.
        LaunchedEffect(Unit) {
            if (!started) {
                started = true
                begin()
            }
        }
        // The screen stays on while talking. Without a visible notification, leaving ends it.
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val window = (context as? ComponentActivity)?.window
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val watch = LifecycleEventObserver { _, event ->
                val shown = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
                if (event == Lifecycle.Event.ON_STOP && !shown) TalkService.stop(context)
            }
            owner.lifecycle.addObserver(watch)
            onDispose {
                owner.lifecycle.removeObserver(watch)
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            TextButton(onClick = close, Modifier.align(Alignment.Start)) { Text("← Back") }
            val on = state.phase != Phase.IDLE
            Surface(
                onClick = { if (on) TalkService.tap(context) else begin() },
                modifier = Modifier.size(200.dp),
                shape = CircleShape,
                color = if (on) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                contentColor = MaterialTheme.colorScheme.surface,
            ) {
                Icon(
                    painterResource(R.drawable.ic_mic),
                    if (on) "Stop or interrupt" else "Start talking",
                    Modifier.padding(56.dp),
                )
            }
            Text(
                when (state.phase) {
                    Phase.IDLE -> "Tap to talk"
                    Phase.STARTING -> "Starting"
                    Phase.LISTENING -> "Listening"
                    Phase.THINKING -> "Thinking"
                    Phase.SPEAKING -> "Speaking. Tap to interrupt"
                },
                style = MaterialTheme.typography.headlineSmall,
            )
            if (on) {
                OutlinedButton(
                    onClick = {
                        talk.close()
                        TalkService.stop(context)
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                ) { Text("Stop", style = MaterialTheme.typography.titleMedium) }
            }
            if (on && state.online) {
                Icon(
                    painterResource(R.drawable.ic_cloud),
                    "Online speech service in use",
                    Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.offer?.let { place ->
                CallButton("Go to ${place.name}") { talk.go() }
            }
            if (refused) Text("The microphone isn't allowed. Allow it in the phone's settings.")
            if (state.help) {
                CallButton("Call Tele-MANAS 14416") { dial(context, "14416") }
                CallButton("Call 112") { dial(context, "112") }
                trusted.take(2).forEach { CallButton("Call ${it.name}") { dial(context, it.phone) } }
                if (trusted.isEmpty()) Text("Ring someone you trust too.")
            }
        }
    }
}

@Composable
private fun CallButton(text: String, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

private const val CONSENT_SHORT =
    "Your words, area and trip go to Google and may be reviewed. Don't share private things."

private val DETAILS = listOf(
    "This is an AI, not a person or a therapist. It doesn't diagnose or give medical advice.",
    "Sent to Google's Gemini, on its free tier: what you say as text, your town or area (not your exact " +
        "position), the time, weather, vehicle, and your trip with its stops, food and petrol bunks. Never " +
        "your name or contacts. Google may use this to improve its products, and people there may review it.",
    "Replies are turned into speech by Gemini too, unless you choose the phone voice.",
    "Your area's name comes from OpenStreetMap, which is sent your position rounded to about a kilometre.",
    "Speech is turned into text on this phone where it can be. Where it can't, Android's online " +
        "recogniser gets your voice audio; its provider is usually Google. A cloud icon shows when it does.",
    "If you mention self-harm or danger, it gives Tele-MANAS 14416 and 112. The check on the phone can " +
        "miss things.",
    "A conversation you start with a tap carries on while you use other apps, with a notification and a " +
        "Stop button. It never starts by itself.",
)

private const val SAVING =
    "Text only, never audio. It stays on this phone, is left out of backups and is removed after 30 days. " +
        "Recent lines are sent to Gemini as context. Delete it in Profile, under Companion."

@Composable
private fun Consent(store: CompanionStore, onDecline: () -> Unit) {
    var save by rememberSaveable { mutableStateOf(store.settings.value.saveHistory) }
    var more by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(CONSENT_SHORT, style = MaterialTheme.typography.titleLarge)
        Button(
            onClick = { store.update { it.copy(agreed = CONSENT_VERSION, saveHistory = save) } },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text("Accept") }
        OutlinedButton(onDecline, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Decline") }
        TextButton(onClick = { more = !more }) { Text(if (more) "Less" else "More") }
        if (more) {
            DETAILS.forEach { Text(it) }
            SaveSwitch(save) { save = it }
        }
    }
}

@Composable
private fun SaveSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Save conversation text", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(on, onChange)
        }
        Text(SAVING, style = MaterialTheme.typography.bodySmall)
    }
}

/** The Profile page: the saving switch and what has been saved. */
@Composable
internal fun CompanionPage(store: CompanionStore, speech: GeminiSpeech) {
    val settings by store.settings.collectAsStateWithLifecycle()
    val history by store.history.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<Long?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        VoicePicker(store, speech)
        HorizontalDivider()
        SaveSwitch(settings.saveHistory) { on -> store.update { it.copy(saveHistory = on) } }
        if (history.isEmpty()) {
            Text("Nothing saved.")
            return@Column
        }
        OutlinedButton(onClick = store::deleteAll, Modifier.fillMaxWidth()) { Text("Delete all") }
        history.asReversed().forEach { talk ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { open = talk.startedAtMs.takeIf { it != open } },
                    modifier = Modifier.weight(1f),
                ) {
                    val on = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    Text(on.format(Date(talk.startedAtMs)), Modifier.fillMaxWidth())
                }
                TextButton(onClick = { store.delete(talk.startedAtMs) }) { Text("Delete") }
            }
            if (open == talk.startedAtMs) {
                talk.turns.forEach {
                    Text((if (it.fromMe) "You: " else "Companion: ") + it.text, style = MaterialTheme.typography.bodySmall)
                }
            }
            HorizontalDivider()
        }
    }
}

private const val SAMPLE = "Hello. I'm here for the ride. Take it easy on the bends."

@Composable
private fun VoicePicker(store: CompanionStore, speech: GeminiSpeech) {
    val settings by store.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf<Job?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    Text("Voice", style = MaterialTheme.typography.titleMedium)
    VOICES.forEach { (id, name) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable { store.update { it.copy(voice = id) } },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(settings.voice == id, onClick = null, Modifier.padding(end = 12.dp))
                Text(name)
            }
            if (id != PHONE_VOICE) {
                TextButton(
                    onClick = {
                        playing?.cancel()
                        playing = scope.launch {
                            note = "Getting the voice..."
                            val audio = speech.say(SAMPLE, id, retry = true)
                            val heard = audio != null && play(audio, AudioAttributes.Builder().build()) { false }
                            note = if (heard) null else "Couldn't get that voice. Offline or over the free limit."
                        }
                    },
                ) { Text("Hear") }
            }
        }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
