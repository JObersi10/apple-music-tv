package com.applemusicktv.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaStyleNotificationHelper
import com.applemusicktv.MainActivity

/**
 * Foreground service that shows the media notification / lock-screen controls for the audio player.
 * Started and stopped only by [com.applemusicktv.ui.viewmodel.PlayerViewModel]; never auto-started by
 * the system (no intent-filter). Calls startForeground() immediately so it can never trip the 5s
 * RemoteServiceException. Button taps are forwarded to [PlaybackCommandBus]; the ViewModel drives the
 * real player. Rebuilt notifications pick up the current session + metadata from [NowPlayingNotificationState].
 */
@UnstableApi
class PlaybackNotificationService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREV -> PlaybackCommandBus.commands.tryEmit(PlaybackCommandBus.PREV)
            ACTION_TOGGLE -> PlaybackCommandBus.commands.tryEmit(PlaybackCommandBus.TOGGLE)
            ACTION_NEXT -> PlaybackCommandBus.commands.tryEmit(PlaybackCommandBus.NEXT)
            ACTION_STOP -> {
                PlaybackCommandBus.commands.tryEmit(PlaybackCommandBus.STOP)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        // Always (re)post + stay foreground: an action tap or a metadata/play-state update both route here.
        runCatching { startForeground(NOTIF_ID, build()) }
        return START_NOT_STICKY
    }

    private fun build(): Notification {
        ensureChannel()
        val s = NowPlayingNotificationState

        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )

        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(s.title.ifBlank { "Apple Music TV" })
            .setContentText(s.artist)
            .setContentIntent(contentIntent)
            .setOngoing(s.isPlaying)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_previous, "Previous", ACTION_PREV))
            .addAction(
                if (s.isPlaying) action(android.R.drawable.ic_media_pause, "Pause", ACTION_TOGGLE)
                else action(android.R.drawable.ic_media_play, "Play", ACTION_TOGGLE),
            )
            .addAction(action(android.R.drawable.ic_media_next, "Next", ACTION_NEXT))

        s.art?.let { b.setLargeIcon(it) }

        // Bind to the live MediaSession so the system renders rich media controls (quick-settings
        // player on 13+, lock screen, Bluetooth/Android Auto) and shows the three actions compactly.
        s.session?.let { session ->
            b.setStyle(
                MediaStyleNotificationHelper.MediaStyle(session).setShowActionsInCompactView(0, 1, 2),
            )
        }
        return b.build()
    }

    private fun action(icon: Int, title: String, act: String): NotificationCompat.Action {
        val pi = PendingIntent.getService(
            this, act.hashCode(),
            Intent(this, PlaybackNotificationService::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action(icon, title, pi)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Now Playing", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
            )
        }
    }

    companion object {
        const val CHANNEL = "am_now_playing"
        const val NOTIF_ID = 7
        const val ACTION_PREV = "com.applemusicktv.media.PREV"
        const val ACTION_TOGGLE = "com.applemusicktv.media.TOGGLE"
        const val ACTION_NEXT = "com.applemusicktv.media.NEXT"
        const val ACTION_STOP = "com.applemusicktv.media.STOP"
    }
}
