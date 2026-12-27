package com.travelassistant.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.NamedPlace
import com.travelassistant.data.Announcer
import com.travelassistant.data.GuideRoute
import com.travelassistant.data.Maneuver
import com.travelassistant.data.Rerouter
import com.travelassistant.data.Step
import com.travelassistant.data.locate
import com.travelassistant.data.openText
import com.travelassistant.data.shownMetres
import com.travelassistant.data.step
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val GPS_QUIET_MS = 10_000L

/** The phone's own voice, ducking other sound for the length of each line. */
private class TurnVoice(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).build()
    private var ready = false
    private var waiting: String? = null
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts.language = Locale.forLanguageTag("en-IN")
                tts.setAudioAttributes(attributes)
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        audio.abandonAudioFocusRequest(focus)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        audio.abandonAudioFocusRequest(focus)
                    }
                })
                ready = true
                waiting?.let(::say)
            }
        }
    }

    fun say(text: String) {
        if (!ready) {
            waiting = text
            return
        }
        waiting = null
        audio.requestAudioFocus(focus)
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "turn")
    }

    /** Lets the last line finish before closing. */
    suspend fun close() {
        var waited = 0
        while (tts.isSpeaking && waited < 8_000) {
            delay(200)
            waited += 200
        }
        tts.shutdown()
        audio.abandonAudioFocusRequest(focus)
    }
}

/**
 * Turn-by-turn to one place: an arrow, how far to the turn, the place, how far is left and whether it
 * is open. It keeps the loaded route when GPS or the internet goes, and draws only turns the routing
 * server gave. [companionTalking] holds speech back so the two never overlap.
 */
@SuppressLint("MissingPermission")
@Composable
internal fun GuideScreen(
    place: NamedPlace,
    route: suspend (GeoPoint, GeoPoint) -> GuideRoute?,
    companionTalking: () -> Boolean,
    onOpenMaps: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    var loaded by remember { mutableStateOf<GuideRoute?>(null) }
    var here by remember { mutableStateOf<Location?>(null) }
    var fixedAt by remember { mutableStateOf(0L) }
    var shown by remember { mutableStateOf<Step?>(null) }
    var note by remember { mutableStateOf<String?>("Waiting for GPS") }
    var offRoute by remember { mutableStateOf(false) }
    val voice = remember { TurnVoice(context.applicationContext) }
    val announcer = remember { arrayOf(Announcer()) }
    val rerouter = remember { Rerouter() }
    val along = remember { doubleArrayOf(0.0) }
    val scope = rememberCoroutineScope()
    val pending = remember { mutableListOf<String>() }
    var asking by remember { mutableStateOf(false) }
    val precise = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    BackHandler(onBack = onDone)

    // Portrait, screen on, and position only while this is in front.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val activity = context as? ComponentActivity
        val before = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val manager = context.getSystemService(LocationManager::class.java)
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                here = location
                fixedAt = System.currentTimeMillis()
            }

            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        }
        val watch = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && precise) {
                runCatching { manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000, 0f, listener) }
            }
            if (event == Lifecycle.Event.ON_STOP) manager.removeUpdates(listener)
        }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            manager.removeUpdates(listener)
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = before
        }
    }

    fun load(from: GeoPoint, again: Boolean) {
        if (asking || !rerouter.mayAsk(System.currentTimeMillis())) return
        asking = true
        scope.launch {
            val found = runCatching { route(from, place.point) }.getOrNull()
            asking = false
            rerouter.answered(found != null)
            if (found != null) {
                loaded = found
                along[0] = 0.0
                announcer[0] = Announcer()
                offRoute = false
                note = null
                pending += if (again) "New route." else "Starting directions to ${place.name}."
            } else {
                val said = if (loaded == null) "Couldn't get a route. Check the internet."
                else "No internet. Keeping the loaded route."
                if (note != said) pending += said
                note = said
            }
        }
    }

    // A new position: place it on the route, say what is due, and reroute only if truly off it.
    LaunchedEffect(here, loaded == null) {
        val fix = here ?: return@LaunchedEffect
        val at = GeoPoint(fix.latitude, fix.longitude)
        val current = loaded ?: return@LaunchedEffect load(at, again = false)
        if (note == "GPS lost. Keeping the route.") note = null
        val spot = locate(current, at, along[0])
        val accuracy = if (fix.hasAccuracy()) fix.accuracy else 0f
        if (rerouter.isOff(spot, accuracy)) {
            offRoute = true
            load(at, again = true)
            return@LaunchedEffect
        }
        if (spot.offM > com.travelassistant.data.OFF_ROUTE_M) return@LaunchedEffect
        offRoute = false
        along[0] = spot.alongM
        val next = step(current, spot, at)
        shown = next
        if (next.arrived) {
            voice.say("You've arrived at ${place.name}.")
            voice.close()
            onDone()
        } else {
            announcer[0].say(next, if (fix.hasSpeed()) fix.speed else 0f)?.let { pending += it }
        }
    }

    // Speech waits its turn behind the companion; GPS silence is noticed here too.
    LaunchedEffect(Unit) {
        while (true) {
            if (pending.isNotEmpty() && !companionTalking()) voice.say(pending.removeAt(0))
            if (fixedAt != 0L && System.currentTimeMillis() - fixedAt > GPS_QUIET_MS &&
                note != "GPS lost. Keeping the route."
            ) {
                note = "GPS lost. Keeping the route."
                pending += note!!
            }
            delay(500)
        }
    }
    DisposableEffect(Unit) { onDispose { scope.launch { voice.close() } } }

    // Black on white whatever the theme, for reading in sunlight.
    Surface(Modifier.fillMaxSize(), color = Color.White, contentColor = Color.Black) {
        Column(
            Modifier.fillMaxSize().background(Color.White).safeDrawingPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val now = shown
            val lost = note == "GPS lost. Keeping the route."
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                when {
                    !precise -> Big("Allow precise location for directions", 32)
                    offRoute -> Big("Off the route", 44)
                    now?.turn != null -> {
                        TurnArrow(now.turn, Modifier.size(260.dp))
                        Big(if (lost) "--" else shownMetres(now.toTurnM), 72)
                    }
                    now != null -> Big("Head to the destination", 36)
                    else -> Big("Getting the route", 36)
                }
                note?.takeIf { precise }?.let { Big(it, 24) }
            }
            Big(place.name, 34)
            val km = loaded?.metres ?: 0.0
            val minutes = if (km > 0 && now != null) (now.leftM / km * (loaded?.minutes ?: 0)).toInt() else 0
            if (now != null) Big("${shownMetres(now.leftM)} left", 30)
            Big(openText(place.hours, LocalDateTime.now(ZoneId.of("Asia/Kolkata")), minutes), 24)
            Button(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.Black, contentColor = Color.White),
            ) { Big("Stop", 28) }
            OutlinedButton(
                onClick = onOpenMaps,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.Black),
            ) { Text("Open in Google Maps", fontSize = 20.sp) }
        }
    }
}

@Composable
private fun Big(text: String, size: Int) =
    Text(text, fontSize = size.sp, lineHeight = (size * 1.15).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)

/** Degrees from straight ahead for each of the server's turn types; null means carry straight on. */
internal fun turnAngle(type: Int): Int = when (type) {
    9, 18, 20, 23 -> 45
    10 -> 90
    11 -> 135
    12 -> 180
    13 -> -180
    14 -> -135
    15 -> -90
    16, 19, 21, 24 -> -45
    else -> 0
}

@Composable
private fun TurnArrow(turn: Maneuver, modifier: Modifier) {
    val angle = Math.toRadians(turnAngle(turn.type).toDouble())
    Canvas(modifier) {
        val w = size.width
        val middle = Offset(w * 0.5f, w * 0.52f)
        val tip = Offset(middle.x + w * 0.38f * sin(angle).toFloat(), middle.y - w * 0.38f * cos(angle).toFloat())
        val shaft = Path().apply {
            moveTo(w * 0.5f, w * 0.96f)
            lineTo(middle.x, middle.y)
            lineTo(tip.x, tip.y)
        }
        drawPath(shaft, Color.Black, style = Stroke(w * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        for (side in listOf(-1, 1)) {
            val back = angle + Math.PI + side * Math.toRadians(42.0)
            drawLine(
                Color.Black, tip,
                Offset(tip.x + w * 0.2f * sin(back).toFloat(), tip.y - w * 0.2f * cos(back).toFloat()),
                strokeWidth = w * 0.11f, cap = StrokeCap.Round,
            )
        }
    }
}
