package com.travelassistant.companion

import android.Manifest
import android.content.pm.PackageManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.travelassistant.MainActivity
import com.travelassistant.R
import com.travelassistant.TravelAssistantApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val CHANNEL = "talk"
private const val ID = 1
private const val START = "start"
private const val TAP = "tap"
private const val STOP = "stop"

/**
 * Holds a conversation started by a tap, so it carries on while another app such as Google Maps is in
 * front. It shows a notification with a Stop button, is never restarted by the system and never starts
 * one by itself.
 */
class TalkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var voice: Voice? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = (application as TravelAssistantApplication).container
        val talk = container.talk
        when (intent?.action) {
            START -> {
                show()
                if (job?.isActive == true) return START_NOT_STICKY
                val natural: suspend (String) -> ByteArray? =
                    { container.speech.say(it, container.companionStore.settings.value.voice) }
                val mine = AndroidVoice(this, natural, lost = { stopSelf() })
                voice = mine
                job = scope.launch {
                    try {
                        talk.run(mine)
                    } finally {
                        stopSelf()
                    }
                }
            }
            // A tap while it speaks cuts the reply short; a tap otherwise ends the conversation.
            TAP -> if (talk.state.value.phase == Phase.SPEAKING) {
                voice?.interrupt()
            } else {
                talk.close()
                stopSelf()
            }
            else -> {
                talk.close()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun show() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Companion conversation", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(this, 1, intent(this, STOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Conversation on")
            .setContentText("The microphone is in use.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            // Without the location type, the area can't be read while another app is in front.
            val located = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            startForeground(
                ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    if (located) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } else {
            startForeground(ID, notification)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        voice?.close()
        voice = null
    }

    companion object {
        private fun intent(context: Context, action: String) =
            Intent(context, TalkService::class.java).setAction(action)

        /** Only call this from a tap, with the app in front and the microphone allowed. */
        fun start(context: Context) {
            context.startForegroundService(intent(context, START))
        }

        fun tap(context: Context) {
            context.startService(intent(context, TAP))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TalkService::class.java))
        }
    }
}
