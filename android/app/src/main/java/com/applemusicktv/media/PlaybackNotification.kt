package com.applemusicktv.media

import android.graphics.Bitmap
import androidx.media3.session.MediaSession
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Lock-screen / notification-shade media controls ("live activity").
 *
 * Deliberately NOT a MediaSessionService and NOT declared with any media-button / MediaSessionService
 * intent-filter — the previous service was removed because the SYSTEM could start it and Media3 then
 * failed to call startForeground() within 5s → RemoteServiceException killed the app. This service is
 * started ONLY by us (PlayerViewModel), calls startForeground() immediately in onStartCommand, and the
 * system can never auto-start it. The real ExoPlayer + MediaSession stay in PlayerViewModel; this just
 * posts a notification bound to the current session and forwards its button taps back over a bus.
 */
object PlaybackCommandBus {
    // extraBufferCapacity so tryEmit never drops a button press even if the collector is momentarily busy.
    val commands = MutableSharedFlow<String>(extraBufferCapacity = 16)
    const val PREV = "prev"
    const val TOGGLE = "toggle"
    const val NEXT = "next"
    const val STOP = "stop"
}

/** Latest now-playing snapshot the service reads when it (re)builds the notification. Same process as
 *  the ViewModel, so plain @Volatile fields are enough — no IPC, no parcelling. */
object NowPlayingNotificationState {
    @Volatile var session: MediaSession? = null
    @Volatile var title: String = ""
    @Volatile var artist: String = ""
    @Volatile var isPlaying: Boolean = false
    @Volatile var art: Bitmap? = null
}
