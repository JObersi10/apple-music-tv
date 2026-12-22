package com.applemusicktv

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import com.applemusicktv.ui.AppShell
import com.applemusicktv.ui.viewmodel.MusicVideoViewModel
import com.applemusicktv.ui.viewmodel.NavigationViewModel
import com.applemusicktv.ui.viewmodel.PlayerViewModel
import com.applemusicktv.data.repository.MusicRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val navVm: NavigationViewModel by viewModels()
    private val playerVm: PlayerViewModel by viewModels()
    private val mvVm: MusicVideoViewModel by viewModels()

    @Inject lateinit var repo: MusicRepository

    private val pipActionName = "com.applemusicktv.PIP_TOGGLE"
    private var pipReceiver: BroadcastReceiver? = null

    // Runs before Hilt field injection, so this reads the pref directly rather than via
    // LanguagePreferences (manual Configuration override — works down to minSdk 23, unlike
    // AppCompatDelegate.setApplicationLocales which needs AppCompatActivity). "" = system language.
    override fun attachBaseContext(newBase: Context) {
        val lang = newBase.getSharedPreferences("language_prefs", Context.MODE_PRIVATE)
            .getString("language_override", "").orEmpty()
        val ctx = if (lang.isBlank()) newBase else {
            val locale = java.util.Locale(lang)
            val config = Configuration(newBase.resources.configuration)
            config.setLocale(locale)
            newBase.createConfigurationContext(config)
        }
        super.attachBaseContext(ctx)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AppShell() }
        handleIntent(intent)
        // Keep the PiP play/pause button's icon in sync while we're in PiP (the track can
        // pause/resume on its own, e.g. at end of queue).
        lifecycleScope.launch {
            playerVm.state.map { it.isPlaying }.distinctUntilChanged().collect {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
                    runCatching { setPictureInPictureParams(pipParams()) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /**
     * External control (roadmap: intent-based control). Explicit extras:
     *   --es play <ra.id | pl.id | album-id | song-id | music.apple.com URL>
     *   --es cmd  next|prev|pause|play|toggle|favorite|unfavorite
     * plus VIEW deep links to music.apple.com pages. Works cold (onCreate)
     * and warm (onNewIntent, singleTask).
     */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val play = intent.getStringExtra("play")?.trim().orEmpty()
        if (play.isNotEmpty()) { playById(play); return }
        val cmd = intent.getStringExtra("cmd")?.trim()?.lowercase().orEmpty()
        if (cmd.isNotEmpty()) { runCmd(cmd); return }
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            playById(intent.data.toString())
        }
    }

    private fun runCmd(cmd: String) {
        when (cmd) {
            "next" -> playerVm.next()
            "prev", "previous" -> playerVm.prev()
            "pause" -> playerVm.pause()
            "play" -> if (!playerVm.state.value.isPlaying) playerVm.togglePlayPause()
            "toggle" -> playerVm.togglePlayPause()
            "favorite" -> playerVm.state.value.currentSong?.let { playerVm.rateSong(it, 1) }
            "unfavorite" -> playerVm.state.value.currentSong?.let { playerVm.rateSong(it, -1) }
            else -> android.util.Log.w("IntentCmd", "unknown cmd: $cmd")
        }
    }

    private fun parsePlayTarget(rawIn: String): Pair<String, String>? {
        val raw = rawIn.trim()
        if (raw.isEmpty()) return null
        if (raw.startsWith("ra.")) return "station" to raw
        if (raw.startsWith("pl.") || raw.startsWith("p.")) return "playlist" to raw
        // Bare library song id (i.xxx) — a gap found testing via the intent control: only
        // ra./pl./p., URLs, and all-digit catalog ids were recognized, so `--es play i.xxx`
        // silently failed ("unparsed target"). Library song ids are never swapped for catalog
        // ids elsewhere in the app; route it straight to "song".
        if (raw.startsWith("i.")) return "song" to raw
        if (raw.contains("://") || raw.contains("/")) {
            val uri = runCatching { android.net.Uri.parse(raw) }.getOrNull() ?: return null
            val segs = uri.pathSegments.filter { it.isNotBlank() }
            val qi = uri.getQueryParameter("i")
            if (!qi.isNullOrBlank()) return "song" to qi
            val kindIdx = segs.indexOfFirst { it in setOf("song", "album", "playlist", "station") }
            if (kindIdx < 0) return null
            val kind = segs[kindIdx]
            val id = uri.getQueryParameter("id") ?: segs.lastOrNull() ?: return null
            return kind to id
        }
        if (raw.all { it.isDigit() }) return "auto" to raw
        return null
    }

    private fun playById(raw: String) {
        val (kind, id) = parsePlayTarget(raw) ?: run {
            android.util.Log.w("IntentPlay", "unparsed target: $raw")
            return
        }
        lifecycleScope.launch {
            when (kind) {
                "station" -> playerVm.playStation(id)
                "playlist" -> {
                    val tracks = repo.getPlaylistTracks(id).getOrDefault(emptyList())
                    if (tracks.isNotEmpty()) playerVm.playAlbum(
                        tracks,
                        containerGlobalId = id.takeIf { it.startsWith("pl.") },
                        containerLibraryId = id.takeIf { it.startsWith("p.") },
                        featureName = "playlist_detail",
                    )
                }
                "album" -> {
                    val tracks = repo.getAlbumTracks(id).getOrDefault(emptyList())
                    if (tracks.isNotEmpty()) playerVm.playAlbum(tracks)
                }
                "song" -> {
                    val song = repo.getSong(id).getOrNull()
                    if (song != null) playerVm.playSong(song)
                }
                else -> {
                    val song = repo.getSong(id).getOrNull()
                    if (song != null) {
                        playerVm.playSong(song)
                    } else {
                        val tracks = repo.getAlbumTracks(id).getOrDefault(emptyList())
                        if (tracks.isNotEmpty()) playerVm.playAlbum(tracks)
                    }
                }
            }
        }
    }

    /** PiP params with a single play/pause remote action wired to a broadcast we handle. */
    private fun pipParams(): PictureInPictureParams {
        val playing = playerVm.state.value.isPlaying
        val icon = Icon.createWithResource(
            this,
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
        )
        val label = if (playing) "Pause" else "Play"
        val pi = PendingIntent.getBroadcast(
            this, 0,
            Intent(pipActionName).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(listOf(RemoteAction(icon, label, label, pi)))
            .build()
    }

    /** Enter Picture-in-Picture. May be unsupported on some Fire TV hardware — harmless no-op there. */
    fun enterPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    /** Home / recents while on Now Playing → drop into PiP. Anywhere else, just keep playing. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Only drop into PiP when something is actually PLAYING — a paused song/video should just
        // background quietly, not pop a frozen PiP tile.
        val playing = playerVm.state.value.isPlaying || mvVm.state.value.playing
        if ((navVm.isOnNowPlaying || navVm.isOnMusicVideo) && playing && !isInPictureInPictureMode) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPip, newConfig)
        playerVm.setPipMode(isInPip)
        if (isInPip) {
            // Register a receiver for the PiP button so its taps actually toggle playback.
            if (pipReceiver == null) {
                pipReceiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, i: Intent?) {
                        if (i?.action == pipActionName) {
                            playerVm.togglePlayPause()
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
                                runCatching { setPictureInPictureParams(pipParams()) }
                            }
                        }
                    }
                }
                val filter = IntentFilter(pipActionName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(pipReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    registerReceiver(pipReceiver, filter)
                }
            }
        } else {
            pipReceiver?.let { runCatching { unregisterReceiver(it) } }
            pipReceiver = null
        }
    }

    override fun onStop() {
        super.onStop()
        if (isInPictureInPictureMode) return   // background audio is for PiP only
        // Low Power quit-on-exit (toggle, default OFF): leaving the app — home, recents, standby —
        // saves the position SYNCHRONOUSLY and ends the process so nothing stays resident holding the
        // Widevine CDM, decoders and artwork caches on these 1.5–2GB boxes. Every launch is then a
        // cold start; Now Playing restores the last track paused at the position left.
        if (playerVm.isQuitOnExit()) {
            playerVm.prepareForQuit()
            finishAndRemoveTask()
            android.os.Process.killProcess(android.os.Process.myPid())
            return
        }
        playerVm.pause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // ── Game controller (PS/Xbox) shortcuts, context-independent ──────────────
        // R1/L1 = next/prev top nav tab; Square = play/pause, Triangle = the Menu button (Now Playing /
        // toggle the lyrics↔queue panel); − (Select) = previous song, + (Start) = next song. Handled
        // before the per-screen branches so they work everywhere.
        // repeatCount == 0 → ignore auto-repeat while a button is HELD, so holding a shoulder/face
        // button fires its action once instead of brrrp-ing through the whole queue / tab bar. Seek
        // (R2/L2) deliberately allows repeat below so a held trigger scrubs.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_R1 -> { navVm.cycleTab(1); return true }
                KeyEvent.KEYCODE_BUTTON_L1 -> { navVm.cycleTab(-1); return true }
                KeyEvent.KEYCODE_BUTTON_X -> {   // Square → play/pause
                    if (navVm.isOnMusicVideo) mvVm.togglePlayPause() else playerVm.togglePlayPause()
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_Y -> {   // Triangle → Menu (Now Playing / toggle lyrics↔queue)
                    if (navVm.isOnNowPlaying) {
                        if (navVm.isOnMusicVideo) mvVm.toggleQueue() else navVm.toggleQueuePanel()
                    } else navVm.navigateToNowPlaying()
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_SELECT -> { if (navVm.isOnMusicVideo) mvVm.prev() else playerVm.prev(); return true }
                KeyEvent.KEYCODE_BUTTON_START -> { if (navVm.isOnMusicVideo) mvVm.next() else playerVm.next(); return true }
                KeyEvent.KEYCODE_BUTTON_THUMBR -> { playerVm.toggleRumble(); return true }
            }
        }
        // While a video is active, media keys drive the VIDEO — never the (paused) audio
        // player. D-pad keys still fall through so the fullscreen video screen (or the UI
        // behind an in-app PiP) can handle them.
        if (navVm.isOnMusicVideo) {
            // repeatCount == 0 → one action per press; holding never machine-guns through the queue.
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { mvVm.next(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> { mvVm.prev(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE ->
                    { mvVm.togglePlayPause(); return true }
                KeyEvent.KEYCODE_BUTTON_R2 -> { mvVm.seekBy(15_000L); return true }
                KeyEvent.KEYCODE_BUTTON_L2 -> { mvVm.seekBy(-15_000L); return true }
                // A video can be the current track while you browse other tabs (it keeps playing).
                // Only toggle the in-video queue when actually ON the video screen; elsewhere Menu
                // brings the video fullscreen (Now Playing), same as for audio.
                KeyEvent.KEYCODE_MENU -> {
                    if (navVm.isOnNowPlaying) mvVm.toggleQueue() else navVm.navigateToNowPlaying()
                    return true
                }
            }
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            // Log EVERY remote/hardware key at the entry point (Fire TV remotes have no media-transport
            // keys, so a media-only filter logged nothing). Now any press shows a KEY line, so a skip
            // with NO preceding KEY line is provably automatic (crossfade/error advance), not the remote.
            // Navigation arrows are deliberately NOT logged — D-pad browsing would flood the log;
            // Menu / DPAD_CENTER / media keys still are, so a manual skip has a KEY line and an
            // automatic one (crossfade/error) is identifiable by its absence.
            if (event.keyCode !in intArrayOf(
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
                runCatching { playerVm.logAction("KEY ${KeyEvent.keyCodeToString(event.keyCode)}") }
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_MENU -> {
                    if (navVm.isOnNowPlaying) navVm.toggleQueuePanel()
                    else navVm.navigateToNowPlaying()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { playerVm.togglePlayPause(); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT     -> { playerVm.next(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { playerVm.prev(); return true }
                KeyEvent.KEYCODE_BUTTON_R2      -> { playerVm.seekForward(); return true }
                KeyEvent.KEYCODE_BUTTON_L2      -> { playerVm.seekBack(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { playerVm.next(); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND       -> { playerVm.prev(); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
