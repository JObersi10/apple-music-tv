package com.applemusicktv.ui.viewmodel

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.applemusicktv.data.LyricsOffsetPreferences
import com.applemusicktv.data.MutPreferences
import com.applemusicktv.data.ServerPreferences
import com.applemusicktv.media.InAppWebServer
import com.applemusicktv.data.model.Album
import com.applemusicktv.data.model.Song
import com.applemusicktv.data.network.LyricLine
import com.applemusicktv.data.repository.MusicRepository
import com.applemusicktv.media.AppleDirectClient
import com.applemusicktv.media.AppleMusicDrmCallback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import com.applemusicktv.media.BeatAnalyzer
import com.applemusicktv.media.BeatAwareRenderersFactory
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class RepeatMode { Off, One, All }

/** Rebuffers on one song before standalone is abandoned for it. */
private const val STUTTER_LIMIT = 3
/** AutoMix: max speed stretch of the incoming track to tempo-match (Orpheon uses 0.08 = ±8 %). */
private const val AM_MAX_STRETCH = 0.08f
/** AutoMix mix length — INDEPENDENT of the crossfade setting. The beat-matched blend runs over the last
 *  ~10s of the song; the start can snap up to [AUTOMIX_BEAT_ARM_MS] earlier onto a strong beat. */
private const val AUTOMIX_FADE_MS = 10_000L
private const val AUTOMIX_BEAT_ARM_MS = 2_500L
/** Transient mix aborts (cfExo error / pre-wait timeout) tolerated per outgoing→incoming pair
 *  before the pair is marked skip for the rest of that transition. */
private const val CROSSFADE_ABORT_CAP = 2
/** How hard AutoMix ducks the OUTGOING song's vocals at the top of a transition (0..1). */
private const val AUTOMIX_VOCAL_DUCK = 0.9f
/** Sleep timer eases the volume down over this window before pausing. */
private const val SLEEP_FADE_MS = 5_000L

/** Dump schm/tenc/pssh of the standalone init segment. Costs a full segment download. */
private const val PROBE_INIT_SEGMENT = false

/** Path 1 milestone: run our own software Widevine CDM and log the raw content key
 *  (AMKEY). Compare against server/get_key.py for the same track to prove the on-device
 *  CDM derives the correct key before building the in-app decrypt. */
private const val PROBE_CDM_KEY = false

/** Path 1: decrypt segments in-app with our own CDM and play CLEAR AAC (no MediaDrm),
 *  which is what kills the 0x4004 chop. Falls back to the MediaDrm path on failure. */
private const val DECRYPT_IN_APP = true

/** DIAGNOSTIC: capture decoded PCM of the first track to inspect the chop offline. */
private const val CAPTURE_PCM = false

/**
 * What the Now Playing screen draws behind the card.
 *
 * - [DYNAMIC]: the drifting, album-coloured beat blobs (default).
 * - [PROJECTOR]: the same blobs pulled to the centre on true black, dissolved to black on every
 *   edge, so a projected image has no visible boundary. Halo brightness stays constant with the
 *   beat — only size moves — so the black never pumps.
 * - [BLACK]: plain black, no blobs, no beat.
 */
enum class NowPlayingBackground(val label: String) {
    DYNAMIC("Dynamic"),
    LAVALAMP("Lava Lamp"),
    PROJECTOR("Projector"),
    BLACK("Black"),
    ;

    companion object {
        fun fromName(name: String?): NowPlayingBackground =
            entries.firstOrNull { it.name == name } ?: DYNAMIC
    }
}

// Apple Music live radio stations (isLive=true). Fixed set — these stream a live Widevine HLS
// feed via /v1/play/assets, unlike personal/genre stations which return a next-tracks song queue.
private val LIVE_STATION_IDS = setOf(
    "ra.978194965",   // Apple Music 1
    "ra.1498155548",  // Apple Music Hits
    "ra.1498157166",  // Apple Music Country
    "ra.1740613864",  // Apple Música Uno
    "ra.1740614260",  // Apple Music Chill
    "ra.1740613859",  // Apple Music Club
    "ra.1534941676",  // Apple Music TV (video)
)

data class PlayerState(
    val currentSong:      Song?           = null,
    val song:             Song?           = null,
    val isPlaying:        Boolean         = false,
    val progressMs:       Long            = 0L,
    val queue:            List<Song>      = emptyList(),
    val queueIndex:       Int             = 0,
    val lyrics:           List<LyricLine> = emptyList(),
    /** True once a lyrics fetch for the current song has finished (empty or not) — gates the
     *  "No Lyrics Found" message so it shows only AFTER fetching, never while still loading. */
    val lyricsLoaded:     Boolean         = false,
    /** Songwriter credits for the current song, shown as trailing text under the lyrics. Empty = none. */
    val lyricsCredits:    List<String>    = emptyList(),
    /** Spicy footer extras for the v2 renderer: source origin + community maker/uploader. */
    val lyricsOrigin:     String?         = null,
    val lyricsMaker:      com.applemusicktv.data.network.LyricsCreditDto? = null,
    val lyricsUploader:   com.applemusicktv.data.network.LyricsCreditDto? = null,
    /** Translated text per lyric line, aligned by index to [lyrics]. Empty = not translated. */
    val lyricsTranslation: List<String>   = emptyList(),
    /** Translated background-vocal text per lyric line (aligned to [lyrics]; "" where no bg vocal). */
    val lyricsTranslationBg: List<String> = emptyList(),
    val translateLyrics:  Boolean         = false,
    /** Target language code for lyric translation (ISO 639-1, e.g. "en", "es", "ja"). */
    val translateLang:    String          = "en",
    /** Scope: when true, only gloss non-Latin-script lines (JP/CN/KR/…), skipping Latin-script lines
     *  (Spanish/French/English/…). A line already in the target language is skipped either way. */
    val translateNonLatinOnly: Boolean    = false,
    /** The downloadable Japanese (Kuromoji) pronunciation pack is currently downloading. */
    val jaPackDownloading: Boolean        = false,
    /** Show the lyrics credits footer (Provided by / Written by / Made by / Uploaded by). */
    val showLyricsCredits: Boolean        = true,
    /** Show on-device pronunciation (romaji / pinyin / …) under non-Latin lyrics (v2 renderer). */
    val lyricsRomanize:   Boolean         = false,
    /** Unsynced (no-timing) lyrics glide top→bottom at the song's pace. */
    val autoScrollUnsynced: Boolean       = true,
    /** Smooth Scrolling: a spring glides the lyrics; OFF snaps line-to-line. Default on. */
    val smoothLyricScroll: Boolean        = true,
    /** Early Scroll: begin moving to the next line this many ms before it goes active (0 = off). */
    val earlyScrollMs:    Int             = 0,
    /** Seek Fade-in Compensation: a lyric tap seeks ~300ms early so the player's fade-in doesn't eat the line. */
    val seekFadeComp:     Boolean         = false,
    val isFullStream:     Boolean         = false,
    val motionUrl:        String?         = null,
    /** Tall (portrait / lock-screen) animated-artwork variant, used in portrait cover stages. */
    val motionUrlTall:    String?         = null,
    /** A/V-sync EXTRA the user dials on top of everything. 0 normally; the only value shown in the UI. */
    val lyricsOffsetMs:   Long            = 0L,
    /** Automatic A/V sync: add the Bluetooth delta when a BT output is live. */
    val avSyncAuto:       Boolean         = true,
    /** A BT output is currently active. */
    val avOnBluetooth:    Boolean         = false,
    /** Total delay applied to the LYRIC clock: hidden 200 ms baseline (+ BT delta) + extra. */
    val avLyricsMs:       Long            = LYRICS_BASELINE_MS,
    /** Human label for the current audio output. */
    val avOutputLabel:    String          = "HDMI / TV",
    val isShuffled:       Boolean         = false,
    val originalQueue:    List<Song>      = emptyList(),
    val repeatMode:       RepeatMode      = RepeatMode.Off,
    val sleepTimerEndsAt: Long?           = null,
    val sleepAfterSong:   Boolean         = false,
    val mutExpired:       Boolean         = false,
    val beatIntensity:    Float           = 1.0f,
    val userQueue:        List<Song>      = emptyList(),
    val crossfadeEnabled: Boolean         = true,
    /** AutoMix: beat-matched, equal-power crossfade. Default OFF — see [com.applemusicktv.data.AutoMixPreferences]. */
    val autoMixEnabled:  Boolean          = false,
    val autoMixPoint:    com.applemusicktv.data.AutoMixPoint = com.applemusicktv.data.AutoMixPoint.END,
    val autoMixMaxStretch: Float          = 0.08f,
    val autoMixTempoLock:  Boolean        = true,
    val autoMixTransitionMs: Long         = 10_000L,
    /** Autoplay (∞): when the queue runs out, keep playing with related recommendations. Default ON (Apple). */
    val autoplayEnabled: Boolean          = true,
    val prefetchEnabled: Boolean          = true,
    /** A crossfade is underway (fade loop running, before the display flips). The lyrics panel uses
     *  this to fade the OUTGOING song's lyrics out the instant the crossfade starts, instead of
     *  leaving them scrolling until the midpoint display flip. */
    val crossfadeActive:  Boolean         = false,
    /** Idle minutes before the ambient screensaver; 0 = off. */
    val screensaverTimeoutMin: Int        = 10,
    /** What's drawn behind the Now Playing card. */
    val nowPlayingBackground: NowPlayingBackground = NowPlayingBackground.DYNAMIC,
    /**
     * When true, the beat blobs keep running once the screensaver kicks in. Off by default: the
     * screensaver drops to plain black so the extra motion doesn't linger overnight.
     */
    val screensaverKeepBackground: Boolean = false,
    /** Show the clock and the queue/lyrics panel hint on Now Playing. Off = a cleaner, art-only view. */
    val showNowPlayingInfo: Boolean = true,
    /** Lock-screen / notification-shade media controls ("live activity"). Default ON. */
    val mediaNotification: Boolean = true,
    /** Animated album art. A whole second video decoder — default OFF: it's the biggest per-session
     *  footprint on this Fire TV and the source of the surface errors. Opt in if the device can take it. */
    val motionArtworkEnabled: Boolean = false,
    val rumbleEnabled: Boolean = false,
    /** Haptic intensity, percent (0..200). 100 = the tuned default. */
    val hapticStrength: Int = 100,
    /** What the rumble tracks: "beat" (steady pulse per onset) or "drums" (sharper, kick-weighted). */
    val hapticFollow: String = "beat",
    /** Projector orb drift speed: 0.6 slow · 1.0 normal · 1.6 fast. */
    val orbSpeed: Float = 1.0f,
    /** Lyrics font scale: 0.85 small · 1.0 normal · 1.2 large. */
    val lyricsScale: Float = 1.0f,
    /** Rounded (true) vs square (false) album-art corners. */
    val artworkRounded: Boolean = true,
    /** Accessibility: freeze/minimise background motion. */
    val reduceMotion: Boolean = false,
    val singEnabled:  Boolean = false,
    /** Sing attenuation strength: 0.6 Light · 0.85 Medium · 1.0 Strong (mirrors the processor's static mix). */
    val singMix:      Float   = 0.85f,
    /** Lyric-gated Sing: only dim vocals while a timed lyric line is being sung (instrumentals left intact). */
    val singLyricGated: Boolean = false,
    /** Low Power Mode: cheaper background rendering (also forces motion art off). */
    val lowPowerMode: Boolean = false,
    val quitOnExit: Boolean = false,
    /** Lyrics-source override for the CURRENT song (#11 picker): "" = Auto, else spicy|apple|lrclib. */
    val lyricsSource: String = "",
    /** Source that actually produced the current lyrics (spicy|apple|lrclib|…), for Get Info. */
    val lyricsActualSource: String = "",
    /** Volume leveling (loudness AGC) on the audio path. */
    val volumeLeveling: Boolean = false,
    val loudnessCap: Boolean = false,
    /** Decrypt/buffer in flight — a cold track takes 15-20s, so the UI must say so. */
    val isLoading:        Boolean         = false,
    /** True while the current track is playing via on-device Widevine. */
    val standaloneActive: Boolean         = false,
    /** Codec actually decoded for the current track (from the audio
     *  track format): "Atmos" / "Dolby" / "Hi-Res" / "Lossless" / "". */
    val servedCodec: String               = "",
    /** Live radio: continuous DRM stream. Drives the LIVE badge, hides Up Next, disables skip. */
    val isLiveRadio: Boolean              = false,
    /** Station cover, shown on the Now Playing art when a live station is paused. */
    val radioStationArt: String?          = null,
    /** Keep audio playing when the app goes to the background / home is pressed. */
    val backgroundPlayEnabled: Boolean    = true,
    /** True while the activity is in Picture-in-Picture (renders the minimal PiP view). */
    val isInPip:          Boolean         = false,
)

/** Hidden LYRICS baseline: the Fire TV shows the lyric line ~200 ms before you hear the word even over
 *  HDMI, so the lyric clock is always shifted by this. Internal — never surfaced in the UI, so the
 *  menu's "extra" reads 0 normally. The BEAT does NOT get this baseline (it's already aligned on HDMI). */
private const val LYRICS_BASELINE_MS = 200L
/** Added to BOTH the beat and the lyrics when a Bluetooth output is live (Automatic mode). Bluetooth
 *  delays the actual sound by roughly this much; an estimate, since Android exposes no exact figure. */
private const val BT_DELTA_MS = 350L

/** Target languages offered for lyric translation (ISO 639-1 code → display name). */
val TRANSLATE_LANGS: List<Pair<String, String>> = listOf(
    "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German",
    "it" to "Italian", "pt" to "Portuguese", "nl" to "Dutch", "ru" to "Russian",
    "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese", "hi" to "Hindi",
    "ar" to "Arabic", "tr" to "Turkish", "pl" to "Polish", "sv" to "Swedish",
)

@HiltViewModel
class PlayerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: MusicRepository,
    private val moshi: Moshi,
    private val mutPrefs: com.applemusicktv.data.MutPreferences,
    private val serverPrefs: ServerPreferences,
    private val appleClient: AppleDirectClient,
    private val lyricsOffsetPrefs: LyricsOffsetPreferences,
    private val crossfadePrefs: com.applemusicktv.data.CrossfadePreferences,
    private val autoMixPrefs: com.applemusicktv.data.AutoMixPreferences,
    private val onboardingPrefs: com.applemusicktv.data.OnboardingPreferences,
    private val standalonePrefs: com.applemusicktv.data.StandalonePreferences,
    private val playReportingPrefs: com.applemusicktv.data.PlayReportingPreferences,
    private val cachePrefs: com.applemusicktv.data.CachePreferences,
    private val motionQualityPrefs: com.applemusicktv.data.MotionQualityPreferences,
    val webServer: InAppWebServer,
    private val guestPrefs: com.applemusicktv.data.GuestQueuePreferences,
    val beatAnalyzer: BeatAnalyzer,
    private val nativeHiroProvider: com.applemusicktv.data.NativeHiroProvider,
    private val profilePrefs: com.applemusicktv.data.ProfilePreferences,
) : ViewModel() {

    // mDNS auto-discovery of the PC proxy when the server goes unreachable (built from context).
    private val serverDiscovery = com.applemusicktv.data.ServerDiscovery(context)

    // Controller rumble to the bass. Collects the beat-energy bus and taps a connected gamepad's
    // motor on each onset; a TV remote has no motor so it's a silent no-op (auto-detect).
    private val rumble = com.applemusicktv.media.RumbleController(context)
    init {
        viewModelScope.launch {
            // Seed the controller with persisted strength/follow before any onset fires (runs after
            // construction, so `prefs` is initialized).
            rumble.strength = prefs.getInt("haptic_strength", 100) / 100f
            rumble.follow = prefs.getString("haptic_follow", "beat") ?: "beat"
            beatAnalyzer.energy.collect { e ->
                if (_state.value.rumbleEnabled && _state.value.isPlaying) rumble.onEnergy(e)
            }
        }
    }

    // Guest Queue (S6): the :8080 /guest* routes call back into the EXISTING queue functions.
    // Permission level + rotating token are enforced server-side in InAppWebServer before any of
    // these fire. Transport goes through viewModelScope (Main) — togglePlayPause touches ExoPlayer.
    init {
        webServer.guestAddToQueue = { addToQueue(it) }
        webServer.guestPlayNext = { playNext(it) }
        webServer.guestMoveUserQueue = { from, to -> moveUserQueueItem(from, to) }
        webServer.guestTogglePlayPause = { viewModelScope.launch { togglePlayPause() } }
        webServer.guestPlayUserQueue = { playFromUserQueue(it) }
        webServer.guestJumpMainQueue = { playMainQueueAt(it) }
        webServer.guestStateProvider = {
            val s = _state.value
            InAppWebServer.GuestSnapshot(
                nowTitle = s.currentSong?.title,
                nowArtist = s.currentSong?.artistName,
                nowArtworkUrl = s.currentSong?.artworkUrl(200),
                isPlaying = s.isPlaying,
                queue = s.userQueue,
                // The TV's own upcoming queue (tracks after the current one), shown read-only on the
                // guest page under "Queue".
                mainQueue = s.queue.drop(s.queueIndex + 1).take(60),
            )
        }
    }

    /** Guest Queue dialog (Settings / NP menu) reads level+token from here. */
    val guestQueuePrefs: com.applemusicktv.data.GuestQueuePreferences get() = guestPrefs
    fun guestServerUrl(): String = webServer.serverUrl()

    /** Settings toggle AND controller R3 both land here. */
    fun toggleRumble() {
        val next = !_state.value.rumbleEnabled
        prefs.edit { putBoolean("rumble_bass", next) }
        _state.update { it.copy(rumbleEnabled = next) }
        if (!next) rumble.stop()
        toast(if (next) {
            when {
                rumble.hasGamepadRumble() -> "Haptics on"
                rumble.hasAnyMotor() -> "Haptics on (using device vibration)"
                // Controller present but the OS exposes no motor (PS pad on Android 11), and no device
                // vibrator — so nothing will actually buzz here. Say so instead of promising vibration.
                else -> "Haptics on — but no vibration motor found on this device/controller"
            }
        } else "Haptics off")
    }

    /** Haptic strength 0..200% (slider/stepper in Settings). */
    fun setHapticStrength(pct: Int) {
        val v = pct.coerceIn(0, 200)
        prefs.edit { putInt("haptic_strength", v) }
        rumble.strength = v / 100f
        _state.update { it.copy(hapticStrength = v) }
    }

    /** What the rumble tracks: "beat" or "drums". */
    fun setHapticFollow(mode: String) {
        prefs.edit { putString("haptic_follow", mode) }
        rumble.follow = mode
        _state.update { it.copy(hapticFollow = mode) }
    }

    /** Fire one test pulse ("kick"/"snare"/"note"/"drop") at the current strength. */
    fun testHaptic(kind: String) = rumble.test(kind)

    private fun hasMUT() = mutPrefs.hasMUT()
    private fun isStandalone() = !serverPrefs.hasPcServer()

    /** Resolve a card's animated-artwork loop lazily (on focus). Null = stay static.
     *  Honors the "Motion artwork" setting so cards don't spin up video decoders when it's off. */
    suspend fun cardMotion(album: Album): String? =
        if (!_state.value.motionArtworkEnabled) null else repo.cardMotion(album.id, album.type)


    private val prefs: SharedPreferences =
        context.getSharedPreferences("player_state", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    // Integrated queue: the queue may hold music videos. When the current item is a video,
    // the audio engine idles and this emits the video so the UI hands it to the video player.
    // Null means the current item is a normal song (any active video should be dismissed).
    // autoOpen=true only when the user EXPLICITLY picked the video (tapped it in a list) — that
    // jumps to Now Playing. Auto-advance / skip keep it false so the video plays without yanking
    // the user off whatever page they're browsing; they just see it when they visit Now Playing.
    data class VideoRequest(val song: Song, val autoOpen: Boolean, val startPaused: Boolean = false)
    private val _videoRequest = MutableStateFlow<VideoRequest?>(null)
    val videoRequest: StateFlow<VideoRequest?> = _videoRequest
    fun clearVideoRequest() { _videoRequest.value = null }

    /**
     * One-off user-facing messages. extraBufferCapacity so an emit from the polling
     * thread never suspends, and replay=0 so a message doesn't re-fire on rotation.
     */
    private val _toasts = MutableSharedFlow<String>(replay = 0, extraBufferCapacity = 4)
    val toasts: SharedFlow<String> = _toasts
    fun toast(msg: String) { _toasts.tryEmit(msg) }

    init {
        viewModelScope.launch { runCatching { repo.refreshProfiles() } }
        enforceMediaCacheLimits()
    }

    private var lastErrorKey: String? = null
    private var hasPlayedSomething = false
    var nowPlayingVisible = false
    private var mediaSession: androidx.media3.session.MediaSession? = null
    private var lyricsJob: kotlinx.coroutines.Job? = null
    // Small cache of already-fetched lyrics, keyed by song id. Lets a track change show its lyrics
    // instantly (from the N+1 prefetch) instead of blanking to empty and re-fetching — which, in
    // full-screen lyrics, flashed the view back to the player for a beat.
    private val lyricsCache = java.util.concurrent.ConcurrentHashMap<String, List<LyricLine>>()
    /** N+1 motion-art URL resolve, warmed in [prefetchSong] — the motion fetch itself has a
     *  cold-start retry loop (below) that costs a real network round-trip before the video even
     *  starts loading; resolving the URL ahead of time (not the video bytes themselves, those
     *  stay in MotionCover's own path) removes that round-trip from the critical path on the
     *  song that's actually about to play. Square/tall pair, same shape [repo.getMotion] returns. */
    private val motionUrlCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String?, String?>>()
    /** Last fetch's `source` per song: "none" = all 3 sources confirmed-missed; null = failed fetch. */
    private val lyricsSourceCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val creditsCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    // Spicy footer extras (origin, maker, uploader) per song id, for the v2 renderer footer.
    private val footerCache = java.util.concurrent.ConcurrentHashMap<String, com.applemusicktv.data.network.LyricsResult>()
    private var motionJob: kotlinx.coroutines.Job? = null
    private var fadeJob: kotlinx.coroutines.Job? = null
    private var crossfadeInProgress = false
    /** Commits the display to the incoming track (the fade's local flipDisplay). Set while a
     *  crossfade runs so a mid-mix skip can snap to the incoming song with no "song 1" flash. */
    @Volatile private var crossfadeCommitFlip: (() -> Unit)? = null
    /** The OUTGOING song during a crossfade — so prev() mid-mix returns to it instead of leaving
     *  the flipped incoming (song 2) on screen. */
    @Volatile private var crossfadeOutgoingSong: Song? = null
    /** The OUTGOING deck's vocal processor during a crossfade. After the midpoint promotion
     *  mainVocal points at the INCOMING deck, so prev() mid-mix needs this handle to un-duck
     *  the song it returns to. */
    @Volatile private var crossfadeOutVocal: com.applemusicktv.media.VocalAttenuationProcessor? = null
    /** Mirrors [crossfadePrefs] — read on the polling thread, so keep it a plain field. */
    @Volatile private var crossfadeDurationMs = com.applemusicktv.data.CrossfadePreferences.DEFAULT_MS
    /** Mirrors [autoMixPrefs] — read on the polling thread. */
    @Volatile private var autoMixEnabled = false
    @Volatile private var prefetchEnabledMirror = prefs.getBoolean("prefetch_enabled", true)
    @Volatile private var autoMixPoint = com.applemusicktv.data.AutoMixPoint.END
    @Volatile private var autoMixMaxStretch = 0.08f
    @Volatile private var autoMixTempoLock = true
    @Volatile private var autoMixTransitionMs = AUTOMIX_FADE_MS
    /** Set by requestAutoMixNow() → pollProgress opens the fire window on its next tick. */
    @Volatile private var forceMixNow = false
    @Volatile private var lastSkipPressMs = 0L
    /** Remembers the song id whose dynamic mix point already fired, so it fires once per track. */
    private var dynamicFiredSongId: String? = null
    /** Outgoing lyric-line end (ms) we last logged a vocal-defer for, so the poll loop logs once per line. */
    private var vocalDeferLoggedLineEndMs: Long = -1L
    private var songEnergyPeak = 0f
    /** The incoming player a tempo-lock speed was applied to; [restoreAutoMixSpeed] glides it back to 1×. */
    @Volatile private var amSpeedPlayer: ExoPlayer? = null
    /** True when the tempo lock was applied as a resample (pitch=speed, ≤1% only). */
    @Volatile private var amResample = false
    private var crossfadeExo: ExoPlayer? = null
    private var cfExoErrListener: Player.Listener? = null  // stored so STATE_ENDED snap can remove it
    private var preloadedForSongId: String? = null
    private var crossfadeSkipSongId: String? = null
    /** Transient-abort accounting for the current outgoing→incoming pair (see noteCrossfadeAbort):
     *  a cfExo error / pre-wait timeout used to poison the pair for the rest of the outgoing song,
     *  so ONE transient failure (cold decrypt > pre-wait budget, proxy/license blip) silently
     *  turned every such mix into a hard cut. Now poisoned only after [CROSSFADE_ABORT_CAP] aborts. */
    private var crossfadeAbortPair: String? = null
    private var crossfadeAbortCount = 0
    private var crossfadeLastAbortMs = 0L
    /** After the AutoMix/standalone deck aborts at cap for a pair, ONE plain-crossfade attempt
     *  (proxy deck, no tempo-lock) is armed for that pair — revert-and-continue with the outgoing
     *  song + its lyrics, retry later as a simple crossfade, and only hard-cut if that also fails.
     *  Cleared on any fresh selection (playQueueItem) so the next transition retries AutoMix. */
    private var crossfadePlainFallbackPair: String? = null
    private var crossfadePlainAttempted = false
    /** Song whose crossfade-window decision has already been logged (see pollProgress). */
    private var cfWindowLoggedForSongId: String? = null
    private var amSkipLoggedForSongId: String? = null
    /** When the user last pressed skip/next/prev. The Now Playing screen uses this to NOT re-park
     *  focus on the play button for a user-driven track change (only a natural auto-advance parks). */
    @Volatile var lastManualNavMs: Long = 0L
        private set

    /** Title of the song whose standalone attempt already failed — retry proxy once, then give up. */
    private var standaloneFailedSongId: String? = null
    /** Title of the song whose PROXY attempt failed to connect — fall back on-device once, then give up. */
    private var proxyFailedSongId: String? = null
    /** True while the sleep timer's final-5s volume ramp is active (so a cancel can restore volume). */
    private var sleepFadeActive = false
    /** Library song id whose catalog (not-in-library) on-device retry already ran — try once. */
    private var catalogRetriedSongId: String? = null
    /** Songs Apple 404s on (pulled from the catalogue). Skipped without a retry. */
    private val unavailableSongIds = mutableSetOf<String>()
    /** Avoids re-logging the audio format on every READY (seeks re-enter it). */
    private var lastFormatLoggedFor: String? = null
    /** Rebuffers seen on the current song, and which song they belong to. */
    private var stutterSongId: String? = null
    private var stutterCount = 0
    /** Songs whose standalone encode stutters — permanently routed via the proxy. */
    private val proxyOnlySongIds = mutableSetOf<String>()
    private var standaloneFailures = 0
    /** Song ids with a native-lossless acquire in flight (prefetch dedupe). */
    // In-flight native acquires by song id — awaitable so "load highest quality first"
    // can give the file a short window to land before the track starts in AAC.
    private val nativeInFlightDeferreds = mutableMapOf<String, kotlinx.coroutines.Deferred<Boolean>>()
    // Does this device have an ALAC decoder? No Fire TV ships a MediaCodec one, so this used to
    // be a dead end (the bundled libffmpegJNI.so was AAC-only — FfmpegLibrary.isAvailable()==true
    // just means the .so loaded, NOT that the alac decoder was compiled into it, which is why a
    // prior attempt saw ALAC files end instantly). Rebuilt that .so with --enable-decoder=alac
    // (2026-12-21) — FfmpegLibrary.supportsFormat() is the real check: it calls into the native
    // lib and asks whether THIS decoder is actually linked, not just whether the library loaded.
    private val alacSupported: Boolean by lazy {
        val mediaCodecAlac = runCatching {
            android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals("audio/alac", ignoreCase = true) }
            }
        }.getOrDefault(false)
        val ffmpegAvailable = runCatching { androidx.media3.decoder.ffmpeg.FfmpegLibrary.isAvailable() }.getOrDefault(false)
        val ffmpegAlac = runCatching {
            androidx.media3.decoder.ffmpeg.FfmpegLibrary.supportsFormat(androidx.media3.common.MimeTypes.AUDIO_ALAC)
        }.getOrDefault(false)
        val supported = mediaCodecAlac || ffmpegAlac
        webServer.addLog(
            "CODEC",
            "alacSupported=$supported (mediacodec=$mediaCodecAlac ffmpegAvailable=$ffmpegAvailable ffmpegAlacDecoder=$ffmpegAlac)",
        )
        supported
    }
    // Enforce the USER's media-cache cap (Dev → Storage, CachePreferences) — the single
    // setting governs clear_*.mp4, standalone_*.m3u8, MV cache AND lossless2/. Called after
    // acquires/decrypts and at boot; lowering the cap in settings trims immediately too.
    private fun enforceMediaCacheLimits() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val cap = cachePrefs.getCap()
                com.applemusicktv.util.MediaCacheManager.trim(context, cap)
                val nowBytes = com.applemusicktv.util.MediaCacheManager.currentBytes(context)
                webServer.addLog(
                    "CACHE",
                    "media cache enforced: cap=${cap / (1024 * 1024)}MB now=${nowBytes / (1024 * 1024)}MB",
                )
            }
        }
    }
    // MUT/library song ids (i.…/l.…) → numeric adamId, resolved once per song: subPlaybackDispatch
    // only answers for numeric adamIds, so i.-id tracks silently fell back to AAC without this.
    private val adamIdCache = mutableMapOf<String, String>()
    // Recent native-acquire failures by song id (1h cooldown): a device whose dispatch
    // always comes back empty shouldn't re-dispatch (and best-first-wait) on every attempt.
    private val acquireFailures = mutableMapOf<String, Long>()
    /** Pending N+1 prefetch, cancelled whenever a new song starts loading. */
    private var prefetchJob: kotlinx.coroutines.Job? = null
    /** Bumped on every playQueueItem — a slow async standalone build checks it before
     *  starting playback so rapidly-skipped songs don't each play for a moment. */
    private var playGen = 0

    // True while the on-device (Widevine) path is driving playback, so the
    // error handler doesn't bounce back to the proxy in a loop.
    private var usingStandalone: Boolean = false

    /** Held so onCleared can unregister it — AudioManager outlives this ViewModel. */
    private var audioDeviceCallback: AudioDeviceCallback? = null



    /**
     * The stock c2.android.aac.decoder glitches on some HE-AAC (SBR) encodes at
     * segment boundaries (Love Me Again, Bonetrousle). The device also ships the
     * older OMX.google.aac.decoder — a different implementation — so prefer it for
     * AAC and see if it handles the boundaries cleanly. Both are software, so both
     * work on the Widevine (L3) secure path.
     */
    @OptIn(UnstableApi::class)
    private val aacPreferOmxSelector =
        androidx.media3.exoplayer.mediacodec.MediaCodecSelector { mimeType, secure, tunneling ->
            val infos = androidx.media3.exoplayer.mediacodec.MediaCodecUtil
                .getDecoderInfos(mimeType, secure, tunneling)
            if (mimeType == androidx.media3.common.MimeTypes.AUDIO_AAC) {
                webServer.addLog("CODEC", "aac decoders (secure=$secure): ${infos.joinToString { it.name }}")
                infos.sortedByDescending { it.name.startsWith("OMX.google.aac") }
            } else infos
        }

    @OptIn(UnstableApi::class)
    private fun buildExoPlayer(): ExoPlayer = run {
        // The proxy holds the HTTP connection open for a few seconds while it
        // decrypts (no bytes until mp4decrypt finishes), so give ExoPlayer
        // generous connect/read timeouts — otherwise the first play of a fresh
        // (uncached) song times out and silently fails, which looks like "some
        // songs don't play."
        val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(60_000)
            .setReadTimeoutMs(60_000)
            .setAllowCrossProtocolRedirects(true)
        val dataSourceFactory =
            androidx.media3.datasource.DefaultDataSource.Factory(context, httpFactory)
        val extractorsFactory = androidx.media3.extractor.DefaultExtractorsFactory()
            .setMp4ExtractorFlags(androidx.media3.extractor.mp4.Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)

        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                50_000,  // min buffer — standalone streams live from Apple's CDN, and
                         // a WAN dip underruns long before a 15s floor notices
                180_000, // max buffer: hoard as much of the track as we can
                2_500,   // buffer to start after initial load
                5_000,   // buffer to restart after rebuffer
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            // Byte cap, not just seconds. The default is sized for video and starves a
            // 320kbps audio stream well before the duration targets are reached, which
            // is what left otherside sitting at 35% buffered and skipping.
            .setTargetBufferBytes(32 * 1024 * 1024)
            .build()

        ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setRenderersFactory(
                BeatAwareRenderersFactory(context, beatAnalyzer.newProcessor().also { p ->
                    mainProc = p; beatAnalyzer.activate(p)
                }, com.applemusicktv.media.GapConcealProcessor(), bypassProcessors = standalonePrefs.atmosPassthrough())
                    .also { mainVocal = it.vocal; mainGain = it.gainProcessor }
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                    .setEnableDecoderFallback(true)
                    .setMediaCodecSelector(aacPreferOmxSelector)
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(), false, // don't yield to Fire TV Alexa audio focus steals
            )
            .setHandleAudioBecomingNoisy(false)
            .build().also { it.repeatMode = Player.REPEAT_MODE_OFF }
    }

    /** Processor feeding the beat bus for [player]; [cfProc] for the crossfade player. */
    private var mainProc: com.applemusicktv.media.BeatProcessor? = null
    private var cfProc: com.applemusicktv.media.BeatProcessor? = null

    /** Vocal attenuators for [player] / crossfade player — AutoMix ducks the OUTGOING one's vocals. */
    private var mainVocal: com.applemusicktv.media.VocalAttenuationProcessor? = null
    private var cfVocal: com.applemusicktv.media.VocalAttenuationProcessor? = null

    /** Volume-leveling processors per deck — each measures/applies under its OWN track key. */
    private var mainGain: com.applemusicktv.media.GainProcessor? = null
    private var cfGain: com.applemusicktv.media.GainProcessor? = null

    /** Hand the beat bus over to the crossfade player once it becomes the one we hear. */
    private fun promoteCrossfadeBeat() {
        cfProc?.let { beatAnalyzer.activate(it); mainProc = it }
        cfProc = null
        // The incoming track is now the main one: commit ITS per-track Sing gate to the global
        // flag (the STATE_ENDED snap path promotes without a display flip, so this is the one
        // place that must do it), carry its (un-ducked) vocal processor over clean.
        mainVocal = cfVocal.also { it?.duckOverride = 0f }
        cfVocal = null
        mainVocal?.let { com.applemusicktv.media.VocalAttenuationProcessor.allowed = it.trackAllowed }
        mainGain = cfGain; cfGain = null
    }

    /** Crossfade-only player. Own BeatProcessor so it can drive the visuals after the swap. */
    @OptIn(UnstableApi::class)
    private fun buildCrossfadeExo(): ExoPlayer {
        val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(60_000).setReadTimeoutMs(60_000)
            .setAllowCrossProtocolRedirects(true)
        val dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(context, httpFactory)
        val extractorsFactory = androidx.media3.extractor.DefaultExtractorsFactory()
            .setMp4ExtractorFlags(androidx.media3.extractor.mp4.Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 1_500, 3_000)
            .setPrioritizeTimeOverSizeThresholds(true).build()
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory))
            .setLoadControl(loadControl)
            .setRenderersFactory(
                BeatAwareRenderersFactory(context, beatAnalyzer.newProcessor().also { cfProc = it }, com.applemusicktv.media.GapConcealProcessor(), bypassProcessors = standalonePrefs.atmosPassthrough())
                    .also { cfVocal = it.vocal; cfGain = it.gainProcessor }
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                    .setEnableDecoderFallback(true)
                    .setMediaCodecSelector(aacPreferOmxSelector)
            )
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .setHandleAudioBecomingNoisy(false)
            .build().also { it.repeatMode = Player.REPEAT_MODE_OFF }
    }

    /**
     * MediaCodec-only player for LIVE radio. Radio decodes Widevine-**secure** (L1) AAC inside
     * ExoPlayer; the bundled FFmpeg software renderer can't read secure buffers (it throws
     * `FfmpegAudioRenderer error … NO_UNSUPPORTED_DRM`). So this player uses
     * EXTENSION_RENDERER_MODE_OFF — MediaCodec handles the secure path. The main [player] keeps
     * PREFER because standalone songs need FFmpeg for HE-AAC; radio is always plain AAC-LC.
     */
    @OptIn(UnstableApi::class)
    private fun buildRadioExoPlayer(): ExoPlayer {
        val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(60_000).setReadTimeoutMs(60_000)
            .setAllowCrossProtocolRedirects(true)
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 2_500, 5_000)
            .setPrioritizeTimeOverSizeThresholds(true).build()
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(context, httpFactory)))
            .setLoadControl(loadControl)
            .setRenderersFactory(
                BeatAwareRenderersFactory(context, beatAnalyzer.newProcessor().also { p ->
                    mainProc = p; beatAnalyzer.activate(p)
                }, com.applemusicktv.media.GapConcealProcessor())
                    .also { mainVocal = it.vocal; mainGain = it.gainProcessor }
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
                    .setEnableDecoderFallback(true)
            )
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .setHandleAudioBecomingNoisy(false)
            .build().also { it.repeatMode = Player.REPEAT_MODE_OFF }
    }

    /** True while [player] is the MediaCodec-only radio instance. */
    private var radioActive = false
    /** Bounded re-prepare attempts after a live-radio decoder/network drop; reset when it recovers. */
    private var radioRecoveries = 0
    private var lastMemWarn = 0L
    /** The station's own cover (Apple Music 1 logo, etc.) — shown when paused, since a paused
     *  stream has no "current track". Kept across the metadata track-art swaps. */
    private var radioStationArt: String? = null
    /** The live station's own `ra.…` id, kept because onRadioMetadata mutates currentSong.id to the
     *  playing track — without this, saveState persists the track and a cold reopen shows it, not radio. */
    private var radioStationId: String? = null

    /** Warn (throttled) when the device is under memory pressure — the Fire TV reclaims the media
     *  codec when RAM runs low, which is what drops live radio. Thermal isn't readable without
     *  privilege, but memory pressure tracks it closely here. */
    private fun maybeWarnMemory() {
        val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val now = System.currentTimeMillis()
        if ((mi.lowMemory || mi.availMem < mi.threshold * 2) && now - lastMemWarn > 60_000L) {
            lastMemWarn = now
            toast("High memory usage on this device — playback may stutter")
        }
    }

    /** Swap the shared [player] for a fresh instance built by [factory], carrying over the listener
     *  and MediaSession. Mirrors the crossfade snap swap. */
    @OptIn(UnstableApi::class)
    private fun swapPlayer(factory: () -> ExoPlayer) {
        val oldP = player
        try { oldP.removeListener(playerListener); oldP.stop(); oldP.release() } catch (_: Exception) {}
        player = factory().also { it.addListener(playerListener) }
        mediaSession?.release(); mediaSession = buildMediaSession(player)
    }

    /** Leaving radio → restore the FFmpeg-preferring player the rest of playback expects. */
    @OptIn(UnstableApi::class)
    private fun ensureMainPlayer() {
        if (!radioActive) return
        radioActive = false
        radioRecoveries = 0
        radioStationId = null
        _state.update { it.copy(isLiveRadio = false) }
        swapPlayer { buildExoPlayer() }
    }

    @OptIn(UnstableApi::class)
    var player: ExoPlayer = buildExoPlayer()
        private set

    init {
        // Offset can also be changed from the phone web server — follow it live.
        viewModelScope.launch {
            lyricsOffsetPrefs.offsetMs.collect { ms ->
                _state.update { it.copy(lyricsOffsetMs = ms) }
                updateOutputLatency()
            }
        }
        // Same for crossfade length. Takes effect at the next song boundary — an
        // in-flight fade keeps the length it started with.
        viewModelScope.launch {
            crossfadePrefs.durationMs.collect { crossfadeDurationMs = it }
        }
        viewModelScope.launch {
            autoMixPrefs.enabled.collect { on ->
                autoMixEnabled = on
                _state.update { it.copy(autoMixEnabled = on) }
            }
        }
        viewModelScope.launch {
            autoMixPrefs.point.collect { p ->
                autoMixPoint = p
                _state.update { it.copy(autoMixPoint = p) }
            }
        }
        viewModelScope.launch {
            autoMixPrefs.maxStretch.collect { v -> autoMixMaxStretch = v; _state.update { it.copy(autoMixMaxStretch = v) } }
        }
        viewModelScope.launch {
            autoMixPrefs.tempoLock.collect { v -> autoMixTempoLock = v; _state.update { it.copy(autoMixTempoLock = v) } }
        }
        viewModelScope.launch {
            autoMixPrefs.transitionMs.collect { v -> autoMixTransitionMs = v; _state.update { it.copy(autoMixTransitionMs = v) } }
        }
    }

    fun toggleAutoMix() {
        val next = !autoMixEnabled
        logAction("toggleAutoMix → $next")
        autoMixPrefs.setEnabled(next)   // StateFlow collector mirrors it into the field + state
    }

    fun setAutoMixPoint(p: com.applemusicktv.data.AutoMixPoint) {
        logAction("autoMixPoint → ${p.label}")
        autoMixPrefs.setPoint(p)
    }

    /** Basic view: cycle END ↔ DYNAMIC. */
    fun cycleAutoMixPoint() {
        val cur = com.applemusicktv.data.AutoMixPoint.basic.indexOf(autoMixPoint).coerceAtLeast(0)
        setAutoMixPoint(com.applemusicktv.data.AutoMixPoint.basic[(cur + 1) % com.applemusicktv.data.AutoMixPoint.basic.size])
    }

    /** Advanced view: cycle all four points (End/Dynamic/Later/Half). */
    fun cycleAutoMixPointAll() {
        setAutoMixPoint(com.applemusicktv.data.AutoMixPoint.from((autoMixPoint.id + 1) % 4))
    }

    /** Apple-Music-Sing: centre vocal-band attenuation. Auto-off in Low Power. */
    fun toggleSing() {
        val n = !_state.value.singEnabled
        prefs.edit().putBoolean("sing_enabled", n).apply()
        _state.update { it.copy(singEnabled = n) }
        applySing()
    }
    private fun applySing() {
        com.applemusicktv.media.VocalAttenuationProcessor.enabled = _state.value.singEnabled && !_state.value.lowPowerMode
    }
    /** Separate toggle: gate Sing by the synced-lyric timings so vocals are only dimmed while a line
     *  is actually being sung (instrumentals stay full). No-op when the track has no usable timings. */
    fun toggleSingLyricGated() {
        val n = !_state.value.singLyricGated
        prefs.edit().putBoolean("sing_lyric_gated", n).apply()
        com.applemusicktv.media.VocalAttenuationProcessor.lyricGated = n
        _state.update { it.copy(singLyricGated = n) }
    }

    /** Sing amount 0..1 (NP slider, ~0.1 steps): clamps, sets the processor's static mix,
     *  persists `sing_mix`, updates state so the slider label moves. 0 = untouched, 1 = full
     *  in-band centre cancel. */
    fun setSingMix(v: Float) {
        val next = v.coerceIn(0f, 1f)
        prefs.edit().putFloat("sing_mix", next).apply()
        com.applemusicktv.media.VocalAttenuationProcessor.mix = next
        _state.update { it.copy(singMix = next) }
    }

    fun cycleAutoMixStretch() = autoMixPrefs.cycleMaxStretch()
    fun toggleAutoMixTempoLock() = autoMixPrefs.setTempoLock(!autoMixTempoLock)
    fun cycleAutoMixTransition(up: Boolean = true) = autoMixPrefs.cycleTransitionMs(up)

    /**
     * One-tap "mix now": start a beat-matched transition to the next track immediately, wherever we
     * are in the song. A SECOND tap while that transition is running OVERRIDES it — cancels the fade
     * and hard-cuts straight to the next track. When AutoMix mode is off, the first tap turns it on
     * (so the button is never dead), then mixes.
     */
    fun requestAutoMixNow() {
        if (crossfadeInProgress) {
            logAction("autoMix mix-now: OVERRIDE → hard cut")
            webServer.addLog("AMIX", "mix-now override: hard cut to next")
            hardCutToNext()
            return
        }
        if (!autoMixEnabled) autoMixPrefs.setEnabled(true)
        val s = _state.value
        val hasNext = s.repeatMode != RepeatMode.One &&
            (s.userQueue.isNotEmpty() || s.queue.size > 1)
        if (!hasNext) { logAction("autoMix mix-now: no next track"); return }
        logAction("autoMix mix-now: arming immediate transition")
        webServer.addLog("AMIX", "mix-now armed")
        // Warm the skip target NOW (features + decrypt cache) so the fade fires with API BPM
        // ready and cfExo instant instead of locking late via onset after a cold decrypt.
        val armNext = s.userQueue.firstOrNull()
            ?: s.queue.getOrNull(s.queueIndex + 1)
            ?: s.queue.firstOrNull().takeIf { s.queue.size > 1 }
        if (armNext != null) { prefetchAudioFeatures(armNext); prefetchSong(armNext) }
        forceMixNow = true   // pollProgress opens the crossfade window on its next tick
    }

    /** Cancel any running fade and jump to the next track at once (no overlap). */
    private fun hardCutToNext() {
        forceMixNow = false
        fadeJob?.cancel()
        if (crossfadeInProgress) collapseCrossfade(resumePlaying = false)
        next()
    }

    /** Extra track metadata (copyright / songwriters / label / release / ISRC) for the Get Info sheet. */
    suspend fun songInfo(id: String): com.applemusicktv.data.model.SongInfo? = repo.getSongInfo(id)

    private fun ratingType(id: String): String = when {
        id.startsWith("i.") -> "library-songs"
        id.startsWith("l.") -> "library-albums"
        id.startsWith("p.") -> "library-playlists"
        else -> "songs"
    }

    /** Current rating (1 loved / -1 disliked / 0 none) — for the ⋯ menu highlight. */
    suspend fun getRating(song: com.applemusicktv.data.model.Song): Int =
        repo.getRating(song.id, ratingType(song.id))

    /** Love (1) / Dislike (-1) a song — reports the rating to Apple (tunes recommendations). */
    fun rateSong(song: com.applemusicktv.data.model.Song, value: Int) {
        // A LIBRARY id (i./l./p.) must be rated on the library-* endpoint — Apple 400s a library id
        // sent to the catalog `songs` endpoint, which is why loving a library track silently failed.
        val type = ratingType(song.id)
        logAction("rate ${song.id} type=$type = $value")
        viewModelScope.launch {
            val ok = repo.setRating(song.id, type, value)
            webServer.addLog("RATE", "${song.title} type=$type value=$value ok=$ok")
            toast(when {
                // "need the server" was wrong whenever this ran on the direct/standalone path
                // (useProxy=false) — the request never involved the PC server at all, so a
                // real 404/403 from Apple (see logcat AMRATE for the actual detail) looked like
                // a connectivity complaint instead of the real cause.
                !ok        -> "Couldn't rate \u201c${song.title}\u201d — see logs for why"
                value > 0  -> "Loved “${song.title}”"
                value < 0  -> "Disliked “${song.title}”"
                else       -> "Rating cleared"
            })
        }
    }

    /**
     * Orpheon-style tempo lock: stretch ONLY the incoming track to the outgoing one's tempo, trying
     * half/same/double time and keeping the speed closest to 1×, but only if it lands within
     * [AM_MAX_STRETCH]. Returns the speed to apply to the incoming player, or null for no lock
     * (then it's just an equal-power fade). Both BPMs are already folded into one octave.
     */
    private fun autoMixSpeed(outBpm: Float, inBpm: Float, stretchCap: Float? = null): Float? {
        if (!autoMixTempoLock) return null          // user turned tempo-lock off → equal-power fade only
        if (outBpm <= 1f || inBpm <= 1f) return null
        var best = Float.MAX_VALUE
        for (m in floatArrayOf(0.5f, 1f, 2f)) {
            val s = outBpm / (inBpm * m)
            if (kotlin.math.abs(s - 1f) < kotlin.math.abs(best - 1f)) best = s
        }
        // ±4/8/12% (default 8%); the planner may tighten it when sustained vocals sit in
        // the window (Orpheon's gentle-tempo idea — stretch artefacts show worst on voices).
        val tol = if (stretchCap != null) minOf(autoMixMaxStretch, stretchCap) else autoMixMaxStretch
        return if (best in (1f - tol)..(1f + tol)) best else null
    }

    /**
     * Both-converge tempo lock: instead of stretching ONLY the incoming track, meet in the middle —
     * both songs move half-way to a shared tempo (the geometric mean of the two folded BPMs), so the
     * overlap is beat-matched symmetrically and neither is stretched as hard. Returns
     * (outgoingSpeed, incomingSpeed), each within the stretch cap, or null for no lock. Because each
     * side only moves √ratio, a wider BPM gap can still lock than the single-stretch path allows.
     */
    private fun autoMixSpeedPair(outBpm: Float, inBpm: Float, stretchCap: Float? = null): Pair<Float, Float>? {
        if (!autoMixTempoLock) return null
        if (outBpm <= 1f || inBpm <= 1f) return null
        // Octave of the incoming that sits closest to the outgoing (ratio nearest 1).
        var bestR = Float.MAX_VALUE
        for (m in floatArrayOf(0.5f, 1f, 2f)) {
            val r = outBpm / (inBpm * m)
            if (kotlin.math.abs(r - 1f) < kotlin.math.abs(bestR - 1f)) bestR = r
        }
        val inSpeed = kotlin.math.sqrt(bestR)   // incoming moves toward the midpoint…
        val outSpeed = 1f / inSpeed             // …outgoing moves the other half
        val tol = if (stretchCap != null) minOf(autoMixMaxStretch, stretchCap) else autoMixMaxStretch
        return if (kotlin.math.abs(inSpeed - 1f) <= tol && kotlin.math.abs(outSpeed - 1f) <= tol)
            outSpeed to inSpeed else null
    }

    /**
     * Sung spans (start..end ms) from timed lyrics — the Orpheon `SungSpans` idea
     * reimplemented (docs/orpheon-automix-research.md): a line ends at its last timed
     * word, else the next line's start capped at +7s. Null when too few sung lines to
     * trust (instruments / unsynced lyrics) — callers then fail open (no vocal logic).
     */
    private fun sungSpansMs(lines: List<com.applemusicktv.data.network.LyricLine>): List<LongRange>? {
        val sung = lines.filter { it.text.isNotBlank() && it.startMs >= 0 }
        if (sung.size < 5) return null
        return sung.mapIndexed { i, ln ->
            val lastWordEnd = ln.words.lastOrNull { it.endMs > ln.startMs }?.endMs
            val end = when {
                ln.endMs > ln.startMs -> ln.endMs
                lastWordEnd != null -> lastWordEnd
                i + 1 < sung.size -> minOf(sung[i + 1].startMs, ln.startMs + 7_000L)
                else -> ln.startMs + 4_000L
            }
            ln.startMs..end
        }
    }

    /** First sung span of [lines] starting at/after [fromMs], or null. */
    private fun sungSpanAtOrAfter(
        lines: List<com.applemusicktv.data.network.LyricLine>, fromMs: Long,
    ): LongRange? = sungSpansMs(lines)?.firstOrNull { it.last > fromMs }

    /**
     * Planner-lite output for one natural AutoMix fire (docs/orpheon-automix-research.md):
     * entry offset into the incoming song, optional fade cap on a key clash, whether to
     * duck the outgoing deck while both are sung, and a tightened stretch cap over vocals.
     * Defaults = today's behaviour (no offset, no cap, stretch as configured).
     */
    private data class MixPlanLite(
        val entryOffsetMs: Long = 0L,
        val fadeCapMs: Long? = null,
        val duckOutgoing: Boolean = false,
        val stretchCap: Float? = null,
        val outSpans: List<LongRange>? = null,
        val inSpans: List<LongRange>? = null,
        val note: String = "",
    )

    /**
     * Score the upcoming transition from assets we already have (timed-lyrics sung spans
     * + Spotify key) — the cheap slice of Orpheon's planner, reimplemented as ideas only.
     * Fail-open everywhere: unknown lyrics/key → no offset, no cap, no duck, no cap-tightening.
     */
    private fun planMixLite(
        posMs: Long,
        fadeMs: Long,
        outLines: List<com.applemusicktv.data.network.LyricLine>,
        inLines: List<com.applemusicktv.data.network.LyricLine>,
        outKey: Int?, inKey: Int?,
    ): MixPlanLite {
        val outSpans = sungSpansMs(outLines)
        val inSpans = sungSpansMs(inLines)
        val windowEnd = posMs + fadeMs
        val outSungInWindow = outSpans?.filter { it.first < windowEnd && it.last > posMs }
        val inFirstSung = inSpans?.firstOrNull()?.first
        val vocalWindow = !outSungInWindow.isNullOrEmpty() ||
            (inFirstSung != null && inFirstSung < fadeMs)
        // Entry offset: if A's tail is sung inside the fade and B's first vocal would land
        // inside it too, start B later so its first vocal lands ≥1s AFTER A's last sung
        // end in the window. Never skip into/past that first vocal, never >30s.
        var entryOffsetMs = 0L
        val outLastSungEnd = outSungInWindow?.maxOfOrNull { it.last }
        if (outLastSungEnd != null && inFirstSung != null && inFirstSung < fadeMs) {
            val want = inFirstSung - (outLastSungEnd - posMs) - 1_000L
            if (want in 1_501..30_000L && want < inFirstSung - 500L) entryOffsetMs = want
        }
        // Key clash (pitch-class distance 1/6/11 semitones = harshest relations; mode is
        // not in the DTO so relative major/minor simply reads as compatible-or-unknown):
        // shorten the overlap instead of dwelling in the clash.
        var fadeCapMs: Long? = null
        var keyNote = ""
        if (outKey != null && inKey != null && outKey in 0..11 && inKey in 0..11 && vocalWindow) {
            val d = kotlin.math.abs(outKey - inKey).let { minOf(it, 12 - it) }
            keyNote = "keyDist=$d"
            if (d == 1 || d == 6 || d == 11) fadeCapMs = 5_000L
        }
        val notes = listOfNotNull(
            if (entryOffsetMs > 0) "entry+${entryOffsetMs}ms" else null,
            fadeCapMs?.let { "fadeCap=${it}ms" },
            keyNote.takeIf { it.isNotBlank() },
        )
        return MixPlanLite(
            entryOffsetMs = entryOffsetMs,
            fadeCapMs = fadeCapMs,
            // Duck only when both sides actually have sung spans to judge overlap by.
            duckOutgoing = outSpans != null && inSpans != null && vocalWindow,
            stretchCap = if (vocalWindow) 0.06f else null,
            outSpans = outSpans,
            inSpans = inSpans,
            note = notes.joinToString(" "),
        )
    }

    /** Glide [amSpeedPlayer] back to its own tempo (1×) over ~1.4 s after it becomes the main player
     *  (snappier — the old ~4 s crawl made the tempo-matched section drag). */
    private fun restoreAutoMixSpeed() {
        val p = amSpeedPlayer ?: return
        val wasResample = amResample
        amSpeedPlayer = null; amResample = false
        if (player !== p) return
        viewModelScope.launch {
            val from = runCatching { p.playbackParameters.speed }.getOrDefault(1f)
            if (kotlin.math.abs(from - 1f) < 0.001f) return@launch
            val n = 20
            repeat(n) { i ->
                if (player !== p) return@launch
                val f = (i + 1f) / n
                val stepSpeed = from + (1f - from) * f
                runCatching { p.setPlaybackParameters(androidx.media3.common.PlaybackParameters(stepSpeed, if (wasResample) stepSpeed else 1f)) }
                delay(70)
            }
            runCatching { if (player === p) p.setPlaybackParameters(androidx.media3.common.PlaybackParameters(1f)) }
        }
    }

    fun setLyricsOffset(ms: Long) {
        lyricsOffsetPrefs.setOffset(ms)
        _state.update { it.copy(lyricsOffsetMs = ms) }
        updateOutputLatency()
    }


    fun setAvSyncAuto(auto: Boolean) {
        prefs.edit().putBoolean("av_auto", auto).apply()
        _state.update { it.copy(avSyncAuto = auto) }
        updateOutputLatency()
    }

    /**
     * Recompute the single output-latency figure that drives BOTH the beat visuals and the lyric clock:
     * the embedded [AV_BASELINE_MS] baseline, plus [AV_BT_ESTIMATE_MS] when a Bluetooth output is live
     * and Automatic mode is on, plus the user's [PlayerState.lyricsOffsetMs] extra. Called on init, on
     * every audio-device change, and when either the mode or the extra is edited.
     */
    private fun updateOutputLatency() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val btTypes = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
        val btDev = runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in btTypes }
        }.getOrNull()
        val onBt = btDev != null
        // Switch the manual offset to this route's own saved value (BT vs speaker/HDMI). Read it back
        // directly so this recompute uses the right bucket even on the frame the route flips.
        lyricsOffsetPrefs.setActiveRoute(onBt)
        val extra = lyricsOffsetPrefs.getOffset()
        val auto = _state.value.avSyncAuto
        val btDelta = if (onBt && auto) BT_DELTA_MS else 0L
        // Beat has NO HDMI baseline (it's aligned already), it only gains the Bluetooth delta.
        val beatMs = btDelta + extra
        // Lyrics carry the hidden 200 ms display baseline on every output, plus the same BT delta.
        val lyricsMs = LYRICS_BASELINE_MS + btDelta + extra
        beatAnalyzer.latencyMs = beatMs
        val label = if (onBt) "Bluetooth" + (btDev?.productName?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                    else "HDMI / TV"
        _state.update { it.copy(avOnBluetooth = onBt, avLyricsMs = lyricsMs, avOutputLabel = label) }
    }

    private val playerListener = object : Player.Listener {
        override fun onMetadata(metadata: androidx.media3.common.Metadata) = onRadioMetadata(metadata)
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val pos = player.currentPosition
            val song = _state.value.currentSong?.title ?: "?"
            webServer.addLog("EXO", "isPlaying=$isPlaying pos=${pos}ms song=$song cfade=$crossfadeInProgress")
            if (isPlaying && radioActive) radioRecoveries = 0   // live radio recovered
            _state.update { it.copy(isPlaying = isPlaying) }
        }
        override fun onPlaybackStateChanged(state: Int) {
            val name = when (state) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> "UNKNOWN($state)"
            }
            val pos = player.currentPosition
            val dur = player.duration
            val song = _state.value.currentSong?.title ?: "?"
            webServer.addLog("EXO", "state=$name pos=${pos}ms dur=${dur}ms song=$song cfade=$crossfadeInProgress")
            // One-line audio diagnostic per track: what actually got decoded, and by
            // which path. Guessing at codec/rate from the server side isn't possible.
            // Some encodes stream badly on the standalone path — the proxy's remux
            // repairs segment gaps that ExoPlayer just plays through. Rather than
            // guessing which tracks those are, watch for repeated rebuffering and
            // move that song to the proxy for good.
            val curSong = _state.value.queue.getOrNull(_state.value.queueIndex)
            if (state == Player.STATE_BUFFERING && usingStandalone && player.playWhenReady) {
                if (stutterSongId != curSong?.id) { stutterSongId = curSong?.id; stutterCount = 0 }
                stutterCount++
                // Only worth falling back to the proxy if the proxy is actually
                // reachable. With in-app decrypt the file plays fine and a brief
                // seek-induced rebuffer must NOT bounce us to a dead server.
                if (stutterCount >= STUTTER_LIMIT && curSong != null && serverPrefs.serverReachable &&
                    curSong.id !in proxyOnlySongIds && player.currentPosition > 3_000
                ) {
                    proxyOnlySongIds.add(curSong.id)
                    usingStandalone = false
                    val at = player.currentPosition
                    webServer.addLog("PLR", "standalone stuttering on ${curSong.title} " +
                        "($stutterCount rebuffers) — switching to proxy at ${at}ms")
                    player.setMediaItem(buildMediaItem(curSong, repo.streamUrl(curSong.id)), at)
                    player.prepare(); player.play()
                }
            }
            if (state == Player.STATE_READY && lastFormatLoggedFor != song) {
                lastFormatLoggedFor = song
                val f = player.audioFormat
                val served = when {
                    f?.sampleMimeType == "audio/eac3" ||
                        f?.sampleMimeType == "audio/eac3-joc" -> if ((f.channelCount ?: 2) >= 6) "Atmos" else "Dolby"
                    f?.sampleMimeType == "audio/flac" -> if ((f.sampleRate ?: 0) > 48000) "Hi-Res" else "Lossless"
                    f?.sampleMimeType == "audio/alac" -> if ((f.sampleRate ?: 0) > 48000) "Hi-Res" else "Lossless"
                    else -> ""
                }
                _state.update { it.copy(servedCodec = served) }
                mainGain?.referenceTierNow = isReferenceTier(served)
                if (served.isNotEmpty()) {
                    val ext = if (f?.sampleMimeType == "audio/eac3" || f?.sampleMimeType == "audio/eac3-joc") "m4a" else "flac"
                    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            val dir = java.io.File(context.cacheDir, "lossless").apply { mkdirs() }
                            val out = java.io.File(dir, "${song.replace(Regex("[^A-Za-z0-9._-]"), "_")}.$ext")
                            if (!out.exists() || out.length() < 1_000_000) {
                                val conn = (java.net.URL(repo.streamUrl(song)).openConnection() as java.net.HttpURLConnection).apply {
                                    connectTimeout = 15000
                                    readTimeout = 300000
                                    val tok = mutPrefs.getMUT()
                                    if (tok.isNotEmpty()) setRequestProperty("X-Music-User-Token", tok)
                                }
                                conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
                            }
                        }
                    }
                }
                webServer.addLog(
                    "FMT",
                    "codec=${f?.sampleMimeType ?: "?"} " +
                        "bitrate=${f?.bitrate ?: -1} rate=${f?.sampleRate ?: -1}Hz " +
                        "ch=${f?.channelCount ?: -1} enc=${f?.pcmEncoding ?: -1} " +
                        "path=${if (usingStandalone) "standalone" else "proxy"} " +
                        "buffered=${player.bufferedPercentage}%",
                )
            }
            // Old player ended naturally during crossfade — snap cfExo in immediately
            if (state == Player.STATE_ENDED && crossfadeInProgress) {
                webServer.addLog("CFXO", "STATE_ENDED mid-fade cfExo=${crossfadeExo != null} cfExoState=${crossfadeExo?.playbackState} fadeJob=${fadeJob?.isActive}")
                try {
                    fadeJob?.cancel()
                    val cfExo = crossfadeExo
                    crossfadeExo = null
                    crossfadeInProgress = false
                    val oldP = player
                    oldP.removeListener(this)
                    oldP.volume = 0f; oldP.stop(); oldP.release()
                    if (cfExo != null && (cfExo.playbackState == Player.STATE_READY || cfExo.playbackState == Player.STATE_BUFFERING)) {
                        cfExo.volume = 1f
                        player = cfExo
                        // Commit the display flip NOW (idempotent): when the outgoing song ENDED
                        // before the fade loop reached its midpoint, flipDisplay never ran — the
                        // snap promoted the audio while lyrics/motion/title stayed on the OUTGOING
                        // song (Borderline repro 14:55: incoming audio under outgoing lyrics).
                        runCatching { crossfadeCommitFlip?.invoke() }
                        promoteCrossfadeBeat()
                        restoreAutoMixSpeed()   // if the fade tempo-locked cfExo, glide it back to 1×
                        cfExoErrListener?.let { cfExo.removeListener(it) }; cfExoErrListener = null
                        cfExo.addListener(this)
                        webServer.addLog("CFXO", "snap done cfExo.isPlaying=${cfExo.isPlaying} state=${cfExo.playbackState}")
                        // The normal fade-complete path reports servedCodec/FMT for the arriving
                        // track (it already passed STATE_READY on cfExo); this emergency snap path
                        // swaps the same way but never did, leaving Get Info stuck showing "MUT
                        // Fallback" for a track that is actually playing genuine Atmos/Lossless.
                        run {
                            val f = cfExo.audioFormat
                            val served = when {
                                f?.sampleMimeType == "audio/eac3" ||
                                    f?.sampleMimeType == "audio/eac3-joc" -> if ((f.channelCount ?: 2) >= 6) "Atmos" else "Dolby"
                                f?.sampleMimeType == "audio/flac" -> if ((f.sampleRate ?: 0) > 48000) "Hi-Res" else "Lossless"
                                f?.sampleMimeType == "audio/alac" -> if ((f.sampleRate ?: 0) > 48000) "Hi-Res" else "Lossless"
                                else -> ""
                            }
                            if (served.isNotEmpty()) _state.update { it.copy(servedCodec = served) }
                            mainGain?.referenceTierNow = isReferenceTier(served)
                        }
                        val sNow = _state.value
                        val nextUp = sNow.userQueue.firstOrNull() ?: sNow.queue.getOrNull(sNow.queueIndex + 1)
                        if (nextUp != null && preloadedForSongId != nextUp.id) {
                            preloadedForSongId = nextUp.id; prefetchSong(nextUp)
                        }
                        _state.update { it.copy(isPlaying = cfExo.isPlaying, crossfadeActive = false) }
                        // Rebuilding the MediaSession reinits the audio output pipeline —
                        // defer it so it doesn't gap the audio right at the swap.
                        viewModelScope.launch {
                            delay(500)
                            mediaSession?.release()
                            mediaSession = buildMediaSession(player)
                        }
                    } else {
                        // cfExo bad or null — need a fresh player, then advance
                        webServer.addLog("CFXO", "snap: cfExo unusable (state=${cfExo?.playbackState}) — rebuilding player and advancing")
                        try { cfExo?.stop(); cfExo?.release() } catch (_: Exception) {}
                        player = buildExoPlayer().also { it.addListener(this) }
                        mediaSession?.release()
                        mediaSession = buildMediaSession(player)
                        advanceQueue("crossfade-snap: cfExo unusable")
                    }
                } catch (e: Exception) {
                    webServer.addLog("CFXO", "snap exception: ${e.message}")
                    crossfadeInProgress = false
                    advanceQueue("crossfade-snap exception")
                }
            }
        }
        override fun onRepeatModeChanged(repeatMode: Int) {
            // During crossfade, REPEAT_MODE_ONE is intentionally set on old player — don't reset it
            if (repeatMode != Player.REPEAT_MODE_OFF && !crossfadeInProgress) player.repeatMode = Player.REPEAT_MODE_OFF
        }
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            val pos = player.currentPosition
            // Live radio: a single continuous stream, so advanceQueue() has nothing to skip to.
            // Transient MediaCodec/network drops (esp. under thermal pressure) just kill it — so
            // re-prepare the live source at the live edge. Bounded so a persistent failure doesn't spin.
            if (radioActive) {
                val sid = _state.value.currentSong?.id
                maybeWarnMemory()   // a reclaimed codec under memory/thermal pressure is the usual cause
                webServer.addLog("ERR", "live radio ${error.errorCodeName} — re-prepare $sid (#${radioRecoveries + 1})")
                if (sid != null && sid.startsWith("ra.") && radioRecoveries < 6) {
                    radioRecoveries++
                    radioActive = false   // force a fresh MediaCodec player in playLiveStation
                    viewModelScope.launch { kotlinx.coroutines.delay(800L * radioRecoveries); playLiveStation(sid) }
                } else {
                    toast("Live radio stopped — reopen the station to restart")
                    _state.update { it.copy(isPlaying = false) }
                }
                return
            }
            // Preserve the user's play/pause intent across error recovery — a restored-paused track
            // that fails standalone and retries via proxy must NOT auto-start playing.
            val wasPlaying = player.playWhenReady
            val song = _state.value.currentSong?.title ?: "?"
            webServer.addLog("ERR", "${error.errorCodeName} pos=${pos}ms song=$song cfade=$crossfadeInProgress cause=${error.cause?.message}")
            if (error.errorCodeName.contains("DRM")) {
                webServer.addLog("ERROR", "DRM: couldn't decrypt \"$song\" (${error.errorCodeName})")
                toast("$song — DRM couldn't be decrypted")
            }
            // NOTE: each branch below owns its own toast — the generic "skipping" one lives on the
            // final give-up path so a single failure never fires two toasts (404 / proxy-retry did).
            val gone = error.errorCode ==
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                (error.cause?.message?.contains("404") == true)
            if (gone) {
                val cur = _state.value.queue.getOrNull(_state.value.queueIndex)
                if (cur != null) unavailableSongIds.add(cur.id)
                webServer.addLog("ERR", "unavailable (404) song=$song — skipping, won't retry")
                toast("\"$song\" isn't available any more")
                advanceQueue("unavailable (404)")
                return
            }

            // Dead LIBRARY song: its in-library release is withdrawn (webPlayback returns a
            // songList for universalLibraryId but the assets fail DRM), yet the SAME song
            // plays from the catalog. Before touching the proxy, retry the catalog
            // (not-in-library) version ON-DEVICE — exactly like playing it from Apple Music.
            run {
                val cur = _state.value.queue.getOrNull(_state.value.queueIndex)
                if (usingStandalone && !crossfadeInProgress && cur != null &&
                    cur.id.startsWith("i.") && catalogRetriedSongId != cur.id) {
                    catalogRetriedSongId = cur.id
                    val myGen = ++playGen
                    webServer.addLog("PLR", "standalone failed for $song — retrying catalog copy on-device")
                    viewModelScope.launch {
                        val mut = mutPrefs.getMUT()
                        // 1) linked catalog release; 2) if none, catalog search by title+artist
                        //    (uploaded/matched "internet songs" have no catalog relationship).
                        val catId = appleClient.resolveCatalogFor(cur.id, mut)
                            ?: appleClient.searchCatalogSongId(cur.title, cur.artistName, mut, cur.durationMs)
                        if (catId == null || catId == cur.id || myGen != playGen) {
                            webServer.addLog("PLR", "no catalog copy for ${cur.title} — falling through")
                            if (myGen == playGen) retryStandaloneOrProxy(cur, pos, wasPlaying, song)
                            return@launch
                        }
                        webServer.addLog("PLR", "catalog copy id=$catId for ${cur.title}")
                        val catSong = cur.copy(id = catId)
                        val src = buildStandaloneSource(catSong)
                        if (myGen != playGen) return@launch
                        if (src != null) {
                            usingStandalone = true
                            player.setMediaSource(src); player.prepare()
                            // Resume where it failed instead of snapping to 0:00 — a mid-track
                            // standalone DRM failure had already played several seconds.
                            if (pos > 0) player.seekTo(pos)
                            player.volume = 1f; player.playWhenReady = wasPlaying
                            _state.update { it.copy(standaloneActive = true) }
                            webServer.addLog("PLR", "catalog copy on-device OK for ${cur.title} @${pos}ms")
                        } else {
                            webServer.addLog("PLR", "catalog copy on-device failed for ${cur.title}")
                            retryStandaloneOrProxy(cur, pos, wasPlaying, song)
                        }
                    }
                    return
                }
            }
            // A standalone failure must not advance — it'd fail identically on the next
            // song and rip through the whole queue. Retry this one through the proxy.
            if (usingStandalone && !crossfadeInProgress && standaloneFailedSongId != song) {
                standaloneFailedSongId = song
                usingStandalone = false
                standaloneFailures++
                webServer.addLog("PLR", "standalone failed for $song — retrying via proxy (#$standaloneFailures)")
                // With no reachable server there's nothing to fall back TO — disabling standalone
                // would just flip the toggle off while it keeps being the only path (useStandalone()
                // returns true when the server is down anyway). Only auto-disable when the proxy is a
                // real alternative. This was the "standalone keeps turning itself off" bug.
                if (!serverPrefs.serverReachable) {
                    webServer.addLog("PLR", "standalone failed for $song and no server — skipping (toggle kept on)")
                    toast("Can't play \"$song\" on-device, and no server to fall back to")
                    advanceQueue("standalone failed, no server")
                    return
                }
                // If it fails repeatedly it's not the track, it's the device or the
                // scheme — stop paying the failed-attempt cost on every single song.
                if (standaloneFailures >= 3 && standalonePrefs.isEnabled()) {
                    standalonePrefs.setEnabled(false)
                    webServer.addLog("PLR", "standalone disabled after $standaloneFailures failures")
                    toast("On-device playback isn't working here — switched back to the server")
                } else {
                    toast("On-device playback failed — using the server")
                }
                val s = _state.value
                val cur = s.queue.getOrNull(s.queueIndex)
                if (cur != null) {
                    player.setMediaItem(buildMediaItem(cur, repo.streamUrl(cur.id)))
                    player.prepare()
                    if (pos > 0) player.seekTo(pos)   // resume where it failed, not 0:00
                    player.volume = 1f; player.playWhenReady = wasPlaying
                    return
                }
            }
            // PROXY path couldn't even connect (server down / LAN IP changed). Don't skip the song —
            // fall back to ON-DEVICE for the SAME track, the mirror of the standalone→proxy retry above.
            // This was the "it skipped without trying, but playing again (prev) worked" bug: the first
            // attempt hit the dead proxy and advanceQueue()'d; by the replay serverReachable had flipped
            // false so useStandalone() picked on-device. Do that fallback immediately instead.
            val netFail = error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                error.cause is java.net.ConnectException
            if (!usingStandalone && !crossfadeInProgress && netFail && proxyFailedSongId != song) {
                proxyFailedSongId = song
                serverPrefs.serverReachable = false   // mark down so later picks route on-device
                val cur = _state.value.queue.getOrNull(_state.value.queueIndex)
                if (cur != null && cur.id !in proxyOnlySongIds) {
                    val myGen = ++playGen
                    webServer.addLog("PLR", "proxy unreachable for $song — falling back to on-device")
                    viewModelScope.launch {
                        val src = runCatching { buildStandaloneSource(cur) }.getOrNull()
                        if (myGen != playGen) return@launch
                        if (src != null) {
                            usingStandalone = true
                            player.setMediaSource(src); player.prepare()
                            if (pos > 0) player.seekTo(pos)
                            player.volume = 1f; player.playWhenReady = wasPlaying
                            _state.update { it.copy(standaloneActive = true) }
                            webServer.addLog("PLR", "on-device fallback OK for $song")
                        } else {
                            webServer.addLog("PLR", "on-device fallback failed for $song — skipping")
                            toast("Can't reach the server")
                            advanceQueue("proxy down + on-device fallback failed")
                        }
                    }
                    return
                }
            }
            if (crossfadeInProgress && crossfadeExo != null) {
                // Old player died mid-fade — snap cfExo to full volume immediately
                crossfadeExo!!.volume = 1f
                // cfExo is audible; keep UI showing playing so it doesn't flash paused
                _state.update { it.copy(isPlaying = true) }
            } else {
                // Final give-up: neither standalone retry nor a 404 owned this — say why we skipped.
                toast(if (serverPrefs.serverReachable) "Couldn't play \"$song\" — skipping"
                      else "Can't reach the server")
                advanceQueue("playback error: ${error.errorCodeName}")
            }
        }
    }

    /** Last-resort fallback for a song that failed on-device (both its own and, for
     *  library ids, its catalog copy): route it through the PC proxy. No-op if there's
     *  no current queue item. */
    private fun retryStandaloneOrProxy(cur: Song, pos: Long, wasPlaying: Boolean, songTitle: String) {
        standaloneFailedSongId = songTitle
        usingStandalone = false
        standaloneFailures++
        _state.update { it.copy(standaloneActive = false) }
        if (!serverPrefs.serverReachable) {
            webServer.addLog("PLR", "on-device failed for $songTitle and no server — skipping")
            toast("Can't play \"$songTitle\" on-device, and no server to fall back to")
            advanceQueue("on-device retry failed, no server")
            return
        }
        webServer.addLog("PLR", "on-device exhausted for $songTitle — retrying via proxy (#$standaloneFailures)")
        if (standaloneFailures >= 3 && standalonePrefs.isEnabled()) {
            standalonePrefs.setEnabled(false)
            webServer.addLog("PLR", "standalone disabled after $standaloneFailures failures")
            toast("On-device playback isn't working here — switched back to the server")
        } else {
            toast("On-device playback failed — using the server")
        }
        player.setMediaItem(buildMediaItem(cur, repo.streamUrl(cur.id)))
        player.prepare()
        if (pos > 3_000) player.seekTo(pos)
        player.volume = 1f; player.playWhenReady = wasPlaying
    }

    private fun buildMediaSession(exo: ExoPlayer): androidx.media3.session.MediaSession {
        // Wrap the player so the system media controls (lock screen / shade / quick-settings on 13+,
        // Bluetooth, Android Auto) drive OUR queue. The real ExoPlayer holds a single item, so its own
        // next/prev are disabled and play/pause doesn't touch our queue logic — route them here.
        val controlPlayer = object : androidx.media3.common.ForwardingPlayer(exo) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .addAll(
                        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                        Player.COMMAND_PLAY_PAUSE,
                    ).build()
            override fun isCommandAvailable(command: Int): Boolean = when (command) {
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                else -> super.isCommandAvailable(command)
            }
            override fun hasNextMediaItem(): Boolean = true
            override fun hasPreviousMediaItem(): Boolean = true
            override fun seekToNext() = next()
            override fun seekToNextMediaItem() = next()
            override fun seekToPrevious() = prev()
            override fun seekToPreviousMediaItem() = prev()
        }
        return androidx.media3.session.MediaSession.Builder(context, controlPlayer)
            .setCallback(object : androidx.media3.session.MediaSession.Callback {
                // Accept the system media controller (SystemUI), Bluetooth, Android Auto, etc. The old
                // self-package-only check rejected SystemUI, so the lock-screen/shade controls did nothing.
                override fun onConnect(
                    session: androidx.media3.session.MediaSession,
                    controller: androidx.media3.session.MediaSession.ControllerInfo,
                ): androidx.media3.session.MediaSession.ConnectionResult = super.onConnect(session, controller)
            }).build()
    }

    init {
        // Load the lightweight display settings up front so they apply even on a cold launch with
        // no track to restore (restoreState, which reads the rest, only runs when a song was saved).
        val initBg = NowPlayingBackground.fromName(prefs.getString("np_background", null))
        com.applemusicktv.media.GainProcessor.enabled = prefs.getBoolean("volume_leveling", false)
        com.applemusicktv.media.GainProcessor.capEnabled = prefs.getBoolean("loudness_cap", false)
        com.applemusicktv.media.VocalAttenuationProcessor.enabled =
            prefs.getBoolean("sing_enabled", false) && !prefs.getBoolean("low_power", false)
        com.applemusicktv.media.VocalAttenuationProcessor.mix = prefs.getFloat("sing_mix", 0.85f)
        com.applemusicktv.media.VocalAttenuationProcessor.lyricGated = prefs.getBoolean("sing_lyric_gated", false)
        com.applemusicktv.media.VocalAttenuationProcessor.logger = { tag, msg -> webServer.addLog(tag, msg) }
        // Volume-leveling per-track gain memory. The cache is a tiny prefs store (one float per track id),
        // capped so it can't grow without bound. (The VOL live logger is wired in AppleMusicApp so it goes
        // to the APP log, not the network log.)
        run {
            // _v2: the old "gain_cache" held half-settled running-AGC values; the rewritten
            // GainProcessor stores true integrated-loudness constants, so start a fresh store.
            val gainCache = context.getSharedPreferences("gain_cache_v2", Context.MODE_PRIVATE)
            com.applemusicktv.media.GainProcessor.cacheGet = { key -> if (gainCache.contains(key)) gainCache.getFloat(key, 1f) else null }
            com.applemusicktv.media.GainProcessor.cachePut = { key, g ->
                if (gainCache.all.size > 500) gainCache.edit().clear().apply()
                gainCache.edit().putFloat(key, g).apply()
            }
        }
        // The 200 ms lyrics latency is now embedded (LYRICS_BASELINE_MS) and hidden, so the user-facing
        // "extra" starts at 0. Force it to 0 once so nobody carries a pre-existing manual offset on top
        // of the new baseline (which would double-count).
        if (!prefs.getBoolean("av_migrated_v2", false)) {
            lyricsOffsetPrefs.setOffset(0L)
            prefs.edit().putBoolean("av_migrated_v2", true).apply()
        }
        _state.update { it.copy(
            lyricsOffsetMs = lyricsOffsetPrefs.getOffset(),
            avSyncAuto = prefs.getBoolean("av_auto", true),
            nowPlayingBackground = initBg,
            screensaverKeepBackground = prefs.getBoolean("screensaver_keep_bg", false),
            showNowPlayingInfo = prefs.getBoolean("np_info", true),
            mediaNotification = prefs.getBoolean("media_notification", true),
            motionArtworkEnabled = prefs.getBoolean("motion_art", false),
            rumbleEnabled = prefs.getBoolean("rumble_bass", false),
            hapticStrength = prefs.getInt("haptic_strength", 100),
            hapticFollow = prefs.getString("haptic_follow", "beat") ?: "beat",
            beatIntensity = prefs.getFloat(intensityKey(initBg), 1.0f),
            orbSpeed = prefs.getFloat("orb_speed", 1.0f),
            lyricsScale = prefs.getFloat("lyrics_scale", 1.0f),
            artworkRounded = prefs.getBoolean("artwork_rounded", true),
            singEnabled = prefs.getBoolean("sing_enabled", false),
            singMix = prefs.getFloat("sing_mix", 0.85f),
            reduceMotion = prefs.getBoolean("reduce_motion", false),
            lowPowerMode = prefs.getBoolean("low_power", false),
            quitOnExit = prefs.getBoolean("quit_on_exit", false),
            volumeLeveling = prefs.getBoolean("volume_leveling", false),
            isShuffled = prefs.getBoolean("shuffle_on", false),
            repeatMode = repeatFromPrefs(),
        ) }
        player.addListener(playerListener)
        mediaSession = buildMediaSession(player)
        // Media notification / lock-screen controls: forward its button taps to the real player.
        viewModelScope.launch {
            com.applemusicktv.media.PlaybackCommandBus.commands.collect { cmd ->
                when (cmd) {
                    com.applemusicktv.media.PlaybackCommandBus.PREV -> prev()
                    com.applemusicktv.media.PlaybackCommandBus.TOGGLE -> togglePlayPause()
                    com.applemusicktv.media.PlaybackCommandBus.NEXT -> next()
                    com.applemusicktv.media.PlaybackCommandBus.STOP -> { /* swipe-away: just let it go */ }
                }
            }
        }
        // Confirm the bundled FFmpeg audio decoder loaded — when true, ExoPlayer
        // prefers it over MediaCodec (EXTENSION_RENDERER_MODE_PREFER) and HE-AAC
        // decodes like the proxy, killing the standalone chop.
        webServer.addLog("FFMPEG", "FfmpegLibrary.isAvailable=${androidx.media3.decoder.ffmpeg.FfmpegLibrary.isAvailable()}")
        // DIAGNOSTIC: capture ~25s of decoded PCM (44100Hz stereo s16le) from the
        // active player to inspect the standalone chop offline. Remove after repair.
        if (CAPTURE_PCM) try {
            val f = java.io.File(context.cacheDir, "pcmcap.raw")
            beatAnalyzer.startCapture(f.outputStream().buffered(), 44_100 * 2 * 2 * 25)
            webServer.addLog("CAP", "capturing PCM to ${f.absolutePath}")
        } catch (e: Exception) { webServer.addLog("CAP", "capture start failed: ${e.message}") }
        // EventLogger formats a string on every playback event for the life of the
        // player — pure debug overhead on an underpowered Fire TV. Gate it behind the
        // same probe flag the init-segment dump uses.
        if (PROBE_INIT_SEGMENT) player.addAnalyticsListener(androidx.media3.exoplayer.util.EventLogger())

        updateOutputLatency()
        // AudioManager is a system service and outlives this ViewModel, so hold the
        // callback and unregister it in onCleared — otherwise every future BT connect
        // fires into a dead instance.
        audioDeviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) { updateOutputLatency() }
            override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) { updateOutputLatency() }
        }
        (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .registerAudioDeviceCallback(audioDeviceCallback, null)

        viewModelScope.launch {
            repo.authErrorFlow.collect {
                // A native (Hiro) session can mint a fresh MUT on its own — try that silently
                // before nagging the user to go re-extract one by hand. This was previously
                // only attempted once, at boot, and only when no MUT was stored at all; an
                // expired-but-present MUT (the actual 401 case) never retried it.
                val refreshed = nativeHiroProvider.hiro.takeIf { it.hasSessionCached() }?.let { hiro ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { hiro.exchangeMediaUserToken() }.getOrNull()
                    }
                        ?.takeIf { it.isNotBlank() }
                        ?.also { mut ->
                            mutPrefs.setMUT(mut)
                            runCatching { repo.syncMUTToServer(mut) }
                            Log.i("PlayerVM", "MUT refreshed from native session after 401")
                        }
                }
                if (refreshed == null) {
                    _state.update { it.copy(mutExpired = true) }
                    showAuthNotification()
                } else {
                    _state.update { it.copy(mutExpired = false) }
                }
            }
        }
        pollProgress()
        // Don't restore-and-play behind the setup screen — a first-run user would
        // get audio over onboarding. onOnboardingFinished() picks it up instead.
        if (onboardingPrefs.completed) restoreState()
        checkServerReachable()
        viewModelScope.launch { checkAppleServiceStatus() }
    }

    fun onboardingCompleted(): Boolean = onboardingPrefs.completed

    /** Remote type chosen in setup — overrides hardware detection for the toggle button. */
    fun remoteOverride(): String = onboardingPrefs.remoteOverride
    fun setRemoteOverride(choice: String) { onboardingPrefs.remoteOverride = choice }
    fun webServerEnabled(): Boolean = webServer.isEnabled
    fun setWebServerEnabled(on: Boolean) { webServer.setEnabled(on) }

    /** Flips true when the user asks to replay setup, so the shell can show it without a relaunch. */
    private val _replayOnboarding = MutableStateFlow(false)
    val replayOnboarding: StateFlow<Boolean> = _replayOnboarding

    /** Dev menu: replay setup now (and on next launch until finished). */
    fun resetOnboarding() {
        onboardingPrefs.reset()
        _replayOnboarding.value = true
    }

    /** Shell consumed the replay signal (setup is now on screen). */
    fun consumeReplayOnboarding() { _replayOnboarding.value = false }

    /** Setup just finished — safe to bring back whatever was playing before. */
    fun onOnboardingFinished() {
        // Setup may have just added the token; the proxy needs its own copy before
        // any library call, and _state still says isFullStream=false.
        viewModelScope.launch {
            if (hasMUT()) runCatching { repo.syncMUTToServer(mutPrefs.getMUT()) }
            recheckServer().join()
            _state.update { it.copy(isFullStream = hasMUT()) }
            restoreState()
        }
    }

    /** Health-check the configured server; flips to/from standalone accordingly. */
    fun recheckServer(): kotlinx.coroutines.Job = viewModelScope.launch {
        val up = repo.pingServer()
        val wasDown = !serverPrefs.serverReachable
        serverPrefs.serverReachable = up
        Log.i("PlayerVM", if (up) "Server reachable — proxy mode" else "Server DOWN — standalone mode")
        // When the user has chosen standalone, the server is irrelevant — don't nag
        // about losing/finding a connection we aren't using.
        val announce = !standalonePrefs.isEnabled()
        if (!up) {
            if (!wasDown && announce) toast("Lost connection to the server")
            repo.prepareStandalone()
            // Server unreachable — auto-find it on the LAN over mDNS (it may have changed IP). On a
            // hit, point at the new address and re-check so playback leaves standalone on its own.
            serverDiscovery.discover { url ->
                if (url.trimEnd('/') != serverPrefs.effectiveBaseUrl().trimEnd('/')) {
                    serverPrefs.setPcServerIp(url)
                    recheckServer()
                }
            }
        } else if (wasDown) {
            // Recovered — reset standalone flag so next play uses proxy.
            usingStandalone = false
            if (announce) toast("Server back online")
            Log.i("PlayerVM", "Server recovered — returning to proxy mode")
        }
    }

    private fun checkServerReachable() = viewModelScope.launch {
        recheckServer()
        // Recheck every 30s so the app recovers when the PC comes back online.
        while (true) {
            kotlinx.coroutines.delay(30_000)
            recheckServer()
        }
    }

    // True only when the configured server (default proxy OR a Dev-menu IP)
    // failed its health check. The default PROXY_BASE_URL is still a real
    // server, so "no Dev-menu IP" must NOT by itself force standalone —
    // otherwise normal proxy playback (albums/playlists) breaks.
    /**
     * On-device Widevine instead of the proxy's decrypt+remux. Either the user turned
     * it on (it's faster: no 15-20s wait), or the server is gone and it's the only way
     * to play anything.
     */
    // Fallback chain (owner spec): native on-device lossless -> MUT standalone AAC.
    // The PC proxy is only used when the standalone toggle itself is OFF.
    private fun useStandalone() =
        standalonePrefs.rawEnabled() || !serverPrefs.serverReachable

    private fun saveState() = saveState(false)
    private fun saveState(commit: Boolean) {
        val s = _state.value
        val cur = s.currentSong ?: return
        // Live radio: onRadioMetadata rewrote currentSong.id to the playing TRACK. Persist the STATION
        // (ra.…) instead, with the station name, so a cold reopen shows "Apple Music Radio" and press-play
        // relaunches the live stream — not the last track that happened to be on.
        val song = if (s.isLiveRadio && radioStationId != null)
            cur.copy(id = radioStationId!!, title = "Apple Music Radio", artistName = "Apple Music", durationMs = 0L)
        else cur
        // Mid-crossfade _state already points at the NEXT song while `player` is still
        // the outgoing one, so a save here pairs one song's title with another song's
        // position — which is how a restore lands on the wrong track.
        if (crossfadeInProgress) return
        // A deferred restore hasn't loaded the player yet (position would read 0) — keep the saved
        // state untouched until the user actually plays it.
        if (pendingRestore != null) return
        val adapter = moshi.adapter(Song::class.java)
        val listType = Types.newParameterizedType(List::class.java, Song::class.java)
        val listAdapter = moshi.adapter<List<Song>>(listType)
        prefs.edit(commit = commit) {
            putString("song",  adapter.toJson(song))
            putString("queue", listAdapter.toJson(s.queue))
            // User-added songs (Play Next / Add to Queue) live in userQueue — persist them too,
            // else they vanish on restart while the prebuilt queue survives.
            putString("user_queue", listAdapter.toJson(s.userQueue))
            putInt("queue_index", s.queueIndex)
            putLong("position_ms", player.currentPosition)
            putBoolean("full_stream", s.isFullStream)
            putFloat("beat_intensity", s.beatIntensity)
            putBoolean("crossfade_enabled", s.crossfadeEnabled)
            putBoolean("background_play", s.backgroundPlayEnabled)
        }
    }

    /** Low Power: quit the process when the app leaves the foreground (frees the Widevine CDM,
     *  decoders and artwork caches on 1.5–2GB boxes). Default OFF — a toggle, so normal users keep
     *  background audio. Read by MainActivity.onStop. */
    fun isQuitOnExit(): Boolean = prefs.getBoolean("quit_on_exit", false)
    val quitOnExit: Boolean get() = _state.value.quitOnExit
    fun toggleQuitOnExit() {
        val next = !_state.value.quitOnExit
        _state.update { it.copy(quitOnExit = next) }
        prefs.edit { putBoolean("quit_on_exit", next) }
    }
    // ── Play reporting to Apple listening history (default OFF, see PlayReportingPreferences) ──
    private var reportTrackedSong: com.applemusicktv.data.model.Song? = null
    private var reportTrackedAtMs: Long = 0L
    // Playlist context for play reporting (container-ids): set by playAlbum when the queue
    // came from a playlist; cleared by single-song/station plays. Snapshot per song in
    // beginReport so STOP carries the container its START had.
    private var reportContainerGlobalId: String? = null
    private var reportContainerLibraryId: String? = null
    private var reportFeatureName: String? = null
    private var trackedContainerGlobalId: String? = null
    private var trackedContainerLibraryId: String? = null
    private var trackedFeatureName: String? = null
    private var trackedAlbumAdamId: String? = null

    // ── Spotify audio features (real BPM for AutoMix tempo-lock + Get Info) ──
    private val audioFeaturesCache = mutableMapOf<String, com.applemusicktv.data.network.AudioFeaturesDto>()

    /** Fetch + cache Spotify features for [song] — fire-and-forget, silent no-op on any miss. */
    private fun prefetchAudioFeatures(song: Song) {
        if (song.isMusicVideo || audioFeaturesCache.containsKey(song.id)) return
        viewModelScope.launch {
            val feats = runCatching { repo.audioFeatures(song.id) }.getOrNull() ?: return@launch
            audioFeaturesCache[song.id] = feats
            webServer.addLog("AMIX", "audio features cached: bpm=${feats.bpm} id=${song.id.take(24)}")
        }
    }

    /** For Get Info: cached or fetch-on-demand. */
    suspend fun audioFeatures(songId: String): com.applemusicktv.data.network.AudioFeaturesDto? {
        audioFeaturesCache[songId]?.let { return it }
        val feats = repo.audioFeatures(songId) ?: return null
        audioFeaturesCache[songId] = feats
        return feats
    }

    fun playReportingEnabled(): Boolean = playReportingPrefs.isEnabled()
    fun setPlayReporting(on: Boolean) {
        playReportingPrefs.setEnabled(on)
        webServer.addLog("RPT", "play reporting ${if (on) "ON" else "OFF"}")
    }

    /** Fire STOP for the tracked song if it has played ≥3s. Clears tracking either way. */
    private fun reportStopCurrent() {
        val song = reportTrackedSong ?: return
        reportTrackedSong = null
        if (!playReportingPrefs.isEnabled() || song.isMusicVideo) return
        val elapsed = android.os.SystemClock.elapsedRealtime() - reportTrackedAtMs
        if (elapsed < 3_000L) return
        val endPos = runCatching { player.currentPosition }.getOrDefault(0L).coerceAtLeast(0L)
        val dur = if (song.durationMs > 0) song.durationMs else runCatching { player.duration }.getOrDefault(0L).coerceAtLeast(0L)
        val cG = trackedContainerGlobalId; val cL = trackedContainerLibraryId; val fN = trackedFeatureName; val aA = trackedAlbumAdamId
        trackedContainerGlobalId = null; trackedContainerLibraryId = null; trackedFeatureName = null; trackedAlbumAdamId = null
        viewModelScope.launch {
            repo.reportPlay(song.id, "stop", dur, endPos,
                containerGlobalId = cG, containerLibraryId = cL,
                containerType = if (cG != null || cL != null) 2 else null, featureName = fN, albumAdamId = aA)
        }
    }

    /** Begin tracking [song] and fire START. Flushes STOP for the previous song first
     *  (player position still belongs to it at every call site). */
    private fun beginReport(song: com.applemusicktv.data.model.Song) {
        if (reportTrackedSong?.id != song.id) reportStopCurrent()
        reportTrackedSong = song
        reportTrackedAtMs = android.os.SystemClock.elapsedRealtime()
        trackedContainerGlobalId = reportContainerGlobalId
        trackedContainerLibraryId = reportContainerLibraryId
        trackedFeatureName = reportFeatureName
        // Album container (HAR 2026-12-13: container-type 3, album-adam-id) — the song's own
        // catalog album id; server uses it only when no playlist container is present.
        trackedAlbumAdamId = song.albumId?.takeIf { it.isNotEmpty() && it.first().isDigit() }
        if (!playReportingPrefs.isEnabled() || song.isMusicVideo) return
        viewModelScope.launch {
            repo.reportPlay(song.id, "start", song.durationMs,
                containerGlobalId = trackedContainerGlobalId, containerLibraryId = trackedContainerLibraryId,
                containerType = if (trackedContainerGlobalId != null || trackedContainerLibraryId != null) 2 else null,
                featureName = trackedFeatureName, albumAdamId = trackedAlbumAdamId)
        }
    }

    /** Save the current position SYNCHRONOUSLY, in order, before the process is killed — so the
     *  restore lands on the position actually left, not 0. */
    fun prepareForQuit() {
        runCatching { player.pause() }
        _state.update { it.copy(isPlaying = false) }
        saveState(commit = true)
    }

    /** True when the app should keep playing after it leaves the foreground. */
    val backgroundPlayEnabled: Boolean get() = _state.value.backgroundPlayEnabled

    fun toggleBackgroundPlay() {
        val next = !_state.value.backgroundPlayEnabled
        _state.update { it.copy(backgroundPlayEnabled = next) }
        prefs.edit { putBoolean("background_play", next) }
    }

    /** Called by the activity when it enters/leaves Picture-in-Picture. */
    fun setPipMode(on: Boolean) { _state.update { it.copy(isInPip = on) } }

    private fun restoreState() = viewModelScope.launch {
        if (hasPlayedSomething) return@launch
        // Parse the saved state OFF the main thread. The first prefs access loads the whole
        // player_state.xml (~198KB) and the song/queue/user_queue Moshi parse is heavy — doing it on
        // Main blocked the first frames on cold start (239 skipped frames in the trace). The result is
        // applied back on Main below (withContext returns to the viewModelScope's Main dispatcher), so
        // all the player/_state interaction stays on the right thread.
        val restored = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val songJson = prefs.getString("song", null) ?: return@withContext null
            val adapter = moshi.adapter(Song::class.java)
            val listType = Types.newParameterizedType(List::class.java, Song::class.java)
            val listAdapter = moshi.adapter<List<Song>>(listType)
            val s = adapter.fromJson(songJson) ?: return@withContext null
            Triple(
                s,
                listAdapter.fromJson(prefs.getString("queue", "[]") ?: "[]") ?: listOf(s),
                listAdapter.fromJson(prefs.getString("user_queue", "[]") ?: "[]") ?: emptyList<Song>(),
            )
        } ?: return@launch
        try {
            val song = restored.first
            val queue = restored.second
            val userQueue = restored.third
            val idx   = prefs.getInt("queue_index", 0).coerceIn(0, queue.lastIndex)
            val posMs = prefs.getLong("position_ms", 0L)
            val full  = hasMUT()
            val crossfade = prefs.getBoolean("crossfade_enabled", true)
            val screensaverMin = prefs.getInt("screensaver_min", 10)
            val bgPlay = prefs.getBoolean("background_play", true)
            val npBg = NowPlayingBackground.fromName(prefs.getString("np_background", null))
            val beat      = prefs.getFloat(intensityKey(npBg), 1.0f)
            val keepBg = prefs.getBoolean("screensaver_keep_bg", false)
            val npInfo = prefs.getBoolean("np_info", true)
            val motionArt = prefs.getBoolean("motion_art", false)
            com.applemusicktv.media.GainProcessor.enabled = prefs.getBoolean("volume_leveling", false)
            com.applemusicktv.media.GainProcessor.capEnabled = prefs.getBoolean("loudness_cap", false)
            _state.update { it.copy(currentSong = song, song = song, queue = queue, userQueue = userQueue, queueIndex = idx, isFullStream = full, beatIntensity = beat, crossfadeEnabled = crossfade, screensaverTimeoutMin = screensaverMin, backgroundPlayEnabled = bgPlay, nowPlayingBackground = npBg, screensaverKeepBackground = keepBg, showNowPlayingInfo = npInfo, motionArtworkEnabled = motionArt, singEnabled = prefs.getBoolean("sing_enabled", false), singMix = prefs.getFloat("sing_mix", 0.85f), singLyricGated = prefs.getBoolean("sing_lyric_gated", false),
                orbSpeed = prefs.getFloat("orb_speed", 1.0f), lyricsScale = prefs.getFloat("lyrics_scale", 1.0f), artworkRounded = prefs.getBoolean("artwork_rounded", true), reduceMotion = prefs.getBoolean("reduce_motion", false), lowPowerMode = prefs.getBoolean("low_power", false), quitOnExit = prefs.getBoolean("quit_on_exit", false), volumeLeveling = prefs.getBoolean("volume_leveling", false), loudnessCap = prefs.getBoolean("loudness_cap", false), isShuffled = prefs.getBoolean("shuffle_on", false), repeatMode = repeatFromPrefs(), translateLyrics = prefs.getBoolean("translate_lyrics", false), translateLang = translateLang, translateNonLatinOnly = prefs.getBoolean("translate_non_latin", false), showLyricsCredits = prefs.getBoolean("lyrics_credits_shown", true), lyricsRomanize = prefs.getBoolean("lyrics_romanize", false), autoScrollUnsynced = prefs.getBoolean("auto_scroll_unsynced", true), autoplayEnabled = prefs.getBoolean("autoplay_enabled", true), smoothLyricScroll = prefs.getBoolean("smooth_lyric_scroll", true), earlyScrollMs = prefs.getInt("early_scroll_ms", 0), seekFadeComp = prefs.getBoolean("seek_fade_comp", false), progressMs = posMs) }
            _state.update { it.copy(prefetchEnabled = prefs.getBoolean("prefetch_enabled", true)) }
            // A restored music video must go to the video player, NOT the audio stream — otherwise
            // it hits /api/stream, 404s ("No playable asset"), and gets skipped as if unavailable.
            if (song.isMusicVideo) {
                webServer.addLog("PLR", "restoreState idx=$idx VIDEO ${song.title}")
                player.pause()
                _videoRequest.value = VideoRequest(song, autoOpen = false, startPaused = true)
                return@launch
            }
            // DON'T load the track into the player on restore. Loading a media item + having a live
            // MediaSession makes Android's media-resumption auto-RESUME playback on foreground — that
            // was the "song autoplays on open". Stash it and load only on the user's first play press.
            webServer.addLog("PLR", "restoreState idx=$idx posMs=$posMs song=${song.title} — deferred (paused)")
            pendingRestore = RestoreInfo(song, posMs, full)
            // Lyrics/motion are just display — safe (and nice) to warm now. On a cold reopen the
            // bearer scrape / server-reachability check may not be settled yet, so the first fetch
            // can come back empty (and empty isn't cached). Retry a few times while this song is
            // still the current one — otherwise lyrics never appear until you skip tracks.
            launch {
                // First proper attempt sets lyricsLoaded=true even when empty, so "No Lyrics Found" shows
                // right away on a cold open when all sources (Spicy/Apple/lrclib) genuinely have nothing.
                loadLyrics(song.id)
                // Then retry SILENTLY for a while (a cold proxy — bearer scrape / reachability — can come
                // up late). Silent = re-fetch WITHOUT clearing, so a late success swaps lyrics in but a
                // persistent miss leaves "No Lyrics Found" up instead of flickering it away every attempt.
                repeat(12) {
                    kotlinx.coroutines.delay(2000)
                    if (_state.value.currentSong?.id != song.id) return@launch
                    if (_state.value.lyrics.isNotEmpty()) return@launch
                    val s = _state.value.currentSong?.takeIf { it.id == song.id } ?: return@launch
                    val lines = fetchLyricsShared(song.id, s.title, s.artistName, s.durationMs / 1000).await()
                    if (_state.value.currentSong?.id == song.id && lines.isNotEmpty()) {
                        val fx = footerCache[song.id]
                        _state.update { it.copy(lyrics = lines, lyricsLoaded = true, lyricsCredits = creditsCache[song.id] ?: emptyList(), lyricsOrigin = fx?.origin, lyricsMaker = fx?.maker, lyricsUploader = fx?.uploader) }
                        if (_state.value.translateLyrics) fetchTranslation(song.id)
                        return@launch
                    }
                }
            }
            // Motion art has the same cold-start problem: a single fetch before the server/bearer are
            // ready fails and never retries, so motion only appeared after skipping away and back.
            // Retry on FAILURE only (a genuine "no motion" is a success with a null url — don't loop).
            if (_state.value.motionArtworkEnabled) launch {
                motionUrlCache.remove(song.id)?.let { (square, tall) ->
                    _state.update { it.copy(motionUrl = square, motionUrlTall = tall) }
                    return@launch
                }
                repeat(4) {
                    val res = repo.getMotion(song.id)
                    if (_state.value.currentSong?.id != song.id) return@launch
                    if (res.isSuccess) {
                        val m = res.getOrNull()
                        _state.update { it.copy(motionUrl = m?.square, motionUrlTall = m?.tall) }
                        return@launch
                    }
                    kotlinx.coroutines.delay(1500)
                }
            }
            // Warm THIS song's decrypt (native lossless/Atmos acquire + standalone AAC fallback)
            // while we're still paused here, not only once the user presses Play. Without this,
            // the restored (first) song pays its acquire+decrypt cost fully foreground/blocking —
            // every OTHER song in the queue hides that same cost behind prefetchSong firing a
            // track ahead of time, but the first song after a restore has no earlier track to
            // hide behind it, so it alone showed the full ~15s (failed Atmos attempt + AAC
            // decrypt) as a dead wait right after pressing Play. Doesn't touch player/MediaSession
            // — can't trigger the auto-resume bug the deferred-load above exists to avoid.
            prefetchSong(song)
        } catch (_: Exception) {}
    }

    /** A restored track not yet loaded into the player — loaded on the first play press so nothing
     *  (incl. Android media resumption) can auto-start it. */
    private data class RestoreInfo(val song: Song, val posMs: Long, val full: Boolean)
    private var pendingRestore: RestoreInfo? = null

    private fun startPendingRestore() {
        val r = pendingRestore ?: return
        pendingRestore = null
        hasPlayedSomething = true
        // A restored LIVE radio station: its id is `ra.…`, which is NOT a decryptable track — the normal
        // path hit webPlayback(ra.…) → "no longer available" and playback had nowhere to go. Relaunch the
        // live stream instead (this is the right "resume" for a live station).
        if (r.song.id.startsWith("ra.")) {
            webServer.addLog("PLR", "restore LIVE RADIO ${r.song.id} — relaunch station")
            playLiveStation(r.song.id, r.song.artworkUrl)
            return
        }
        val standalone = r.full && useStandalone()
        usingStandalone = standalone
        // Boot-load spinner (user: "no loading bar on boot, only that i gotta wait"): every other
        // play path sets awaitingSongStart+isLoading, this one never did, so the 10-20s standalone
        // decrypt showed nothing. Cleared at prepare() below — BUFFERING (playWhenReady) governs
        // the spinner from there, which also avoids the pos<2s clear condition restored songs miss.
        awaitingSongStart = r.song.id
        _state.update { it.copy(isLoading = true) }
        // Generation guard: a skip/play pressed while this async restore is still building must win.
        // playQueueItem/advance bump playGen; if ours is stale when the build finishes, drop it instead
        // of clobbering the skip's in-flight load (old song was becoming audible under the new UI).
        val restoreGen = ++playGen
        if (standalone) player.clearMediaItems() // no stale deck sounding under the restored UI while the source builds
        viewModelScope.launch {
            val src = if (standalone) buildStandaloneSource(r.song) else null
            if (restoreGen != playGen) {
                webServer.addLog("PLR", "restore superseded (gen) — dropping stale load ${r.song.title}")
                return@launch
            }
            _state.update { it.copy(standaloneActive = src != null) }
            val uri = if (r.full) repo.streamUrl(r.song.id) else (r.song.previewUrl ?: repo.streamUrl(r.song.id))
            if (restoreGen != playGen) {
                webServer.addLog("PLR", "restore superseded (gen) — dropping stale load ${r.song.title}")
                return@launch
            }
            if (src != null) player.setMediaSource(src, r.posMs) else player.setMediaItem(buildMediaItem(r.song, uri), r.posMs)
            player.prepare(); player.play()
            // restoreState never went through playQueueItem's beginReport — a resumed-on-cold-start
            // song never reported a START at all, so a session that only ever resumed never showed
            // up in Recently Played even with reporting on and the proxy/direct report path working.
            beginReport(r.song)
            loadMotion(r.song.id)   // restore path never loaded motion art (LA FINE: static forever)
            awaitingSongStart = null
            val nextSong = _state.value.queue.getOrNull(_state.value.queueIndex + 1)
            if (r.full && !standalone && nextSong != null && preloadedForSongId != nextSong.id) {
                preloadedForSongId = nextSong.id
                prefetchSong(nextSong)
            }
        }
    }

    fun playFromQueue(idx: Int) = playQueueItem(idx)

    private fun advanceQueue(reason: String = "song ended") {
        val s = _state.value
        val pos = player.currentPosition
        val durMs = player.duration
        // reason tags WHY we auto-advanced — so a mystery skip ("it jumped to the next song on its own")
        // shows the cause (natural end vs error vs crossfade-snap vs proxy-down). A near-zero pos with a
        // tiny/unset duration here = a premature end (the song never really buffered), not a real finish.
        webServer.addLog("ADV", "advanceQueue reason=$reason pos=${pos}ms dur=${durMs}ms from=${s.currentSong?.title} idx=${s.queueIndex}/${s.queue.size}")
        reportStopCurrent()   // Apple listening history: STOP for the outgoing track
        // Claim the advance NOW, before any async work. The exhausted-queue branch below fetches
        // related songs over the network and only calls playQueueItem (which sets awaitingSongStart)
        // when it returns — so without this, STATE_ENDED keeps polling and re-fires advanceQueue every
        // ~500ms during the fetch → the next track gets started/paused/restarted several times ("had to
        // press play twice"). The sentinel makes the pollProgress guard (awaitingSongStart == null) hold
        // until the next item is genuinely playing; playQueueItem overwrites it with the real song id.
        awaitingSongStart = "\u0000advancing"
        if (s.sleepAfterSong) { _state.update { it.copy(sleepAfterSong = false) }; player.stop(); webServer.addLog("SLEEP", "sleepAfterSong — stopped"); return }
        // Repeat one: replay current
        if (s.repeatMode == RepeatMode.One) { playQueueItem(s.queueIndex, skipFadeIn = true); return }

        // Drain user priority queue first (Play Next / Add to Queue songs)
        if (s.userQueue.isNotEmpty()) {
            val next = s.userQueue.first()
            val insertIdx = (s.queueIndex + 1).coerceIn(0, s.queue.size)
            val newQueue = s.queue.toMutableList().also { it.add(insertIdx, next) }
            _state.update { it.copy(queue = newQueue, userQueue = it.userQueue.drop(1)) }
            playQueueItem(insertIdx)
            return
        }

        val nextIdx = if (s.isShuffled && s.queue.size > 1) {
            val candidates = s.queue.indices.filter { it > s.queueIndex }
            candidates.randomOrNull() ?: (s.queueIndex + 1)
        } else s.queueIndex + 1

        webServer.addLog("PLR", "advance → idx=$nextIdx / ${s.queue.size}")
        if (nextIdx >= s.queue.size) {
            if (s.repeatMode == RepeatMode.All) { playQueueItem(0); return }
            // Autoplay OFF → stop at the end of the queue instead of continuing with recommendations.
            if (!_state.value.autoplayEnabled) {
                webServer.addLog("ADV", "queue exhausted + autoplay off — stopping")
                _state.update { it.copy(isPlaying = false) }
                return
            }
            // Queue exhausted — fetch related songs and continue (Autoplay ∞)
            val lastSong = s.queue.lastOrNull()
            if (lastSong != null) {
                viewModelScope.launch {
                    val related = repo.getRelatedSongs(lastSong.id).getOrDefault(emptyList())
                    if (related.isNotEmpty()) {
                        _state.update { it.copy(queue = it.queue + related) }
                        playQueueItem(nextIdx)
                    }
                }
            }
            return
        }
        playQueueItem(nextIdx)
    }

    fun toggleShuffle() {
        _state.update { s ->
            if (s.isShuffled) {
                // Turning off: restore original order, keep current song position
                val restored = if (s.originalQueue.isNotEmpty()) s.originalQueue else s.queue
                val currentSongId = s.currentSong?.id
                val newIdx = restored.indexOfFirst { it.id == currentSongId }.coerceAtLeast(s.queueIndex)
                s.copy(isShuffled = false, queue = restored, queueIndex = newIdx, originalQueue = emptyList())
            } else {
                // Turning on: save original, shuffle remaining
                val before = s.queue.subList(0, s.queueIndex + 1)
                val after  = s.queue.subList(s.queueIndex + 1, s.queue.size).shuffled()
                s.copy(isShuffled = true, originalQueue = s.queue, queue = before + after)
            }
        }
        // Remembered globally: the next album/playlist/video list starts in this shuffle state too.
        prefs.edit { putBoolean("shuffle_on", _state.value.isShuffled) }
    }
    fun toggleRepeat() {
        _state.update { it.copy(repeatMode = when (it.repeatMode) {
            RepeatMode.Off -> RepeatMode.All
            RepeatMode.All -> RepeatMode.One
            RepeatMode.One -> RepeatMode.Off
        })}
        // Remembered globally across playlists, albums and music videos.
        prefs.edit { putString("repeat_mode", _state.value.repeatMode.name) }
    }

    /** The persisted global repeat mode; defaults Off. Applied at startup and to every new list. */
    private fun repeatFromPrefs(): RepeatMode = when (prefs.getString("repeat_mode", null)) {
        "All" -> RepeatMode.All
        "One" -> RepeatMode.One
        else  -> RepeatMode.Off
    }

    // ── Downloaded-media cache cap (Dev → Storage) ──────────────────────────
    val cacheCapBytes: kotlinx.coroutines.flow.StateFlow<Long> = cachePrefs.capBytes
    fun currentCacheBytes(): Long = com.applemusicktv.util.MediaCacheManager.currentBytes(context)
    fun stepCacheCap(dir: Int) {
        val opts = com.applemusicktv.data.CachePreferences.OPTIONS
        val cur = opts.indexOfFirst { it == cachePrefs.getCap() }.let { if (it < 0) 3 else it }
        val next = opts[(cur + dir).coerceIn(0, opts.lastIndex)]
        cachePrefs.setCap(next)
        // Apply now so lowering the cap frees space immediately, not at the next decrypt.
        com.applemusicktv.util.MediaCacheManager.trim(context, next)
    }
    // ── Motion artwork quality (Dev → Playback) ────────────────────────────
    val motionQuality: kotlinx.coroutines.flow.StateFlow<String> = motionQualityPrefs.quality
    fun stepMotionQuality(dir: Int) {
        val opts = com.applemusicktv.data.MotionQualityPreferences.OPTIONS
        val cur = opts.indexOf(motionQualityPrefs.getQuality()).let { if (it < 0) 1 else it }
        motionQualityPrefs.setQuality(opts[(cur + dir).coerceIn(0, opts.lastIndex)])
    }

    fun setSleepTimer(minutes: Int) { _state.update { it.copy(sleepTimerEndsAt = System.currentTimeMillis() + minutes * 60_000L, sleepAfterSong = false) } }
    fun setSleepAfterSong() { _state.update { it.copy(sleepAfterSong = true, sleepTimerEndsAt = null) } }
    fun cancelSleepTimer() { _state.update { it.copy(sleepTimerEndsAt = null, sleepAfterSong = false) } }
    fun dismissMutExpired() { _state.update { it.copy(mutExpired = false) } }
    // Calm / Normal / Strong / Crazy — the multiplier applied to beat energy AND the orb bands, so it
    // drives how hard both Dynamic and Projector react.
    private val intensitySteps = floatArrayOf(0.55f, 1.0f, 2.0f, 3.5f)

    fun cycleBeatIntensity() = stepBeatIntensity(1)

    fun stepBeatIntensity(dir: Int) {
        val cur = intensitySteps.indexOfFirst { kotlin.math.abs(it - _state.value.beatIntensity) < 0.05f }.let { if (it < 0) 1 else it }
        val next = intensitySteps[(cur + dir).coerceIn(0, intensitySteps.lastIndex)]
        _state.update { it.copy(beatIntensity = next) }
        // Remembered per background mode (Dynamic vs Projector).
        prefs.edit { putFloat(intensityKey(_state.value.nowPlayingBackground), next) }
    }

    fun toggleCrossfade() {
        val next = !_state.value.crossfadeEnabled
        _state.update { it.copy(crossfadeEnabled = next) }
        prefs.edit { putBoolean("crossfade_enabled", next) }
    }

    /**
     * Hard stop for a real app exit (the "Exit" confirmation). `moveTaskToBack`/`finish` alone leave
     * this ViewModel — and its ExoPlayer — alive in the background, so the audio kept playing; stop
     * the output explicitly so exiting actually stops the music.
     */
    fun stopPlayback() {
        reportStopCurrent()
        player.pause()
        player.stop()
        _state.update { it.copy(isPlaying = false) }
        beatAnalyzer.resetBeat()
    }

    /** Cycle the Now Playing backdrop: Dynamic → Projector → Black → Dynamic (dir = +1 / -1). */
    /** Intensity is remembered PER background mode (Dynamic vs Projector); Black has no orbs. */
    private fun intensityKey(mode: NowPlayingBackground): String =
        if (mode == NowPlayingBackground.PROJECTOR) "intensity_projector" else "intensity_dynamic"

    fun stepNowPlayingBackground(dir: Int) {
        val modes = NowPlayingBackground.entries
        val cur = _state.value.nowPlayingBackground.ordinal
        val next = modes[((cur + dir) % modes.size + modes.size) % modes.size]
        // Swap in the intensity remembered for the mode we're switching to.
        val nextIntensity = prefs.getFloat(intensityKey(next), 1.0f)
        _state.update { it.copy(nowPlayingBackground = next, beatIntensity = nextIntensity) }
        prefs.edit { putString("np_background", next.name) }
    }

    fun stepOrbSpeed(dir: Int) {
        val steps = floatArrayOf(0.6f, 1.0f, 1.6f)
        val cur = steps.indexOfFirst { kotlin.math.abs(it - _state.value.orbSpeed) < 0.05f }.let { if (it < 0) 1 else it }
        val next = steps[(cur + dir).coerceIn(0, steps.lastIndex)]
        _state.update { it.copy(orbSpeed = next) }
        prefs.edit { putFloat("orb_speed", next) }
    }

    fun stepLyricsScale(dir: Int) {
        val steps = floatArrayOf(1.0f, 1.25f, 1.6f, 2.0f)
        val cur = steps.indexOfFirst { kotlin.math.abs(it - _state.value.lyricsScale) < 0.05f }.let { if (it < 0) 1 else it }
        val next = steps[(cur + dir).coerceIn(0, steps.lastIndex)]
        _state.update { it.copy(lyricsScale = next) }
        prefs.edit { putFloat("lyrics_scale", next) }
    }

    fun toggleArtworkRounded() {
        val next = !_state.value.artworkRounded
        _state.update { it.copy(artworkRounded = next) }
        prefs.edit { putBoolean("artwork_rounded", next) }
    }

    fun toggleReduceMotion() {
        val next = !_state.value.reduceMotion
        _state.update { it.copy(reduceMotion = next) }
        prefs.edit { putBoolean("reduce_motion", next) }
    }

    fun toggleLowPowerMode() {
        val next = !_state.value.lowPowerMode
        _state.update { it.copy(lowPowerMode = next) }
        prefs.edit { putBoolean("low_power", next) }
    }

    fun toggleVolumeLeveling() {
        val next = !_state.value.volumeLeveling
        com.applemusicktv.media.GainProcessor.enabled = next
        _state.update { it.copy(volumeLeveling = next) }
        prefs.edit { putBoolean("volume_leveling", next) }
    }

    /** Loudness Cap — a flat, universal trim on anything that isn't the REQUESTED tier (NOT a
     *  per-track measurement, unlike Volume Leveling above): keeps a fallback (Atmos → Lossless →
     *  AAC) from suddenly jumping louder. See the LUFS note on [com.applemusicktv.media.GainProcessor]. */
    fun toggleLoudnessCap() {
        val next = !_state.value.loudnessCap
        com.applemusicktv.media.GainProcessor.capEnabled = next
        _state.update { it.copy(loudnessCap = next) }
        prefs.edit { putBoolean("loudness_cap", next) }
    }

    /** Is `served` (the detected FMT codec label) the tier the user actually asked for — Atmos,
     *  or whichever of Hi-Res/Lossless is the top one they enabled when Atmos is off — rather than
     *  a fallback to something lower? Drives [com.applemusicktv.media.GainProcessor.referenceTierNow]
     *  for Loudness Cap. No quality tier requested at all (plain AAC) → nothing to fall back FROM,
     *  so always "reference" (never capped). */
    private fun isReferenceTier(served: String): Boolean = when (standalonePrefs.requestedQuality()) {
        "atmos"  -> served == "Atmos"
        "hi-res" -> served == "Hi-Res"
        "alac"   -> served == "Lossless"
        else     -> true
    }

    fun toggleScreensaverKeepBackground() {
        val next = !_state.value.screensaverKeepBackground
        _state.update { it.copy(screensaverKeepBackground = next) }
        prefs.edit { putBoolean("screensaver_keep_bg", next) }
    }

    fun toggleNowPlayingInfo() {
        val next = !_state.value.showNowPlayingInfo
        _state.update { it.copy(showNowPlayingInfo = next) }
        prefs.edit { putBoolean("np_info", next) }
    }

    fun toggleMediaNotification() {
        val next = !_state.value.mediaNotification
        _state.update { it.copy(mediaNotification = next) }
        prefs.edit { putBoolean("media_notification", next) }
        if (!next) stopNotification()   // take it down immediately when turned off
    }

    fun toggleMotionArtwork() {
        val next = !_state.value.motionArtworkEnabled
        _state.update { it.copy(motionArtworkEnabled = next, motionUrl = if (next) it.motionUrl else null) }
        prefs.edit { putBoolean("motion_art", next) }
        // Fetch it now if we just turned it on mid-song; clearing above handles turning it off.
        if (next) _state.value.currentSong?.let { loadMotion(it.id) }
    }

    private val screensaverSteps = listOf(0, 1, 2, 5, 10, 20, 30, 60, 120)

    /** Cycle the screensaver idle timeout: Off → 1 → 2 → 5 → 10 → 20 → 30 → Off. */
    fun cycleScreensaverTimeout() = stepScreensaverTimeout(1)

    /** Step the screensaver idle timeout through [screensaverSteps] (dir = +1 / -1). */
    fun stepScreensaverTimeout(dir: Int) {
        val cur = screensaverSteps.indexOf(_state.value.screensaverTimeoutMin).coerceAtLeast(0)
        val next = screensaverSteps[(cur + dir).coerceIn(0, screensaverSteps.lastIndex)]
        _state.update { it.copy(screensaverTimeoutMin = next) }
        prefs.edit { putInt("screensaver_min", next) }
    }

    // Set on every track change; holds the UI clock at 0:00 until the NEW item is actually
    // playing, so the poll loop can't push the outgoing song's elapsed/duration through the
    // window while the standalone source is still building.
    @Volatile private var awaitingSongStart: String? = null

    private fun playQueueItem(idx: Int, skipFadeIn: Boolean = false, userOpened: Boolean = false) {
        ensureMainPlayer()      // leaving live radio → restore the FFmpeg-preferring player
        if (_state.value.isLiveRadio) _state.update { it.copy(isLiveRadio = false) }
        pendingRestore = null   // any real queue action supersedes a deferred restore
        val q = _state.value.queue
        if (q.isEmpty() || idx !in q.indices) {
            webServer.addLog("PLR", "playQueueItem idx=$idx out of bounds (size=${q.size}) — stopping")
            return
        }
        // This song (about to be current) and the one right after it (N+1) are the only native
        // acquires worth running now — anything else in flight is for a song already skipped past.
        abortStaleNativeAcquires(setOfNotNull(q[idx].id, q.getOrNull(idx + 1)?.id))
        beatAnalyzer.resetBeat(); mainProc?.resetBeat()
        crossfadeSkipSongId = null
        crossfadeAbortPair = null; crossfadeAbortCount = 0; crossfadeLastAbortMs = 0L
        crossfadePlainFallbackPair = null; crossfadePlainAttempted = false
        songEnergyPeak = 0f           // fresh track → reset AutoMix dynamic energy tracking
        forceMixNow = false
        com.applemusicktv.media.VocalAttenuationProcessor.allowed = q.getOrNull(idx)?.isVocalAttenuationAllowed ?: true
        mainVocal?.trackAllowed = q.getOrNull(idx)?.isVocalAttenuationAllowed ?: true
        applySing()                   // re-apply Sing enable against current Low Power state
        catalogRetriedSongId = null   // fresh selection → allow a new catalog on-device retry
        _state.update { it.copy(servedCodec = "") }   // stale quality badge must not outlive its track
        mainGain?.referenceTierNow = false
        lastFormatLoggedFor = ""
        proxyFailedSongId = null; standaloneFailedSongId = null   // fresh selection → allow a new fallback attempt
        // Cancel any in-progress crossfade — AND tear down the incoming crossfade player.
        // cfExo is built at volume 0 and play()ed immediately to pre-buffer, so cancelling
        // only the fade job leaves it running: the old `player` then starts this new
        // selection while cfExo keeps playing the previous crossfade target → two songs at
        // once. Releasing it here is the same cleanup the fade-cancel paths already do.
        fadeJob?.cancel()
        crossfadeInProgress = false
        crossfadeExo?.let { cfExoErrListener?.let { l -> it.removeListener(l) }; try { it.stop(); it.release() } catch (_: Exception) {} }
        crossfadeExo = null; cfExoErrListener = null
        // AutoMix: a user-driven selection cancels any pending tempo-glide, and the reused player must
        // not inherit a crossfade's ≤8% speed. (No-op when AutoMix never ran — speed is already 1×.)
        amSpeedPlayer = null; amResample = false
        runCatching { if (player.playbackParameters.speed != 1f) player.setPlaybackParameters(androidx.media3.common.PlaybackParameters(1f)) }

        val song = q[idx]
        if (song.id in unavailableSongIds) {
            webServer.addLog("PLR", "skipping known-unavailable ${song.title}")
            if (idx + 1 < q.size) playQueueItem(idx + 1, skipFadeIn) 
            return
        }
        // Music video in the queue → hand it to the video player; the audio engine idles.
        if (song.isMusicVideo) {
            webServer.addLog("PLR", "playQueueItem idx=$idx VIDEO ${song.title}")
            player.pause()
            awaitingSongStart = null
            _state.update { it.copy(currentSong = song, song = song, queueIndex = idx, lyrics = emptyList(), motionUrl = null, progressMs = 0L) }
            saveState()
            _videoRequest.value = VideoRequest(song, autoOpen = userOpened)
            return
        }
        _videoRequest.value = null   // audio item → dismiss any active video

        val full = _state.value.isFullStream
        val standalone = full && useStandalone() && song.id !in proxyOnlySongIds
        val uri = if (full) repo.streamUrl(song.id) else (song.previewUrl ?: repo.streamUrl(song.id))
        webServer.addLog("PLR", "playQueueItem idx=$idx song=${song.title}${if (standalone) " [standalone]" else ""}")
        awaitingSongStart = song.id
        mainGain?.assignedTrackKey = song.id   // per-track volume-leveling memory (this deck's key)
        _state.update { it.copy(currentSong = song, song = song, queueIndex = idx, lyrics = lyricsCache[song.id] ?: emptyList(), motionUrl = null, progressMs = 0L, crossfadeActive = false) }
        saveState()
        beginReport(song)   // Apple listening history: STOP previous (flush) + START this one
        prefetchAudioFeatures(song)   // outgoing BPM for the next fade's tempo-lock + Get Info
        player.repeatMode = Player.REPEAT_MODE_OFF
        // Silence the outgoing track immediately on selection — building a standalone
        // source (webPlayback + decrypt) takes a beat, and the old song shouldn't keep
        // playing under it. The loading ring covers the gap.
        player.pause()
        // Volume/play/fade must run AFTER the media source is set, or we start and
        // fade in whatever was loaded before.
        fun startPlayback() {
            // No fade-in when starting a track — play it at full volume straight away.
            // (The end-of-song crossfade is separate; this only killed the per-song ramp.)
            player.volume = 1f
            player.play()
        }
        val myGen = ++playGen
        if (standalone) {
            usingStandalone = true
            // The on-device decrypt can take 10–20s. Pausing isn't enough: the OLD track's media item
            // is still loaded, so pressing Play during the build resumed the previous song (and its
            // position) under the new song's title/lyrics. Clear it so there's nothing to resume, and
            // show the loading ring until the new source is prepared.
            player.clearMediaItems()
            _state.update { it.copy(isLoading = true) }
            viewModelScope.launch {
                val src = buildStandaloneSource(song)
                // Superseded by a newer selection while we were decrypting — drop it so
                // the skipped-over song never briefly plays.
                if (myGen != playGen) return@launch
                if (src != null) {
                    player.setMediaSource(src)
                    player.prepare()
                    standaloneFailures = 0
                    _state.update { it.copy(standaloneActive = true) }
                    startPlayback()
                } else if (serverPrefs.serverReachable) {
                    // On-device build failed but a proxy is up — let it serve the track.
                    Log.w("AMSA", "standalone null, falling back to proxy for ${song.title}")
                    player.setMediaItem(buildMediaItem(song, uri))
                    player.prepare()
                    _state.update { it.copy(standaloneActive = false) }
                    startPlayback()
                } else {
                    // No proxy AND on-device failed. Don't set the dead proxy URL — it just
                    // hangs 60s on a SocketTimeout. Surface it and stop so it's obvious.
                    Log.e("AMSA", "can't play ${song.title}: on-device build failed and no server reachable")
                    _state.update { it.copy(standaloneActive = false, isLoading = false) }
                    toast("Can't play \"${song.title}\" — no server and on-device failed")
                }
            }
        } else {
            usingStandalone = false
            _state.update { it.copy(standaloneActive = false) }
            player.setMediaItem(buildMediaItem(song, uri))
            player.prepare()
            startPlayback()
        }
        preloadedForSongId = null
        if (full) loadLyrics(song.id)
        loadMotion(song.id)
        _state.value.queue.getOrNull(_state.value.queueIndex + 1)?.takeIf { !it.isMusicVideo }?.let { prefetchLyrics(it) }
        if (song.artistId == null || song.albumId == null) enrichSongIds(song.id)
        // Prefetch N+1 immediately so it's cached well before crossfade. Under Repeat
        // All the last track's "next" is index 0, so warm that instead of nothing.
        val nextSong = (_state.value.userQueue.firstOrNull()
            ?: q.getOrNull(idx + 1)
            ?: q.firstOrNull().takeIf { _state.value.repeatMode == RepeatMode.All && q.size > 1 })
        // Wait for THIS song to be playable before warming the next one. Firing both at
        // once splits the WAN download and the song you're waiting on lands last — a
        // skip used to queue up four concurrent decrypts and take 30s+. Cancelled on
        // the next playQueueItem, so hammering skip only ever warms the song you land on.
        // Persist the song change right away rather than waiting up to 10s for the
        // ticker — that window is what let a restore come back on a previous track.
        lastAutoSaveMs = System.currentTimeMillis()
        saveState()
        prefetchJob?.cancel()
        // Prefetch N+1 in BOTH modes. Standalone was excluded before, which is why the
        // crossfade partner was always cold and crossfade/skip felt broken — now
        // prefetchSong warms the in-app decrypt cache for the next song.
        if (full && nextSong != null) {
            prefetchLyrics(nextSong)   // warm lyrics now — cheap, independent of the audio decrypt
            prefetchJob = viewModelScope.launch {
                val deadline = System.currentTimeMillis() + 60_000
                while (player.playbackState != Player.STATE_READY &&
                       System.currentTimeMillis() < deadline) {
                    delay(300)
                }
                if (player.playbackState != Player.STATE_READY) {
                    webServer.addLog("PRE", "prefetch N+1 abandoned — ${song.title} never became ready")
                    return@launch
                }
                preloadedForSongId = nextSong.id
                webServer.addLog("PRE", "prefetch N+1 song=${nextSong.title}")
                prefetchSong(nextSong)
            }
        } else {
            webServer.addLog("PRE", "prefetch N+1 skip — full=$full nextSong=${nextSong?.title}")
        }
    }

    fun playSong(album: Album) {
        val song = Song(id = album.id, title = album.title, artistName = album.artistName,
            artworkUrl = album.artworkUrl, artworkBgColor = album.artworkBgColor,
            durationMs = 0, albumName = "", previewUrl = null)
        playSong(song)
    }

    fun playSong(song: Song, useFullStream: Boolean = hasMUT()) {
        usingStandalone = false
        lastErrorKey = null
        hasPlayedSomething = true
        reportContainerGlobalId = null; reportContainerLibraryId = null; reportFeatureName = null
        // Per-track Sing gate (parity with playQueueItem): without this the previous
        // track's isVocalAttenuationAllowed leaked into single-song playback.
        com.applemusicktv.media.VocalAttenuationProcessor.allowed = song.isVocalAttenuationAllowed
        mainVocal?.trackAllowed = song.isVocalAttenuationAllowed
        _state.update { it.copy(currentSong = song, song = song, queue = listOf(song), userQueue = emptyList(), queueIndex = 0, lyrics = emptyList(), isFullStream = useFullStream, motionUrl = null) }
        beginReport(song)
        if (useFullStream && useStandalone() && song.id !in proxyOnlySongIds && !song.isMusicVideo) {
            // Single-song path (deeplink/search): standalone first, like playQueueItem.
            // Native lossless prefetches in the background inside buildStandaloneSource;
            // MUT AAC decrypt plays now. Proxy only if on-device build fails.
            usingStandalone = true
            player.pause(); player.clearMediaItems()
            val g = ++playGen
            viewModelScope.launch {
                val src = buildStandaloneSource(song)
                if (g != playGen) return@launch
                if (src != null) {
                    player.setMediaSource(src); player.prepare(); player.play()
                } else {
                    usingStandalone = false
                    player.setMediaItem(buildMediaItem(song, repo.streamUrl(song.id)))
                    player.prepare(); player.play()
                }
            }
        } else {
            val uri = if (useFullStream) repo.streamUrl(song.id) else (song.previewUrl ?: repo.streamUrl(song.id))
            player.setMediaItem(buildMediaItem(song, uri))
            player.prepare()
            player.play()
        }
        if (useFullStream) loadLyrics(song.id)
        loadMotion(song.id)
        _state.value.queue.getOrNull(_state.value.queueIndex + 1)?.takeIf { !it.isMusicVideo }?.let { prefetchLyrics(it) }
        if (song.artistId == null || song.albumId == null) enrichSongIds(song.id)
    }

    /** Play a shelf of video DTOs (music-videos / interviews) in the video player. */
    fun playVideos(dtos: List<com.applemusicktv.data.network.SongDto>, startIndex: Int = 0) =
        playAlbum(dtos.map(repo::songFromDto), startIndex)

    // shuffle defaults to the remembered global toggle, so opening any album / playlist / video list
    // honours the last shuffle choice. Callers that force it (e.g. Shuffle-play) still pass true.
    fun playAlbum(
        songs: List<Song>, startIndex: Int = 0, useFullStream: Boolean = hasMUT(), shuffle: Boolean = _state.value.isShuffled,
        containerGlobalId: String? = null, containerLibraryId: String? = null, featureName: String? = null,
    ) {
        if (songs.isEmpty()) return
        // Play-reporting context: a playlist queue reports its container; every other
        // playAlbum caller (album/artist/search) passes nothing and clears it.
        reportContainerGlobalId = containerGlobalId
        reportContainerLibraryId = containerLibraryId
        reportFeatureName = featureName
        val stack = Thread.currentThread().stackTrace
        val callers = (3..7).mapNotNull { stack.getOrNull(it) }.joinToString(" ← ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        webServer.addLog("PLR", "playAlbum size=${songs.size} idx=$startIndex shuffle=$shuffle << $callers")
        usingStandalone = false
        lastErrorKey = null
        hasPlayedSomething = true
        val idx = startIndex.coerceIn(0, songs.lastIndex)
        val queue = if (shuffle) {
            val first = songs[idx]
            listOf(first) + songs.filterIndexed { i, _ -> i != idx }.shuffled()
        } else songs
        val queueIdx = if (shuffle) 0 else idx
        // Starting a fresh list clears any Play Next / Add to Queue items — they belonged to the
        // previous session. (A cold-start RESTORE plays via pendingRestore, not here, so the
        // persisted userQueue still survives an app reopen.)
        _state.update { it.copy(queue = queue, userQueue = emptyList(), isFullStream = useFullStream, isShuffled = shuffle, originalQueue = if (shuffle) songs else emptyList()) }
        // User explicitly started this list → a video here should open fullscreen Now Playing.
        playQueueItem(queueIdx, userOpened = true)
    }

    fun shufflePlayPlaylist(playlistId: String) = viewModelScope.launch {
        val tracks = repo.getPlaylistTracks(playlistId).getOrDefault(emptyList())
        if (tracks.isNotEmpty()) playAlbum(
            tracks, startIndex = tracks.indices.random(), shuffle = true,
            containerGlobalId = playlistId.takeIf { it.startsWith("pl.") },
            containerLibraryId = playlistId.takeIf { it.startsWith("p.") },
            featureName = "playlist_detail",
        )
    }

    /** Temp: dump a personalized ra.* station's payload to logcat (tag StationProbe). */
    fun probeStation(id: String) = viewModelScope.launch { repo.probeStation(id) }

    // ── Library writes ──────────────────────────────────────────────────
    fun addToLibrary(song: com.applemusicktv.data.model.Song) = viewModelScope.launch {
        repo.addToLibrary(song)
            .onSuccess { toast("Added \"${song.title}\" to Library") }
            .onFailure { toast("Couldn't add to Library") }
    }

    /** Editable library playlists for the "Add to Playlist" picker. */
    suspend fun editablePlaylists() = repo.getLibraryPlaylists(limit = 100).getOrDefault(emptyList())

    fun addToPlaylist(playlistId: String, playlistName: String, song: com.applemusicktv.data.model.Song) = viewModelScope.launch {
        repo.addToPlaylist(playlistId, song)
            .onSuccess { toast("Added to \"$playlistName\"") }
            .onFailure { e -> android.util.Log.w("AMAddToPl", "add failed", e); toast("Couldn't add: ${e.message?.take(80) ?: "unknown"}") }
    }

    fun playStation(stationId: String, stationArt: String? = null) {
        // Apple's LIVE radio stations (fixed set) stream a live Widevine HLS feed via /play/assets,
        // not a next-tracks song queue — route them to the live path.
        if (stationId in LIVE_STATION_IDS) { playLiveStation(stationId, stationArt); return }
        viewModelScope.launch {
            val songs = repo.getStationTracks(stationId).getOrDefault(emptyList())
            if (songs.isNotEmpty()) { playAlbum(songs); return@launch }
            // Radio-SHOW episodes / talk shows are `stations` too but have no next-tracks queue, and
            // their on-demand asset needs the live Widevine license that currently 500s (errorCode
            // -1003, see LiveRadioDrmCallback). Routing them to the live path just failed and showed
            // the track as "Apple Music Radio" — so surface an honest message instead of a dead play.
            toast("This radio show can't be played yet")
        }
    }

    /** "Create Station" from a song — Apple exposes a per-song radio whose id is `ra.{catalogId}`
     *  (verified: song 6799279367 → station ra.6799279367). Library ids resolve to catalog first. */
    fun createSongStation(song: com.applemusicktv.data.model.Song) = viewModelScope.launch {
        val catId = if (song.id.startsWith("i."))
            appleClient.resolveCatalogFor(song.id, mutPrefs.getMUT())
        else song.id.filter { it.isDigit() }.ifEmpty { song.id }
        if (catId.isNullOrEmpty()) { toast("Can't start a station for \"${song.title}\""); return@launch }
        toast("Starting \"${song.title}\" station")
        playStation("ra.$catId")
    }

    /** Genre station — shuffled top songs for the genre, played standalone. */
    fun playGenreStation(genreId: String) = viewModelScope.launch {
        val songs = repo.getGenreStation(genreId).getOrDefault(emptyList())
        if (songs.isNotEmpty()) playAlbum(songs, shuffle = true)
    }

    /** Plain internet-radio stream player. Radio UI is currently hidden — kept only so
     *  RadioScreen still compiles. No ICY song-identification. */
    @OptIn(UnstableApi::class)
    fun playInternetRadio(name: String, streamUrl: String, subtitle: String = "Internet Radio", logoUrl: String? = null) {
        usingStandalone = false
        lastErrorKey = null
        prefetchJob?.cancel()
        val fakeSong = com.applemusicktv.data.model.Song(
            id = "radio:$streamUrl", title = name, artistName = subtitle,
            albumName = "", durationMs = 0L, artworkUrl = logoUrl, artworkBgColor = null,
            previewUrl = null, hasLyrics = false,
        )
        _state.update { it.copy(queue = listOf(fakeSong), currentSong = fakeSong, song = fakeSong, queueIndex = 0, lyrics = emptyList(), isFullStream = true, motionUrl = null, isLiveRadio = true, userQueue = emptyList()) }
        player.setMediaItem(buildMediaItem(fakeSong, streamUrl))
        player.prepare()
        player.volume = 1f
        player.play()
        startRadioIdentify(streamUrl, name, subtitle, logoUrl)
    }

    private var radioIdentifyJob: kotlinx.coroutines.Job? = null
    /** Continuously poll Shazam (proxy) for the song on an internet-radio stream. On a hit, fold the
     *  song into Now Playing; on a miss (ads/talk/quiet), fall back to showing the station itself.
     *  Keyed on the stream id so switching stations cancels the old loop. */
    private fun startRadioIdentify(streamUrl: String, stationName: String, stationSub: String, stationArt: String?) {
        radioIdentifyJob?.cancel()
        val baseId = "radio:$streamUrl"
        radioIdentifyJob = viewModelScope.launch {
            var lastShownTitle: String? = null
            while (_state.value.isLiveRadio && _state.value.currentSong?.id == baseId) {
                // Only identify while actually playing — pausing the radio pauses the search too.
                if (!_state.value.isPlaying) { kotlinx.coroutines.delay(2_000); continue }
                val id = runCatching { repo.identifyStream(streamUrl) }.getOrNull()
                if (_state.value.currentSong?.id != baseId) break
                val title = id?.title?.takeIf { it.isNotBlank() }
                android.util.Log.i("AMRadioID", "identify '$stationName' -> ${title ?: "(none)"} / ${id?.artist ?: ""}")
                val cur = _state.value.currentSong ?: break
                val updated = if (title != null) {
                    cur.copy(title = title, artistName = id?.artist?.takeIf { it.isNotBlank() } ?: stationName,
                        albumName = stationName, artworkUrl = id?.artwork ?: stationArt)
                } else {
                    // Nothing found → show the station (name/logo), not a stale song.
                    cur.copy(title = stationName, artistName = stationSub, albumName = "", artworkUrl = stationArt)
                }
                if (title != lastShownTitle || title == null) {
                    _state.update { it.copy(currentSong = updated, song = updated, queue = listOf(updated)) }
                    lastShownTitle = title
                }
                kotlinx.coroutines.delay(if (title != null) 20_000 else 8_000)
            }
        }
    }

    /** In-band timed metadata from the live radio stream. Apple ships the current track as ID3
     *  frames inside each CMAF segment: TIT2 title, TPE1 artist, TALB album, and WXXX artwork URLs
     *  (390px + 1400px). Fires every segment, so only push a state update when the track changes. */
    @OptIn(UnstableApi::class)
    private fun onRadioMetadata(metadata: androidx.media3.common.Metadata) {
        if (!radioActive) return
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var art: String? = null
        var adamId: String? = null
        for (i in 0 until metadata.length()) {
            when (val e = metadata.get(i)) {
                is androidx.media3.extractor.metadata.id3.TextInformationFrame -> {
                    val v = e.values.firstOrNull()
                    when (e.id) {
                        "TIT2", "TT2" -> title = v
                        "TPE1", "TP1" -> artist = v
                        "TALB", "TAL" -> album = v
                    }
                }
                is androidx.media3.extractor.metadata.id3.UrlLinkFrame ->
                    if (e.id == "WXXX") { if (art == null || e.url.contains("1400")) art = e.url }
                is androidx.media3.extractor.metadata.id3.PrivFrame ->
                    if (e.owner == "com.apple.radio.adamid") {
                        // The PRIV blob is NOT a single clean id — filtering ALL digits concatenated every
                        // id in the frame into one 600-char mega-number, which became currentSong.id and
                        // made Apple 500 on add-to-playlist ("Unable to update tracks"). Take only the FIRST
                        // run of digits, and accept it only at a plausible catalog-id length (≤12); anything
                        // longer is a multi-id blob we can't split, so leave the id untouched.
                        val firstRun = Regex("\\d+").find(String(e.privateData, Charsets.US_ASCII))?.value
                        adamId = firstRun?.takeIf { it.length in 6..12 }
                    }
            }
        }
        Log.i("AMRadio", "metadata title=$title artist=$artist radioActive=$radioActive cur=${_state.value.currentSong?.title}")
        if (title == null && artist == null) return   // a jingle/ping has no track frames
        val cur = _state.value.currentSong
        if (cur != null && cur.title == title && cur.artistName == artist) return  // unchanged
        _state.update {
            val c = it.currentSong ?: return@update it
            val s = c.copy(
                id = adamId ?: c.id,
                title = title ?: c.title,
                artistName = artist ?: c.artistName,
                albumName = album ?: c.albumName,
                artworkUrl = art ?: c.artworkUrl,
            )
            it.copy(currentSong = s, song = s, queue = listOf(s), motionUrl = null)
        }
    }

    fun playLiveStation(stationId: String, stationArt: String? = null) = viewModelScope.launch {
        val info = repo.getStationStream(stationId).getOrNull() ?: return@launch
        val url = info.liveStreamUrl ?: return@launch
        Log.d("PlayerVM", "playLiveStation id=$stationId url=${url.take(80)} keyUri=${info.drmKeyUri?.take(40)}")
        usingStandalone = false
        lastErrorKey = null
        val art = stationArt ?: radioStationArt
        radioStationArt = art
        radioStationId = stationId
        val fakeSong = com.applemusicktv.data.model.Song(
            id = stationId, title = "Apple Music Radio", artistName = "Apple Music",
            albumName = "", durationMs = 0L, artworkUrl = art, artworkBgColor = null,
            previewUrl = null, hasLyrics = false,
        )
        _state.update { it.copy(queue = listOf(fakeSong), currentSong = fakeSong, song = fakeSong, queueIndex = 0, lyrics = emptyList(), isFullStream = true, motionUrl = null, isLiveRadio = true, userQueue = emptyList(), radioStationArt = art) }
        hasPlayedSomething = true
        // Persist the station right away so a cold reopen restores it into Now Playing (and press-play
        // relaunches it) instead of the last SONG played before radio. saveState normally fires on song
        // change / the play ticker, but the live-radio player doesn't drive those the same way.
        saveState()

        // Live radio uses a STANDARD Widevine proxy (raw challenge → raw license) at Apple's
        // linear.tv key server — NOT the song `acquireWebPlaybackLicense` JSON wrapper. So the
        // built-in HttpMediaDrmCallback is the right callback; we only add the auth headers.
        val keyUri = info.drmKeyUri
        if (keyUri != null) {
            try {
                // Secure Widevine AAC needs the MediaCodec-only player (FFmpeg can't decode it).
                if (!radioActive) { swapPlayer { buildRadioExoPlayer() }; radioActive = true }
                val bearer = appleClient.getBearer()
                val mut = mutPrefs.getMUT()
                val drmCallback = com.applemusicktv.media.LiveRadioDrmCallback(
                    keyUri = keyUri, bearer = bearer, mut = mut,
                    adamId = info.adamId ?: stationId.removePrefix("ra."),
                    wvKeyUri = info.wvKeyUri ?: "",
                )
                val drmManager = DefaultDrmSessionManager.Builder()
                    .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                    .setMultiSession(false)
                    .build(drmCallback)
                val mediaSource = androidx.media3.exoplayer.hls.HlsMediaSource.Factory(
                    androidx.media3.datasource.DefaultHttpDataSource.Factory()
                )
                    .setDrmSessionManagerProvider { drmManager }
                    .createMediaSource(buildMediaItem(fakeSong, url))
                player.setMediaSource(mediaSource)
                player.prepare()
                player.play()
                return@launch
            } catch (e: Exception) {
                Log.e("PlayerVM", "Live station DRM failed: ${e.message}")
            }
        }
        // No DRM key or DRM failed — try plain HLS
        player.setMediaItem(buildMediaItem(fakeSong, url))
        player.prepare()
        player.play()
    }

    /**
     * Widevine media source for on-device playback. Suspends on a network round-trip
     * (bearer + webPlayback), so callers must await it before touching play() —
     * fire-and-forget here meant the PREVIOUS track kept playing and faded back in
     * while the UI already showed the new one. Returns null if standalone can't run;
     * the caller falls back to the proxy URL.
     */
    @OptIn(UnstableApi::class)
    private suspend fun buildStandaloneSource(song: Song): androidx.media3.exoplayer.source.MediaSource? {
        // Offline lossless/Atmos: a cleared file fetched via the proxy earlier.
        localLosslessFile(song)?.let { local ->
            local.setLastModified(System.currentTimeMillis())   // LRU touch for cache enforcement
            webServer.addLog("STANDALONE", "local lossless file ${local.name} for ${song.title}")
            return DefaultMediaSourceFactory(context).createMediaSource(buildMediaItem(song, android.net.Uri.fromFile(local).toString()))
        }
        // Native lossless (Kotlin Hiro port): quality requested + on-device session →
        // acquire ALAC/Atmos in the background. This play waits for the file before
        // starting: toggle ON waits until it's ready (60s safety cap), OFF gives it 5s.
        // Either way it starts from the file if it lands in time — no mid-track restart.
        val bestDeferred = acquireNativeLosslessDeferred(song)
        if (bestDeferred != null) {
            val waitMs = if (standalonePrefs.loadBestFirst()) 60_000L else 5_000L
            webServer.addLog("HIRODL", "best-first: waiting up to ${waitMs}ms for highest quality for ${song.title}…")
            val ready = kotlinx.coroutines.withTimeoutOrNull(waitMs) { bestDeferred.await() } ?: false
            if (ready) {
                localLosslessFile(song)?.let { local ->
                    webServer.addLog("STANDALONE", "local lossless file ${local.name} for ${song.title} (best-first)")
                    return DefaultMediaSourceFactory(context).createMediaSource(buildMediaItem(song, android.net.Uri.fromFile(local).toString()))
                }
            } else {
                val why = if (bestDeferred.isCompleted) "highest quality unavailable" else "not ready in ${waitMs}ms"
                webServer.addLog("HIRODL", "best-first: ${song.title} $why — AAC this play")
                // Not ready yet (still acquiring in the background) — don't just give up on this
                // play. Swap AAC -> lossless in place once it lands, instead of staying on AAC for
                // the rest of the track (what "not ready in Xms" used to mean, permanently).
                if (!bestDeferred.isCompleted) armPostHocLosslessSwap(song, bestDeferred)
            }
        }
        @Suppress("ConstantConditionIf")
        if (DECRYPT_IN_APP) {
            val clear = buildDecryptedStandaloneSource(song)
            if (clear != null) return clear
            // Library/uploaded IDs sometimes have no web-playback entitlement (the license
            // JSON comes back without a "license" → both the key derive AND the MediaDrm
            // fallback fail with ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED). The CATALOG copy
            // of the same recording decrypts fine — the main player's error handler already
            // recovered that way, but the AutoMix deck and prefetch only tried the raw ID, so
            // mixes into such tracks aborted (with a misleading DRM toast) even though the
            // song itself played. Resolve the catalog copy HERE, before MediaDrm, so every
            // caller (main, cfExo, prefetch warm) gets the working source first try.
            val catId = resolveCatalogCopyId(song)
            if (catId != null && catId != song.id) {
                webServer.addLog("AMCENC", "decrypt failed for ${song.title} — using catalog copy $catId")
                buildDecryptedStandaloneSource(song.copy(id = catId))?.let { return it }
            }
            Log.w("AMCENC", "in-app decrypt failed, falling back to MediaDrm path")
        }
        return try {
            val bearer = appleClient.getBearer()
            val mut = mutPrefs.getMUT()
            if (bearer.isEmpty() || mut.isEmpty()) {
                Log.e("AMSA", "standalone null: bearer=${bearer.length} mut=${mut.length} (need both) song=${song.id}")
                return null
            }
            val wb = appleClient.getWebPlayback(song.id, bearer, mut)
            Log.i("AMSA", "standalone webPlayback ok song=${song.id} hlsUrl=${wb.hlsUrl.take(60)} direct=${wb.direct}")
            // Uploaded / iTunes-Match: the URL is the user's own unprotected file. Play it directly with a
            // plain (no-DRM) progressive source — no Widevine, no playlist rewrite. On-device upload support.
            if (wb.direct) {
                return DefaultMediaSourceFactory(context).createMediaSource(buildMediaItem(song, wb.hlsUrl))
            }
            // Serve a rewritten copy of the playlist from disk — see
            // rewritePlaylistForExo for why the EXT-X-KEY line has to go.
            val playlistUri = try {
                val f = java.io.File(context.cacheDir, "standalone_${song.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}.m3u8")
                f.writeText(appleClient.rewritePlaylistForExo(wb.hlsText, wb.hlsUrl))
                android.net.Uri.fromFile(f).toString()
            } catch (e: Exception) {
                Log.w("PlayerVM", "Playlist rewrite failed, using raw URL: ${e.message}")
                wb.hlsUrl
            }
            // Diagnostic only — it downloads the whole init segment (~2MB). Flip on
            // by hand when standalone breaks again; see AMProbe in logcat.
            @Suppress("ConstantConditionIf")
            if (PROBE_INIT_SEGMENT) appleClient.probeInitSegment(wb.hlsText, wb.hlsUrl, bearer, mut)
            @Suppress("ConstantConditionIf")
            if (PROBE_CDM_KEY && wb.keyUri != null) probeCdmKey(wb.adamId, wb.keyUri, bearer, mut)
            val drmCallback = AppleMusicDrmCallback(wb.adamId, wb.keyUri, bearer, mut, isLibrary = wb.isLibrary)
            val drmManager = DefaultDrmSessionManager.Builder()
                .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .setMultiSession(false)
                .build(drmCallback)
            DefaultMediaSourceFactory(context)
                .setDrmSessionManagerProvider { drmManager }
                .createMediaSource(buildMediaItem(song, playlistUri))
        } catch (e: Exception) {
            Log.e("AMSA", "standalone source failed for ${song.id}: ${e.message}", e)
            null
        }
    }

    /** Path 1 milestone probe: derive the raw content key on-device with our own
     *  software Widevine CDM and log it (AMKEY). Non-fatal; wrapped in runCatching. */
    private val cdmHttp by lazy { okhttp3.OkHttpClient() }

    /** Run our software Widevine CDM to get the raw content key (hex) for a track. */
    private fun deriveContentKey(adamId: String, keyUri: String, bearer: String, mut: String): String? =
        com.applemusicktv.media.widevine.WidevineCdm().getContentKey(keyUri) { challengeB64 ->
            val body = org.json.JSONObject().apply {
                put("challenge", challengeB64)
                put("key-system", "com.widevine.alpha")
                put("uri", keyUri)
                put("adamId", adamId)
                put("isLibrary", false)
                put("user-initiated", true)
            }.toString()
            val resp = cdmHttp.newCall(
                okhttp3.Request.Builder()
                    .url("https://play.itunes.apple.com/WebObjects/MZPlay.woa/wa/acquireWebPlaybackLicense")
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .addHeader("Authorization", "Bearer $bearer")
                    .addHeader("Cookie", "media-user-token=$mut")
                    .addHeader("Origin", "https://music.apple.com")
                    .build()
            ).execute()
            val licenseB64 = org.json.JSONObject(resp.body!!.string()).getString("license")
            android.util.Base64.decode(licenseB64, android.util.Base64.DEFAULT)
        }

    private fun probeCdmKey(adamId: String, keyUri: String, bearer: String, mut: String) {
        runCatching {
            val t0 = System.currentTimeMillis()
            val key = deriveContentKey(adamId, keyUri, bearer, mut)
            Log.i("AMKEY", "adamId=$adamId key=$key (${System.currentTimeMillis() - t0}ms)")
            webServer.addLog("AMKEY", "adamId=$adamId key=$key (${System.currentTimeMillis() - t0}ms)")
        }.onFailure { Log.e("AMKEY", "probe error: ${it.message}", it) }
    }

    /**
     * Path 1 real path: derive key → download init + segments → decrypt in-app to a
     * CLEAR fMP4 on disk → play it with NO DRM, so the AAC decoder gets intact frames.
     * Returns null on any failure so the caller can fall back to the MediaDrm path.
     */
    /** song.id → catalog adamId for tracks whose library ID can't be decrypted/played
     *  directly (see buildStandaloneSource). Cached: resolving is a network call and the
     *  answer doesn't change. */
    private val catalogCopyBySongId = java.util.concurrent.ConcurrentHashMap<String, String>()

    private suspend fun resolveCatalogCopyId(song: Song): String? {
        catalogCopyBySongId[song.id]?.let { return it }
        val mut = mutPrefs.getMUT()
        val catId = runCatching {
            appleClient.resolveCatalogFor(song.id, mut)
                ?: appleClient.searchCatalogSongId(song.title, song.artistName, mut, song.durationMs)
        }.getOrNull() ?: return null
        catalogCopyBySongId[song.id] = catId
        return catId
    }

    /** decryptToFile with the catalog-copy fallback — the resolve-aware warm used by
     *  prefetch (and guest buffered play), so a prefetch actually warms a playable file
     *  for tracks whose library ID won't decrypt. */
    private suspend fun decryptSongResolved(song: Song, foreground: Boolean): java.io.File? {
        decryptToFile(song, foreground)?.let { return it }
        val catId = resolveCatalogCopyId(song) ?: return null
        if (catId == song.id) return null
        webServer.addLog("AMCENC", "decrypt failed for ${song.title} — warming catalog copy $catId")
        return decryptToFile(song.copy(id = catId), foreground)
    }

    private suspend fun buildDecryptedStandaloneSource(song: Song): androidx.media3.exoplayer.source.MediaSource? {
        val out = decryptToFile(song) ?: return null
        return DefaultMediaSourceFactory(context)
            .createMediaSource(buildMediaItem(song, android.net.Uri.fromFile(out).toString()))
    }

    private val decryptInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<java.io.File?>>()
    /** Serializes standalone decrypts — one whole-file download at a time. Running several at once
     *  (fast-skip + prefetch) split the WAN N ways: a single decrypt is ~3-4s, four concurrent
     *  measured 14-29s each, and the foreground song you landed on was the slowest of them. */
    private val decryptMutex = kotlinx.coroutines.sync.Mutex()
    /** The download OkHttp Call of the current BACKGROUND (prefetch) decrypt, so a foreground
     *  request can abort it instead of queueing behind a 13 MB prefetch. */
    @Volatile private var activeBgDecryptCall: okhttp3.Call? = null
    @Volatile private var activeBgDecryptSongId: String? = null

    /** Abort the in-flight prefetch download unless it's for `keepSongId` (the song we now want). */
    private fun preemptBgDecrypt(keepSongId: String?) {
        if (activeBgDecryptSongId != null && activeBgDecryptSongId != keepSongId) activeBgDecryptCall?.cancel()
    }

    /** Derive key → fetch whole fMP4 → decrypt in-app → clear file on disk. Reuses an
     *  already-decrypted file (that's what lets prefetch warm crossfade/skip targets),
     *  and dedupes concurrent requests for the same song (fast-skip fires many).
     *  `foreground` = the song being played right now; it preempts any in-flight prefetch download
     *  and takes the decrypt slot next, so it never waits behind a background warm. */
    private suspend fun decryptToFile(song: Song, foreground: Boolean = true): java.io.File? {
        val out = java.io.File(context.cacheDir, "clear_${song.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}.mp4")
        if (out.exists() && out.length() > 0) {
            out.setLastModified(System.currentTimeMillis())   // LRU touch for cache enforcement
            return out
        }
        val existing = decryptInFlight[song.id]
        if (existing != null) {
            if (foreground) preemptBgDecrypt(keepSongId = song.id)   // promote; but never abort THIS song
            return existing.await()
        }
        // Foreground preempts whatever prefetch download is in flight so it gets the slot immediately.
        if (foreground) preemptBgDecrypt(keepSongId = song.id)
        val job = viewModelScope.async(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // Serialize: only one whole-file download runs at a time (no bandwidth splitting).
                decryptMutex.lock()
                try {
                    val bearer = appleClient.getBearer()
                    val mut = mutPrefs.getMUT()
                    if (bearer.isEmpty() || mut.isEmpty()) return@async null
                    val wb = appleClient.getWebPlayback(song.id, bearer, mut)
                    if (wb.direct) {
                        // Uploaded / iTunes-Match: the user's own unprotected file — download
                        // it whole instead of failing the decrypt below (keyUri absent). The
                        // failure path used to substitute a catalog search hit, which could
                        // be a different recording entirely (e.g. a remix) than the upload.
                        val call = cdmHttp.newCall(
                            okhttp3.Request.Builder().url(wb.hlsUrl)
                                .addHeader("Authorization", "Bearer $bearer")
                                .addHeader("Cookie", "media-user-token=$mut").build()
                        )
                        if (!foreground) { activeBgDecryptCall = call; activeBgDecryptSongId = song.id }
                        val bytes = try { call.execute().body!!.bytes() }
                            finally { if (!foreground && activeBgDecryptSongId == song.id) { activeBgDecryptCall = null; activeBgDecryptSongId = null } }
                        val tmp = java.io.File(context.cacheDir, "${out.name}.tmp")
                        tmp.writeBytes(bytes)
                        tmp.renameTo(out)
                        webServer.addLog("AMCENC", "direct upload downloaded ${song.title} bytes=${bytes.size}")
                        return@async out
                    }
                    val keyUri = wb.keyUri ?: return@async null
                    val t0 = System.currentTimeMillis()
                    val keyHex = deriveContentKey(wb.adamId, keyUri, bearer, mut) ?: run {
                        Log.e("AMCENC", "no key"); return@async null
                    }
                    // Apple delivers ONE fMP4 file, segmented only by #EXT-X-BYTERANGE.
                    val base = wb.hlsUrl.substring(0, wb.hlsUrl.lastIndexOf('/') + 1)
                    fun abs(u: String) = if (u.startsWith("http")) u else base + u
                    val fileUri = (Regex("""#EXT-X-MAP:URI="([^"]+)"""").find(wb.hlsText)?.groupValues?.get(1)
                        ?: wb.hlsText.lineSequence().map { it.trim() }
                            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                        ?: return@async null)
                        .substringBefore('?').let(::abs)
                    val call = cdmHttp.newCall(
                        okhttp3.Request.Builder().url(fileUri)
                            .addHeader("Authorization", "Bearer $bearer")
                            .addHeader("Cookie", "media-user-token=$mut").build()
                    )
                    if (!foreground) { activeBgDecryptCall = call; activeBgDecryptSongId = song.id }   // a foreground play can abort this
                    val encrypted = try { call.execute().body!!.bytes() }
                        finally { if (!foreground && activeBgDecryptSongId == song.id) { activeBgDecryptCall = null; activeBgDecryptSongId = null } }
                    val dec = com.applemusicktv.media.widevine.CencDecryptor(keyHex)
                    val tmp = java.io.File(context.cacheDir, "${out.name}.tmp")
                    tmp.writeBytes(dec.decryptWhole(encrypted))
                    tmp.renameTo(out)   // atomic — a half-written file is never played
                    // Bound the decrypt scratch to the user's cap (LRU, keeps the just-written file).
                    com.applemusicktv.util.MediaCacheManager.trim(context, cachePrefs.getCap())
                    webServer.addLog("AMCENC", "song=${song.id} in=${encrypted.size} out=${out.length()} ${System.currentTimeMillis() - t0}ms ${if (foreground) "fg" else "bg"}")
                    enforceMediaCacheLimits()
                    out
                } finally { decryptMutex.unlock() }
            } catch (e: Exception) {
                Log.e("AMCENC", "decrypt failed for ${song.id}: ${e.message}", e); null
            } finally {
                decryptInFlight.remove(song.id)
            }
        }
        decryptInFlight[song.id] = job
        return job.await()
    }

    /**
     * Fold an in-progress crossfade down to the INCOMING track at once, optionally left paused.
     *
     * A crossfade is two players: `player` (outgoing, fading out) and `crossfadeExo` (incoming,
     * already audible and fading in). pause() used to pause only `player`, so the incoming track
     * kept playing and the music didn't stop. Promoting the incoming player and applying the
     * play/pause intent to IT stops all audio and leaves a single-player state to resume from.
     * Mirrors the STATE_ENDED snap in [playerListener], but here it can leave playback paused.
     */
    private fun collapseCrossfade(resumePlaying: Boolean) {
        if (!crossfadeInProgress) return
        crossfadeCommitFlip = null; crossfadeOutgoingSong = null
        fadeJob?.cancel()
        val cfExo = crossfadeExo
        crossfadeExo = null
        crossfadeInProgress = false
        val oldP = player
        try { oldP.removeListener(playerListener); oldP.volume = 0f; oldP.stop(); oldP.release() } catch (_: Exception) {}
        if (cfExo != null && (cfExo.playbackState == Player.STATE_READY || cfExo.playbackState == Player.STATE_BUFFERING)) {
            cfExo.volume = 1f
            // Interrupting a mix (2nd skip / pause) lands on the incoming song at its BEGINNING, not
            // wherever the fade had carried it to — the user asked for song 2 to start from 0.
            runCatching { cfExo.seekTo(0L) }
            // Reset any AutoMix tempo-lock stretch — a snapped (not glided) promotion must not
            // leave the incoming track stuck playing fast/slow forever.
            if (amSpeedPlayer === cfExo || cfExo.playbackParameters.speed != 1f) {
                runCatching { cfExo.setPlaybackParameters(androidx.media3.common.PlaybackParameters(1f)) }
            }
            amSpeedPlayer = null; amResample = false
            cfExo.playWhenReady = resumePlaying
            player = cfExo
            promoteCrossfadeBeat()
            cfExoErrListener?.let { cfExo.removeListener(it) }; cfExoErrListener = null
            cfExo.addListener(playerListener)
            // Clear the "Mixing" flag so the pill doesn't linger after a pause/skip snap; progress
            // resets to 0 to match the seek above.
            _state.update { it.copy(isPlaying = cfExo.isPlaying, crossfadeActive = false, progressMs = 0L) }
            // Rebuilding the MediaSession reinits the audio pipeline — defer so it doesn't gap audio.
            viewModelScope.launch {
                delay(500)
                mediaSession?.release()
                mediaSession = buildMediaSession(player)
            }
        } else {
            try { cfExo?.stop(); cfExo?.release() } catch (_: Exception) {}
            player = buildExoPlayer().also { it.addListener(playerListener) }
            mediaSession?.release()
            mediaSession = buildMediaSession(player)
            _state.update { it.copy(isPlaying = false) }
        }
    }

    /** User/controller action log — a single "ACT" tag so every button press is visible together on
     *  the :8080 / :8081 logs (filter for ACT). Pure logging; changes no behaviour. */
    fun logAction(a: String) = webServer.addLog("ACT", a)

    fun pause() {
        logAction("pause pwr=${player.playWhenReady} state=${player.playbackState}")
        // Mid-AutoMix: commit the incoming song's display, then fold to it PAUSED — so pausing during
        // a mix lands cleanly on the next track instead of leaving a half-mixed / wrong-song state.
        if (crossfadeInProgress) { crossfadeCommitFlip?.invoke(); collapseCrossfade(resumePlaying = false) }
        player.pause()
    }
    fun togglePlayPause() {
        logAction("togglePlayPause pwr=${player.playWhenReady} state=${player.playbackState} cf=$crossfadeInProgress restore=${pendingRestore != null}")
        // First play after a restore actually LOADS the stashed track (deferred so nothing auto-starts).
        if (pendingRestore != null) { startPendingRestore(); return }
        // Queue genuinely ended (repeat off, nothing more to advance to) — the player sits in ENDED and
        // a plain play() is a no-op, so the first press did nothing and you had to press again. Restart
        // the current track from 0 instead.
        if (!crossfadeInProgress && player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L); player.play(); _state.update { it.copy(progressMs = 0L) }; return
        }
        // Mid-crossfade there are two players; fold to the incoming one first so pause/resume act on
        // a single player and the audio actually stops. Preserve intent from either player's state.
        if (crossfadeInProgress) {
            val wasPlaying = player.playWhenReady || (crossfadeExo?.playWhenReady == true)
            crossfadeCommitFlip?.invoke()   // land on the incoming song, display synced
            collapseCrossfade(resumePlaying = !wasPlaying)
            if (wasPlaying) saveState()
            return
        }
        // Gate on playWhenReady, NOT isPlaying: while a cold track is still buffering isPlaying is
        // false even though the user intends to play, so pressing pause used to (wrongly) start it.
        if (player.playWhenReady) {
            player.pause()
            // The 10s auto-save only ticks while playing, so without this a pause
            // followed by the process being killed restores a stale position.
            saveState()
        } else player.play()
    }

    /**
     * User skip. With AutoMix ON the skip button becomes the "mix now" trigger: the first press starts
     * a beat-matched transition into the next track (instead of a hard cut); a SECOND press while that
     * transition is running OVERRIDES it with an immediate hard cut. AutoMix OFF = a plain hard skip.
     */
    fun next() {
        lastManualNavMs = System.currentTimeMillis()
        if (!radioActive && autoMixEnabled) {
            // Double-FF (<=1.5s apart) = override: skip AutoMix AND crossfade entirely —
            // hard cut to the next song instead of arming/snapping a mix.
            val nowMs = System.currentTimeMillis()
            val doubleTap = lastSkipPressMs > 0 && nowMs - lastSkipPressMs <= 1_500L
            lastSkipPressMs = nowMs
            if (crossfadeInProgress) {        // second skip while mixing → snap to the incoming track NOW
                val cf = crossfadeExo
                if (cf != null && (cf.playbackState == Player.STATE_READY || cf.playbackState == Player.STATE_BUFFERING)) {
                    // Commit the incoming song's display (idempotent) then promote its already-buffered
                    // player at full volume, releasing the outgoing one — no restore of song 1, so no
                    // half-second flash. Instant, like the user asked.
                    logAction("skip: override → snap to incoming"); webServer.addLog("AMIX", "skip override: snap to incoming")
                    crossfadeCommitFlip?.invoke(); crossfadeCommitFlip = null
                    collapseCrossfade(resumePlaying = true)
                    return
                }
                // Incoming not buffered yet (rare early skip) — plain hard cut.
                logAction("skip: override → hard cut"); webServer.addLog("AMIX", "skip override: hard cut")
                hardNext(); return
            }
            // Paused → never beat-match. A mix-in resumes playback (and takes ~10s); skipping while
            // paused should just move to the next track, staying paused. Plain hard skip.
            if (!player.isPlaying) {
                logAction("skip while paused → hard skip (no automix)")
                hardNext(); return
            }
            val s = _state.value
            val hasNext = s.repeatMode != RepeatMode.One &&
                (s.userQueue.isNotEmpty() || s.queue.size > 1)
            if (doubleTap) {
                logAction("skip override: double-FF — hard cut (skip AutoMix/crossfade)")
                webServer.addLog("AMIX", "skip override: double-FF — hard cut (skip AutoMix/crossfade)")
                forceMixNow = false
                hardNext(); return
            }
            // Early-skip guard: at the very start of a song there's no BPM to beat-match
            // against yet (logs showed "mix-now firing at pos=0ms ... out=0.0"), so a long
            // beat-matched fade is pointless — plain quick skip instead.
            val bpm = mainProc?.bpm ?: 0f
            if (player.currentPosition < 4_000L || bpm <= 0f) {
                logAction("skip: mix-now suppressed (pos=${player.currentPosition}ms bpm=$bpm) → hard skip")
                webServer.addLog("AMIX", "mix-now suppressed: pos=${player.currentPosition}ms bpm=$bpm — hard skip")
                hardNext(); return
            }
            if (hasNext) {
                logAction("skip → AutoMix mix-now"); webServer.addLog("AMIX", "skip: mix-now armed")
                // Same warm-up as requestAutoMixNow: without it the skip target's Spotify BPM
                // is missing at fade start and the lock waits ~3s for the onset estimator.
                val armNext = _state.value.userQueue.firstOrNull()
                    ?: _state.value.queue.getOrNull(_state.value.queueIndex + 1)
                    ?: _state.value.queue.firstOrNull().takeIf { _state.value.queue.size > 1 }
                if (armNext != null) { prefetchAudioFeatures(armNext); prefetchSong(armNext) }
                forceMixNow = true            // pollProgress opens the crossfade window next tick
                return
            }
        }
        hardNext()
    }

    /** Plain hard skip to the next track (no crossfade) — the classic behaviour. */
    private fun hardNext() {
        logAction("next radio=$radioActive idx=${_state.value.queueIndex} userQueue=${_state.value.userQueue.size}")
        reportStopCurrent()
        if (radioActive) return   // live radio is a single continuous stream — no skipping
        val s = _state.value
        webServer.addLog("NAV", "next() pos=${player.currentPosition}ms idx=${s.queueIndex} userQueue=${s.userQueue.size}")
        fadeJob?.cancel(); crossfadeInProgress = false; crossfadeCommitFlip = null; crossfadeOutgoingSong = null; player.volume = 1f; player.repeatMode = Player.REPEAT_MODE_OFF
        crossfadeExo?.let { cfExoErrListener?.let { l -> it.removeListener(l) }; it.stop(); it.release() }
        crossfadeExo = null; cfExoErrListener = null
        preloadedForSongId = null
        if (s.userQueue.isNotEmpty()) {
            val nextSong = s.userQueue.first()
            val insertIdx = (s.queueIndex + 1).coerceIn(0, s.queue.size)
            val newQueue = s.queue.toMutableList().also { it.add(insertIdx, nextSong) }
            _state.update { it.copy(queue = newQueue, userQueue = it.userQueue.drop(1)) }
            playQueueItem(insertIdx, skipFadeIn = true)
        } else {
            // Manual skip wraps at the end of the queue (pressing Next on the last track
            // otherwise dead-ends). Natural end-of-track still stops unless Repeat is on.
            val target = if (s.queueIndex + 1 >= s.queue.size) 0 else s.queueIndex + 1
            playQueueItem(target, skipFadeIn = true)
        }
    }
    fun prev() {
        lastManualNavMs = System.currentTimeMillis()
        logAction("prev radio=$radioActive pos=${player.currentPosition}ms idx=${_state.value.queueIndex}")
        if (radioActive) return   // live radio — no skipping back
        val s = _state.value
        val pos = player.currentPosition
        webServer.addLog("NAV", "prev() pos=${pos}ms idx=${s.queueIndex}")
        val wasCrossfading = crossfadeInProgress
        val outgoing = crossfadeOutgoingSong
        fadeJob?.cancel(); crossfadeInProgress = false; crossfadeCommitFlip = null; crossfadeOutgoingSong = null; player.volume = 1f; player.repeatMode = Player.REPEAT_MODE_OFF
        crossfadeExo?.let { cfExoErrListener?.let { l -> it.removeListener(l) }; it.stop(); it.release() }
        crossfadeExo = null; cfExoErrListener = null
        preloadedForSongId = null
        // Back during a mix: the display already flipped to the INCOMING (song 2), but the main
        // player is still the OUTGOING track (song 1). Return to it — restore its display + index and
        // restart it — instead of leaving song 2's details on screen.
        if (wasCrossfading && outgoing != null) {
            crossfadeOutgoingSong = null; amSpeedPlayer = null; amResample = false
            // Returning to the outgoing song: un-duck its vocals (its processor may no longer be
            // mainVocal after the midpoint promotion) and restore its Sing gate.
            crossfadeOutVocal?.let { it.duckOverride = 0f; mainVocal = it
                com.applemusicktv.media.VocalAttenuationProcessor.allowed = it.trackAllowed }
            crossfadeOutVocal = null
            runCatching { if (player.playbackParameters.speed != 1f) player.setPlaybackParameters(androidx.media3.common.PlaybackParameters(1f)) }
            val outIdx = s.queue.indexOfFirst { it.id == outgoing.id }.takeIf { it >= 0 } ?: s.queueIndex
            _state.update { it.copy(currentSong = outgoing, song = outgoing, queueIndex = outIdx,
                crossfadeActive = false, lyrics = lyricsCache[outgoing.id] ?: emptyList(), progressMs = 0L) }
            loadLyrics(outgoing.id); loadMotion(outgoing.id)
            player.seekTo(0L)
            webServer.addLog("NAV", "prev during mix → back to outgoing ${outgoing.title}")
            return
        }
        crossfadeOutgoingSong = null
        // Past 10s, Prev restarts the current song (standard player behaviour);
        // only a quick double-press walks back to the previous track.
        if (pos > 10_000L) { player.seekTo(0L); _state.update { it.copy(progressMs = 0L) }; return }
        val prevIdx = s.queueIndex - 1
        if (prevIdx >= 0) playQueueItem(prevIdx, skipFadeIn = true) else player.seekTo(0L)
    }

    fun moveQueueItem(from: Int, to: Int) {
        val q = _state.value.queue.toMutableList()
        if (from !in q.indices || to !in q.indices) return
        val item = q.removeAt(from)
        q.add(to, item)
        val newIdx = when {
            from == _state.value.queueIndex -> to
            from < _state.value.queueIndex && to >= _state.value.queueIndex -> _state.value.queueIndex - 1
            from > _state.value.queueIndex && to <= _state.value.queueIndex -> _state.value.queueIndex + 1
            else -> _state.value.queueIndex
        }
        _state.update { it.copy(queue = q, queueIndex = newIdx) }
    }

    /** Reorder the guest-managed priority queue (userQueue) — mirror of [moveQueueItem] for the
     *  list the phone guest page manages. Bounds-checked; no other queue logic changes. */
    fun moveUserQueueItem(from: Int, to: Int) {
        val q = _state.value.userQueue.toMutableList()
        if (from !in q.indices || to !in q.indices || from == to) return
        val item = q.removeAt(from)
        q.add(to, item)
        _state.update { it.copy(userQueue = q) }
        saveState()
    }
    /**
     * Seek used by the lyrics (tap/OK a line). Pushes progressMs into state IMMEDIATELY, instead of
     * waiting up to ~1s for pollProgress to catch up — otherwise the smooth clock keeps interpolating
     * from the stale anchor and the active lyric line + timestamp don't jump with the audio.
     */
    fun seekToMs(ms: Long) {
        logAction("seekToMs ${ms}ms")
        val target = ms.coerceAtLeast(0L)
        player.seekTo(target)
        _state.update { it.copy(progressMs = target) }
    }
    fun seekForward() {
        webServer.addLog("PLR", "seekForward pos=${player.currentPosition}")
        // player.duration is TIME_UNSET (-9223372036854775807) on local fragmented-MP4 files;
        // clamping to that coerced to 0 → FFWD restarted the song. Fall back to catalog duration.
        val dur = player.duration.takeIf { it > 0 } ?: (_state.value.currentSong?.durationMs ?: Long.MAX_VALUE)
        player.seekTo((player.currentPosition + 15_000L).coerceAtMost(dur))
    }
    fun seekBack()    { webServer.addLog("PLR", "seekBack pos=${player.currentPosition}"); player.seekTo((player.currentPosition - 15_000L).coerceAtLeast(0L)) }

    /** Public warm-up for the next AUDIO song — used by AppShell while a VIDEO is playing (the
     *  audio engine's own N+1 prefetch is idle then, so a video→song advance would be cold). */
    fun prefetchAudio(song: Song) { if (!song.isMusicVideo) prefetchSong(song) }

    private fun prefetchSong(song: Song) {
        prefetchAudioFeatures(song)   // real BPM for the upcoming tempo-lock, independent of stream prefetch toggle
        if (!prefetchEnabledMirror) return
        // Warm the next cover into Coil's memory/disk cache so Now Playing doesn't fetch+decode it
        // on the song change (artwork, NOT the motion video — motion has its own heavier path).
        runCatching {
            song.artworkUrl(456)?.let { art ->
                coil.Coil.imageLoader(context).enqueue(
                    coil.request.ImageRequest.Builder(context).data(art).build())
            }
        }
        // Resolve (not download) the upcoming song's motion-art URL now, so when it becomes
        // current the cold-start retry loop above finds it already cached instead of paying a
        // fresh network round-trip.
        if (_state.value.motionArtworkEnabled && !motionUrlCache.containsKey(song.id)) {
            viewModelScope.launch {
                runCatching { repo.getMotion(song.id).getOrNull() }.getOrNull()?.let { m ->
                    motionUrlCache[song.id] = m.square to m.tall
                }
            }
        }
        if (!_state.value.isFullStream) return
        // Music videos are decrypted+played by the video player, not the audio stream route —
        // prefetching one via /api/stream just 404s ("No playable asset"). The video player has
        // its own prefetch (MusicVideoViewModel.prefetch), triggered from AppShell.
        if (song.isMusicVideo) return
        // Warm lyrics for the upcoming song so they render the instant it starts.
        viewModelScope.launch {
            runCatching { repo.prefetchLyrics(song.id, song.title, song.artistName, song.durationMs / 1000) }
        }
        // Native lossless: acquire the upcoming song's ALAC/Atmos NOW (N+1 runs while the
        // current song plays), so it is already in the lossless cache when its turn comes
        // instead of landing ~a minute into the track. Deduped + cached-file aware.
        prefetchNativeLossless(song)
        // Standalone: warm the in-app decrypt cache instead of pinging the (often
        // absent) proxy. decryptToFile writes clear_<id>.mp4, which the next play or
        // crossfade then reuses instantly.
        if (useStandalone() && song.id !in proxyOnlySongIds) {
            viewModelScope.launch { runCatching { decryptSongResolved(song, foreground = false) } }
            return
        }
        val url = repo.prefetchUrl(song.id)
        webServer.addLog("PRE", "prefetch start song=${song.title} url=$url")
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "GET"
                conn.setRequestProperty("X-Music-User-Token", mutPrefs.getMUT())
                conn.connectTimeout = 5_000
                conn.readTimeout = 10_000
                val code = conn.responseCode
                conn.disconnect()
                webServer.addLog("PRE", "prefetch response=$code song=${song.title}")
            } catch (e: Exception) {
                webServer.addLog("PRE", "prefetch error=${e.message} song=${song.title}")
            }
        }
    }

    /**
     * Background native-lossless acquire (Kotlin Hiro port) for [song]: quality requested +
     * on-device session + no cached file + not already in flight. Never blocks the current
     * play — on failure the Widevine MUT AAC path plays as before. Called both when a song
     * starts (buildStandaloneSource) and for upcoming songs (prefetchSong: N+1 after READY,
     * queue adds, crossfade arming), so upcoming tracks are cached before their turn.
     */
    private fun localLosslessFile(song: Song): java.io.File? {
        val clean = song.id.replace(Regex("[^A-Za-z0-9._-]"), "_")
        for (ext in listOf("flac", "m4a")) {
            val local = java.io.File(context.cacheDir, "lossless2/$clean.$ext")
            if (local.exists() && local.length() > 1_000_000) {
                if (!alacSupported && peekEntryType(local) == "alac") continue
                return local
            }
        }
        return null
    }

    /** First stsd entry type of a cached file ("alac"/"ec-3"/…), or null if unreadable. */
    private fun peekEntryType(file: java.io.File): String? = runCatching {
        file.inputStream().use { input ->
            val buf = ByteArray(16384)
            val n = input.read(buf)
            if (n <= 0) null else com.applemusicktv.hiro.Mp4.sampleEntryType(buf.copyOf(n))
        }
    }.getOrNull()

    /**
     * Cancels every in-flight native-lossless acquire EXCEPT [keep] (the new current song + its
     * N+1) — rapid skipping left every skipped-past song's acquire still running (nothing ever
     * cancelled them), so a burst of 3-4 skips meant 3-4 songs' worth of segment downloads and
     * decrypt all competing for the same WAN bandwidth and CPU at once, well past the point any
     * of them still mattered. The just-selected song's own acquire then had to share with all of
     * that leftover work instead of getting the device to itself — mirrors the existing Widevine/
     * proxy decrypt path's abortBackgroundJobs, which this (separate, newer) pipeline never had.
     */
    private fun abortStaleNativeAcquires(keep: Set<String>) {
        synchronized(nativeInFlightDeferreds) {
            val stale = nativeInFlightDeferreds.keys.filter { it !in keep }
            for (id in stale) {
                nativeInFlightDeferreds.remove(id)?.cancel()
                webServer.addLog("HIRODL", "aborted stale native acquire for $id (superseded by newer skip)")
            }
        }
    }

    /**
     * "Load highest quality first" OFF (or its short 5s grace window expiring) used to mean the
     * rest of the track just stayed on AAC, even though the lossless acquire kept running in the
     * background and usually finished seconds later. Swap it in once it lands instead — same song
     * still playing, same position, one brief rebuffer (ExoPlayer has no truly gapless way to swap
     * the underlying file mid-playback) instead of the whole rest of the track at a lower quality.
     */
    private fun armPostHocLosslessSwap(song: Song, bestDeferred: kotlinx.coroutines.Deferred<Boolean>) {
        viewModelScope.launch {
            val ready = runCatching { bestDeferred.await() }.getOrDefault(false)
            if (!ready) return@launch
            if (_state.value.currentSong?.id != song.id) return@launch   // moved on already
            val local = localLosslessFile(song) ?: return@launch
            val posMs = player.currentPosition
            val wasPlaying = player.isPlaying || player.playWhenReady
            val source = DefaultMediaSourceFactory(context)
                .createMediaSource(buildMediaItem(song, android.net.Uri.fromFile(local).toString()))
            player.setMediaSource(source, posMs)
            player.prepare()
            player.playWhenReady = wasPlaying
            _state.update { it.copy(standaloneActive = true) }
            webServer.addLog("STANDALONE", "swapped AAC -> local lossless file ${local.name} for ${song.title} at ${posMs}ms")
        }
    }

    private fun acquireNativeLosslessDeferred(song: Song): kotlinx.coroutines.Deferred<Boolean>? {
        if (song.isMusicVideo) return null
        val hq = standalonePrefs.requestedQuality() ?: return null
        if (!nativeHiroProvider.hiro.hasSessionCached()) return null
        val failedAt = synchronized(acquireFailures) { acquireFailures[song.id] }
        if (failedAt != null && System.currentTimeMillis() - failedAt < 3_600_000L) {
            webServer.addLog("HIRODL", "native acquire cooldown for ${song.title} (failed recently) — AAC")
            return null
        }
        if (localLosslessFile(song) != null) return null
        synchronized(nativeInFlightDeferreds) {
            nativeInFlightDeferreds[song.id]?.let { return it }
            webServer.addLog("HIRODL", "native prefetch start ${song.title} q=$hq")
            val deferred = viewModelScope.async {
                try {
                    val adamId = resolveAcquireId(song)
                    val clean = song.id.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val target = java.io.File(context.cacheDir, "lossless2/$clean.m4a")
                    val ownJob = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                    val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        nativeHiroProvider.hiro.acquire(adamId, hq, target, allowAlac = alacSupported, isCancelled = { ownJob?.isActive == false })
                    }
                    // result.quality is the ACTUAL delivered tier (post-fallback), not the requested
                    // $hq — a track with no Atmos rendition (e.g. "Machine Love") was logged as
                    // "q=atmos" here even though it only ever had an ALAC rendition to fall back to.
                    webServer.addLog("HIRODL", "native lossless cached ${result.output.name} for ${song.title} q=${result.quality}")
                    enforceMediaCacheLimits()
                    synchronized(acquireFailures) { acquireFailures.remove(song.id) }
                    true
                } catch (e: com.applemusicktv.hiro.MediaError) {
                    // A stale acquire bailing out on its own abort check (cooperative cancellation,
                    // not a real failure) — no cooldown, so playing this song again soon re-acquires
                    // cleanly instead of being stuck on AAC for an hour.
                    if (e.message?.contains("superseded by newer skip") == true) {
                        webServer.addLog("HIRODL", "native acquire for ${song.title} stopped early (superseded) — MUT AAC fallback")
                        false
                    } else {
                        webServer.addLog("HIRODL", "native acquire failed for ${song.title}: ${e.message} — MUT AAC fallback")
                        synchronized(acquireFailures) { acquireFailures[song.id] = System.currentTimeMillis() }
                        maybeNotifyNativeSessionExpired(e.message)
                        false
                    }
                } catch (e: Exception) {
                    webServer.addLog("HIRODL", "native acquire failed for ${song.title}: ${e.message} — MUT AAC fallback")
                    synchronized(acquireFailures) { acquireFailures[song.id] = System.currentTimeMillis() }
                    maybeNotifyNativeSessionExpired(e.message)
                    false
                } finally {
                    synchronized(nativeInFlightDeferreds) { nativeInFlightDeferreds.remove(song.id) }
                }
            }
            nativeInFlightDeferreds[song.id] = deferred
            return deferred
        }
    }

    private fun prefetchNativeLossless(song: Song) { acquireNativeLosslessDeferred(song) }

    /** Numeric adamId for dispatch: catalog/library ids (i.…/l.…) resolve via the catalog
     *  copy (repo.getSong already maps library ids to their catalog song). Cached per song. */
    /** All renditions Apple offers for this track (Get Info), via native dispatch. Empty
     *  when there's no native session or dispatch fails — caller shows a dash. */
    suspend fun availableCodecLabels(song: Song): List<String> {
        if (!nativeHiroProvider.hiro.hasSessionCached()) return emptyList()
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { nativeHiroProvider.hiro.listCodecLabels(resolveAcquireId(song)) }
                .getOrDefault(emptyList())
        }
    }

    private suspend fun resolveAcquireId(song: Song): String {
        val raw = song.id
        if (raw.all { it.isDigit() }) return raw
        synchronized(adamIdCache) { adamIdCache[raw]?.let { return it } }
        val resolved = runCatching { repo.getSong(raw).getOrNull()?.id }.getOrNull()
        // Fallback: strip a non-numeric catalog prefix ("a.269573303" → "269573303",
        // the adamId AMCENC's catalog-copy path already uses successfully).
        val out = resolved?.takeIf { it.all { c -> c.isDigit() } }
            ?: raw.substringAfterLast('.').takeIf { it.all { c -> c.isDigit() } }
            ?: raw
        if (out != raw) synchronized(adamIdCache) { adamIdCache[raw] = out }
        webServer.addLog("HIRODL", "id resolve ${song.title}: $raw -> $out")
        return out
    }

    // Add to end of user priority queue (plays before rest of playlist)
    fun addToQueue(song: Song) { _state.update { it.copy(userQueue = it.userQueue + song) }; prefetchSong(song); enrichQueuedDuration(song); saveState() }

    /** A song added from Browse/New/Search often has durationMs=0 (cards carry no length), which made the
     *  queue's TOTAL time read 0:00. Fetch the real length and patch every copy of it in the queues. */
    private fun enrichQueuedDuration(song: Song) {
        if (song.durationMs > 0L) return
        viewModelScope.launch {
            val dur = repo.getSong(song.id).getOrNull()?.durationMs ?: return@launch
            if (dur <= 0L) return@launch
            _state.update { s ->
                s.copy(
                    userQueue = s.userQueue.map { if (it.id == song.id && it.durationMs <= 0L) it.copy(durationMs = dur) else it },
                    queue     = s.queue.map     { if (it.id == song.id && it.durationMs <= 0L) it.copy(durationMs = dur) else it },
                )
            }
        }
    }

    // Insert at front of user priority queue (plays immediately next)
    fun playNext(song: Song) { _state.update { it.copy(userQueue = listOf(song) + it.userQueue) }; prefetchSong(song); enrichQueuedDuration(song); saveState() }

    // Play a specific userQueue item immediately, removing it from the queue
    fun playFromUserQueue(idx: Int) {
        val s = _state.value
        val song = s.userQueue.getOrNull(idx) ?: return
        val newUserQueue = s.userQueue.toMutableList().also { it.removeAt(idx) }
        _state.update { it.copy(userQueue = newUserQueue) }
        hasPlayedSomething = true
        val insertIdx = (s.queueIndex + 1).coerceIn(0, s.queue.size)
        val newQueue = s.queue.toMutableList().also { it.add(insertIdx, song) }
        _state.update { it.copy(queue = newQueue) }
        playQueueItemBuffered(insertIdx, song)
    }

    /**
     * Guest-queue tap-to-play with a buffer step (user-validated need, 2026-12-11): a guest pick
     * is usually a COLD standalone song (no decrypt prefetch yet — seen live: display switched to
     * Master of Puppets, then ~14s of silence while playQueueItem paused+cleared the old track and
     * awaited the decrypt). Buffer first — decryptToFile(foreground) while the CURRENT song keeps
     * playing — and only switch once the file is cached (bounded wait; on timeout fall through to
     * the normal path). Aborts if the user changed track meanwhile (playGen moved).
     */
    private fun playQueueItemBuffered(idx: Int, song: Song) {
        val standalone = _state.value.isFullStream && useStandalone() && song.id !in proxyOnlySongIds && !song.isMusicVideo
        if (!standalone) { playQueueItem(idx, skipFadeIn = true); return }
        // Already cached? decryptToFile returns instantly — still route through the coroutine so
        // the log line explains the switch either way.
        val genAtArm = playGen
        viewModelScope.launch {
            webServer.addLog("GUEST", "buffering ${song.title} before switch (current song keeps playing)")
            val ready = kotlinx.coroutines.withTimeoutOrNull(25_000L) { decryptSongResolved(song, foreground = true) }
            webServer.addLog("GUEST", "buffer ${if (ready != null) "ready" else "timeout"}: ${song.title}")
            if (playGen != genAtArm || _state.value.currentSong?.id == song.id) {
                // User action moved playGen on, OR AutoMix/crossfade already flipped to this
                // song during the wait — switching again would restart it from 0.
                webServer.addLog("GUEST", "buffer switch aborted — already playing/targeted")
                return@launch
            }
            playQueueItem(idx, skipFadeIn = true)
        }
    }

    /** Jump the TV's own queue to the song [offset] places after the current one (guest
     *  page tap-to-play on the main queue) — skips straight there, bounds-checked. */
    fun playMainQueueAt(offset: Int) {
        val s = _state.value
        val idx = s.queueIndex + 1 + offset
        if (idx !in s.queue.indices) return
        playQueueItemBuffered(idx, s.queue[idx])
    }

    // One shared in-flight fetch per song id: a song is often prefetched (as the next track) and then
    // asked for again via loadLyrics when it becomes current. Without this, both fire a full network
    // fetch for the same id at once (seen as two concurrent getLyrics in logcat). Both paths now await
    // the same Deferred.
    private val lyricsInFlight = mutableMapOf<String, kotlinx.coroutines.Deferred<List<LyricLine>>>()

    // ── Lyrics source picker (#11) ───────────────────────────────────────────
    /** Per-song source override, persisted so the choice sticks for that song. "" / null = Auto. */
    private fun lyricsSourceOverride(songId: String): String =
        prefs.getString("lyrics_src::$songId", "") ?: ""
    /** Cycle the CURRENT song's lyrics source: Auto → Spicy → Apple → lrclib → Auto, then re-fetch. */
    fun cycleLyricsSource() {
        val id = _state.value.currentSong?.id ?: return
        val order = listOf("", "spicy", "apple", "lrclib")
        val next = order[(order.indexOf(lyricsSourceOverride(id)).coerceAtLeast(0) + 1) % order.size]
        prefs.edit { putString("lyrics_src::$id", next) }
        _state.update { it.copy(lyricsSource = next) }
        // Drop caches for this song so the forced source is actually fetched.
        lyricsCache.remove(id); creditsCache.remove(id); footerCache.remove(id); lyricsInFlight.remove(id)
        loadLyrics(id)
    }

    private fun fetchLyricsShared(id: String, title: String, artist: String, durationSec: Long): kotlinx.coroutines.Deferred<List<LyricLine>> {
        lyricsCache[id]?.let { return kotlinx.coroutines.CompletableDeferred(it) }
        lyricsInFlight[id]?.let { return it }
        val only = lyricsSourceOverride(id).ifBlank { null }
        val d = viewModelScope.async {
            val res = repo.getLyrics(id, title, artist, durationSec, only)
                .getOrDefault(com.applemusicktv.data.network.LyricsResult())
            if (res.lines.isNotEmpty()) { lyricsCache[id] = res.lines; creditsCache[id] = res.writtenBy; footerCache[id] = res }
            lyricsSourceCache[id] = res.source ?: ""   // "" = failed fetch (not a confirmed all-miss)
            lyricsInFlight.remove(id)
            res.lines
        }
        lyricsInFlight[id] = d
        return d
    }

    private fun loadLyrics(songId: String) {
        lyricsJob?.cancel()
        // New song → clear stale lyrics/translation and mark "not loaded yet" so the UI shows nothing
        // (not "No Lyrics Found") until the fetch actually completes.
        _state.update { it.copy(lyrics = emptyList(), lyricsTranslation = emptyList(), lyricsTranslationBg = emptyList(), lyricsLoaded = false, lyricsCredits = emptyList(), lyricsOrigin = null, lyricsMaker = null, lyricsUploader = null, lyricsSource = lyricsSourceOverride(songId), lyricsActualSource = "") }
        lyricsCache[songId]?.let { cached ->
            if (_state.value.currentSong?.id == songId) {
                val fx = footerCache[songId]
                _state.update { it.copy(lyrics = cached, lyricsLoaded = true, lyricsCredits = creditsCache[songId] ?: emptyList(), lyricsOrigin = fx?.origin, lyricsMaker = fx?.maker, lyricsUploader = fx?.uploader, lyricsActualSource = fx?.source ?: lyricsSourceCache[songId].orEmpty()) }
                if (_state.value.translateLyrics) fetchTranslation(songId)
                prefetchNextLyrics(songId)
            }
            return
        }
        val song = _state.value.currentSong?.takeIf { it.id == songId }
        lyricsJob = viewModelScope.launch {
            // "No Lyrics Found" must appear ONLY on a real all-sources miss (server source=="none"),
            // not on a transient fetch failure (DNS blip / timeout → empty with null source). On a
            // failed-empty, hold the panel blank (lyricsLoaded stays false → UI shows nothing) and
            // retry with a cooldown; only after a few failures do we give up and show the message.
            var attempt = 0
            while (true) {
                val lines = fetchLyricsShared(songId, song?.title ?: "", song?.artistName ?: "", (song?.durationMs ?: 0L) / 1000).await()
                if (_state.value.currentSong?.id != songId) return@launch
                val src = lyricsSourceCache[songId]
                if (lines.isNotEmpty()) {
                    val fx = footerCache[songId]
                    com.applemusicktv.data.AppLog.log("LYRICS", "loaded ${lines.size} lines src=${src ?: "?"} synced=${lines.any { it.startMs > 0 }} for \"${song?.title ?: songId}\"")
                    _state.update { it.copy(lyrics = lines, lyricsLoaded = true, lyricsCredits = creditsCache[songId] ?: emptyList(), lyricsOrigin = fx?.origin, lyricsMaker = fx?.maker, lyricsUploader = fx?.uploader, lyricsActualSource = src.orEmpty()) }
                    if (_state.value.translateLyrics) fetchTranslation(songId)
                    prefetchNextLyrics(songId)
                    return@launch
                }
                // Empty. Confirmed all-miss → show the message now. Otherwise cooldown + retry.
                val confirmedNone = src == "none"
                if (confirmedNone || attempt >= 3) {
                    com.applemusicktv.data.AppLog.log("LYRICS", "no lyrics (src=${src ?: "null"}, attempt=$attempt) for \"${song?.title ?: songId}\"")
                    _state.update { it.copy(lyrics = emptyList(), lyricsLoaded = true) }
                    prefetchNextLyrics(songId)
                    return@launch
                }
                attempt++
                lyricsInFlight.remove(songId); lyricsSourceCache.remove(songId)
                delay(4000)
                if (_state.value.currentSong?.id != songId) return@launch
            }
        }
    }

    /** Prefetch ONLY the immediate next queue item's lyrics, relative to the song that just loaded. */
    private fun prefetchNextLyrics(afterSongId: String) {
        val q = _state.value.queue
        val idx = q.indexOfFirst { it.id == afterSongId }
        if (idx < 0) return
        q.getOrNull(idx + 1)?.takeIf { !it.isMusicVideo }?.let { prefetchLyrics(it) }
    }


    /** Preferred translation language — the device language, falling back to English. */
    // Target language for lyric translation — a user setting (Settings → Translate Language), defaulting
    // to the device language. Translating English lyrics to an English target is a no-op (output==input),
    // which is why it looked broken; now it's pickable.
    private val translateLang: String get() = prefs.getString("translate_lang", null)
        ?: java.util.Locale.getDefault().language.ifBlank { "en" }
    private var translateJob: kotlinx.coroutines.Job? = null

    /** Show/hide on-device pronunciation (romaji/pinyin) under the lyrics (Settings). Turning it on
     *  fetches the downloadable Japanese (Kuromoji) dictionary pack if it isn't already present, so
     *  kanji readings work; Chinese/Korean/etc. don't need a download. */
    fun setAutoScrollUnsynced(on: Boolean) {
        _state.update { it.copy(autoScrollUnsynced = on) }
        prefs.edit { putBoolean("auto_scroll_unsynced", on) }
    }

    fun setSmoothLyricScroll(on: Boolean) {
        _state.update { it.copy(smoothLyricScroll = on) }
        prefs.edit { putBoolean("smooth_lyric_scroll", on) }
    }

    /** Autoplay (∞): keep playing related recommendations once the queue runs out. */
    fun toggleAutoplay() {
        val on = !_state.value.autoplayEnabled
        _state.update { it.copy(autoplayEnabled = on) }
        prefs.edit { putBoolean("autoplay_enabled", on) }
        logAction("toggleAutoplay → $on")
    }

    fun togglePrefetch() {
        val on = !_state.value.prefetchEnabled
        prefetchEnabledMirror = on
        _state.update { it.copy(prefetchEnabled = on) }
        prefs.edit { putBoolean("prefetch_enabled", on) }
        logAction("togglePrefetch → $on")
    }

    fun setEarlyScrollMs(ms: Int) {
        val v = ms.coerceIn(0, 600)
        _state.update { it.copy(earlyScrollMs = v) }
        prefs.edit { putInt("early_scroll_ms", v) }
    }

    fun setSeekFadeComp(on: Boolean) {
        _state.update { it.copy(seekFadeComp = on) }
        prefs.edit { putBoolean("seek_fade_comp", on) }
    }

    fun toggleLyricsRomanize() {
        val on = !_state.value.lyricsRomanize
        _state.update { it.copy(lyricsRomanize = on) }
        prefs.edit { putBoolean("lyrics_romanize", on) }
        if (on && !com.applemusicktv.lyrics.spicy.romanization.JapaneseDictionaryPack.isReady(context)) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                _state.update { it.copy(jaPackDownloading = true) }
                val ok = runCatching { com.applemusicktv.lyrics.spicy.romanization.JapaneseDictionaryPack.download(context) }.getOrDefault(false)
                android.util.Log.i("AMtr", "ja-pack download ok=$ok ready=${com.applemusicktv.lyrics.spicy.romanization.JapaneseDictionaryPack.isReady(context)}")
                webServer.addLog("TR", "ja-pack download ok=$ok")
                _state.update { it.copy(jaPackDownloading = false) }
            }
        }
    }

    /** Translate scope: all foreign lines vs only non-Latin-script lines (Settings). */
    fun toggleTranslateNonLatin() {
        val on = !_state.value.translateNonLatinOnly
        _state.update { it.copy(translateNonLatinOnly = on) }
        prefs.edit { putBoolean("translate_non_latin", on) }
    }

    /** Show/hide the lyrics credits footer (Settings). */
    fun toggleLyricsCredits() {
        val on = !_state.value.showLyricsCredits
        _state.update { it.copy(showLyricsCredits = on) }
        prefs.edit { putBoolean("lyrics_credits_shown", on) }
    }

    /** Change the lyric-translation target language. Picking a language IS the intent to translate, so
     *  this turns translation ON (the Settings stepper was a dead no-op otherwise — it only re-fetched
     *  when the separate ··· "Translate Lyrics" toggle happened to already be on). Fetches immediately. */
    fun setTranslateLang(code: String) {
        prefs.edit { putString("translate_lang", code) }
        if (!_state.value.translateLyrics) prefs.edit { putBoolean("translate_lyrics", true) }
        _state.update { it.copy(translateLang = code, translateLyrics = true) }
        val id = _state.value.currentSong?.id
        if (id != null) fetchTranslation(id)
    }

    /** Cycle the translate control through Off → each target language → … (single Settings stepper).
     *  Index 0 is Off (translation disabled); 1..N are the languages. */
    fun stepTranslateLang(dir: Int) {
        val codes = TRANSLATE_LANGS.map { it.first }
        val size = codes.size + 1   // +1 for the leading "Off"
        val cur = if (!_state.value.translateLyrics) 0 else codes.indexOf(_state.value.translateLang).coerceAtLeast(0) + 1
        val next = ((cur + dir) % size + size) % size
        if (next == 0) {
            // Off
            _state.update { it.copy(translateLyrics = false, lyricsTranslation = emptyList(), lyricsTranslationBg = emptyList()) }
            prefs.edit { putBoolean("translate_lyrics", false) }
        } else {
            setTranslateLang(codes[next - 1])   // turns translation on + fetches
        }
    }

    /** Toggle the Now Playing lyrics translation (··· menu). Persisted so it stays on across songs. */
    fun toggleTranslateLyrics() {
        val on = !_state.value.translateLyrics
        _state.update { it.copy(translateLyrics = on) }
        prefs.edit { putBoolean("translate_lyrics", on) }
        val id = _state.value.currentSong?.id
        if (on && id != null) fetchTranslation(id) else _state.update { it.copy(lyricsTranslation = emptyList(), lyricsTranslationBg = emptyList()) }
    }

    private fun fetchTranslation(songId: String) {
        translateJob?.cancel()
        val lines = _state.value.lyrics.map { it.text }
        if (lines.isEmpty()) return
        translateJob = viewModelScope.launch {
            // Retry a few times with backoff — Fire TV DNS flakes (translate.googleapis.com / mzstatic
            // fail to resolve) and a single attempt then shows no gloss until the next song change.
            var translated: List<String> = emptyList()
            var attempt = 0
            while (attempt < 4 && _state.value.currentSong?.id == songId && _state.value.translateLyrics) {
                translated = repo.translateLinesForSong(songId, lines, translateLang)
                if (translated.isNotEmpty()) break
                attempt++
                kotlinx.coroutines.delay(1500L * attempt)
            }
            android.util.Log.i("AMtr", "translate lang=$translateLang in=${lines.size} out=${translated.size} tries=${attempt + 1} sample='${translated.firstOrNull()?.take(30)}'")
            webServer.addLog("TR", "translate lang=$translateLang in=${lines.size} out=${translated.size}")
            // Background vocals (ln.background) aren't in `lines`; translate the non-blank ones too and
            // map them back to their lead-line index, so a foreign bg vocal also gets a gloss.
            val bgTexts = _state.value.lyrics.map { it.background?.text?.takeIf { t -> t.isNotBlank() } ?: "" }
            val bgIdx = bgTexts.withIndex().filter { it.value.isNotBlank() }
            val bgOut = MutableList(lines.size) { "" }
            if (bgIdx.isNotEmpty() && _state.value.currentSong?.id == songId && _state.value.translateLyrics) {
                val bgTranslated = runCatching { repo.translateLines(bgIdx.map { it.value }, translateLang) }.getOrDefault(emptyList())
                bgIdx.forEachIndexed { k, iv -> bgOut[iv.index] = bgTranslated.getOrNull(k) ?: "" }
            }
            if (translated.isNotEmpty() && _state.value.currentSong?.id == songId && _state.value.translateLyrics)
                _state.update { it.copy(lyricsTranslation = translated, lyricsTranslationBg = bgOut) }
        }
    }

    /** Warm the lyrics cache for an upcoming song so a track change shows them with no blank flash. */
    private fun prefetchLyrics(song: Song) {
        if (!prefetchEnabledMirror) return
        if (lyricsCache.containsKey(song.id) || lyricsInFlight.containsKey(song.id)) return
        fetchLyricsShared(song.id, song.title, song.artistName, song.durationMs / 1000)
    }

    /** Re-trigger a motion-art fetch for the current song if it hasn't landed — used when the screensaver
     *  starts on a song whose motion URL never loaded (the per-song fetch had already given up). */
    fun ensureMotionLoaded() {
        if (!_state.value.motionArtworkEnabled) return
        if (_state.value.motionUrl != null) return
        _state.value.currentSong?.id?.let { loadMotion(it) }
    }

    private fun loadMotion(songId: String) {
        motionJob?.cancel()
        _state.update { it.copy(motionUrl = null, motionUrlTall = null) }
        if (!_state.value.motionArtworkEnabled) return   // off → don't even fetch the motion URL
        motionJob = viewModelScope.launch {
            repo.getMotion(songId).onSuccess { m ->
                if (_state.value.currentSong?.id == songId)
                    _state.update { it.copy(motionUrl = m.square, motionUrlTall = m.tall) }
            }
        }
    }

    private fun enrichSongIds(songId: String) = viewModelScope.launch {
        repo.getSong(songId).onSuccess { enriched ->
            if (enriched.artistId == null && enriched.albumId == null) return@onSuccess
            _state.update { s ->
                val updatedQueue = s.queue.map { q -> if (q.id == songId) q.copy(artistId = enriched.artistId ?: q.artistId, albumId = enriched.albumId ?: q.albumId) else q }
                val updatedSong  = s.currentSong?.takeIf { it.id == songId }?.copy(artistId = enriched.artistId ?: s.currentSong.artistId, albumId = enriched.albumId ?: s.currentSong.albumId)
                s.copy(queue = updatedQueue, currentSong = updatedSong ?: s.currentSong, song = updatedSong ?: s.song)
            }
        }
    }

    suspend fun lookupSongIds(songId: String): Pair<String?, String?> =
        repo.getSong(songId).getOrNull()?.let { it.artistId to it.albumId } ?: (null to null)

    private var lastAutoSaveMs = 0L
    private var lastProgressPushMs = 0L

    // ── Media notification / lock-screen controls ───────────────────────────────
    private var notifStarted = false
    private var lastNotifSig = ""
    private var notifArtForId: String? = null
    /** Keep the system media notification in sync with the audio player. Cheap: only touches the
     *  service when the (song, play-state) signature actually changes. Driven from pollProgress.
     *  Default ON; can be turned off in Settings (pref media_notification). A video being on screen
     *  tears it down — the video has its own transport and the audio player is paused behind it. */
    private fun syncNotification(playing: Boolean) {
        val enabled = prefs.getBoolean("media_notification", true)
        val song = _state.value.currentSong
        if (!enabled || song == null || song.isMusicVideo) { stopNotification(); return }
        val sig = "${song.id}|$playing|${song.title}"
        // Keep the session reference fresh even when the sig is unchanged (it's rebuilt on crossfade).
        com.applemusicktv.media.NowPlayingNotificationState.session = mediaSession
        if (sig == lastNotifSig && notifStarted) return
        lastNotifSig = sig
        val st = com.applemusicktv.media.NowPlayingNotificationState
        st.title = song.title
        st.artist = song.artistName
        st.isPlaying = playing
        if (notifArtForId != song.id) { st.art = null; loadNotifArt(song) }
        runCatching {
            androidx.core.content.ContextCompat.startForegroundService(
                context, android.content.Intent(context, com.applemusicktv.media.PlaybackNotificationService::class.java),
            )
        }
        notifStarted = true
    }
    private fun stopNotification() {
        if (!notifStarted) return
        notifStarted = false; lastNotifSig = ""; notifArtForId = null
        com.applemusicktv.media.NowPlayingNotificationState.art = null
        runCatching {
            context.startService(
                android.content.Intent(context, com.applemusicktv.media.PlaybackNotificationService::class.java)
                    .setAction(com.applemusicktv.media.PlaybackNotificationService.ACTION_STOP),
            )
        }
    }
    /** Best-effort album art for the notification (Coil → software bitmap). Re-posts when it lands. */
    private fun loadNotifArt(song: Song) {
        val url = song.artworkUrl(256) ?: return
        notifArtForId = song.id
        viewModelScope.launch {
            val bmp = runCatching {
                val req = coil.request.ImageRequest.Builder(context).data(url)
                    .allowHardware(false).size(256).build()
                // Reuse the app's shared Coil loader → hits the memory/disk cache Now Playing already
                // filled, so the notification art is instant instead of a cold network fetch each time.
                val res = coil.Coil.imageLoader(context).execute(req)
                (res.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            }.getOrNull()
            if (bmp != null && _state.value.currentSong?.id == song.id) {
                com.applemusicktv.media.NowPlayingNotificationState.art = bmp
                // Force a re-post so the art shows (signature unchanged otherwise).
                lastNotifSig = ""
            }
        }
    }

    /**
     * Record a TRANSIENT mix abort (cfExo prepare/decode error, pre-wait timeout) for an
     * outgoing→incoming pair. The first abort does NOT mark the pair skip: pollProgress may
     * rebuild the deck once (the aborted attempt often warmed the decrypt/segment cache, so the
     * retry is fast where the first build timed out) — paced ≥8s via [crossfadeLastAbortMs] so
     * polls don't hammer rebuilds. Poisoned ([crossfadeSkipSongId]) only at the cap, preserving
     * the old give-up behaviour for genuinely undecryptable tracks. Deterministic no-source
     * failures (standalone build + catalog copy + proxy all unavailable) still mark skip directly.
     */
    private fun noteCrossfadeAbort(nextSongId: String, outgoingSongId: String?) {
        val pair = "$outgoingSongId>$nextSongId"
        if (crossfadeAbortPair != pair) { crossfadeAbortPair = pair; crossfadeAbortCount = 0 }
        crossfadeAbortCount++
        crossfadeLastAbortMs = System.currentTimeMillis()
        val poisoned = crossfadeAbortCount >= CROSSFADE_ABORT_CAP
        var plainState = ""
        if (poisoned) {
            crossfadeSkipSongId = nextSongId
            if (crossfadePlainFallbackPair == pair && crossfadePlainAttempted) {
                crossfadePlainFallbackPair = null; crossfadePlainAttempted = false
                plainState = "plain fallback also aborted — giving up this transition, outgoing continues"
            } else if (crossfadePlainFallbackPair != pair) {
                crossfadePlainFallbackPair = pair; crossfadePlainAttempted = false
                plainState = "plain crossfade fallback armed for this transition"
            }
        }
        webServer.addLog("AMIX", "mix abort attempt=$crossfadeAbortCount pair=$pair — ${if (poisoned) "cap reached, marking skip for AutoMix this transition" else "one paced retry allowed"} $plainState".trim())
    }

    private fun pollProgress() = viewModelScope.launch {
        while (true) {
            val now = System.currentTimeMillis()
            val playing = player.isPlaying
            val playState = player.playbackState
            // During a crossfade the UI already shows the NEXT song, so track that
            // player's position — otherwise the bar sits frozen on the old song.
            val cf = crossfadeExo
            val progressSource = if (crossfadeInProgress && cf != null && cf.playbackState == Player.STATE_READY) cf else player
            // Re-anchor the UI clock about once a second, not every 200ms. The loop must
            // stay fast to catch STATE_ENDED and the crossfade window promptly, but the
            // UI interpolates between anchors per frame (rememberSmoothProgressMs), so
            // pushing progress 5x/sec just recomposed everything reading PlayerState for
            // no visible gain.
            val sourcePos = progressSource.currentPosition
            if (awaitingSongStart != null) {
                // Just switched tracks — pin the clock at 0 until the new item is genuinely
                // playing (READY and near the start), so the previous song's position/duration
                // doesn't linger on the bar during the source build.
                if (playState == Player.STATE_READY && sourcePos < 2_000L) awaitingSongStart = null
                if (_state.value.progressMs != 0L) _state.update { it.copy(progressMs = 0L) }
            } else {
                // A seek while PAUSED moves the player but not the clock, and the throttle
                // below only runs while playing — so the bar would sit frozen at the old
                // position until playback resumed. Detect the jump and push it through.
                val jumped = kotlin.math.abs(sourcePos - _state.value.progressMs) > 1_000L
                if (playing || progressSource !== player || jumped) {
                    if (jumped || now - lastProgressPushMs >= 900L) {
                        lastProgressPushMs = now
                        _state.update { it.copy(progressMs = sourcePos) }
                    }
                }
            }
            // Buffering only counts as "loading" while we're mid-crossfade or actually
            // trying to play — a paused player sitting at IDLE isn't waiting on anything.
            // awaitingSongStart covers the standalone decrypt wait: the player was cleared
            // (STATE_IDLE, not BUFFERING) and poll would immediately overwrite the
            // isLoading=true set by playQueueItem — spinner vanished during the 10-20s
            // decrypt ("doesn't show loading like before"). Cleared on STATE_READY <2s.
            val loading = awaitingSongStart != null ||
                ((playState == Player.STATE_BUFFERING) && (player.playWhenReady || crossfadeInProgress))
            if (loading != _state.value.isLoading) _state.update { it.copy(isLoading = loading) }
            syncNotification(playing)
            // Guard against a double-advance: after advanceQueue() the player keeps
            // reporting STATE_ENDED for a few ticks while the new (standalone) source builds.
            // awaitingSongStart stays set until the next item is genuinely playing, so we
            // don't skip a second time within a couple of seconds.
            if (playState == Player.STATE_ENDED && !crossfadeInProgress && awaitingSongStart == null) {
                if (autoMixEnabled || _state.value.crossfadeEnabled) {
                    webServer.addLog("AMIX", "song ended without crossfade fire — hard advance (skip reasons above)")
                }
                advanceQueue()
            }
            // Auto-save position every 10s while playing so restore lands at the right spot
            if (playing && now - lastAutoSaveMs > 10_000L) { lastAutoSaveMs = now; saveState() }
            val timerEnd = _state.value.sleepTimerEndsAt
            if (timerEnd != null) {
                val remaining = timerEnd - System.currentTimeMillis()
                // Ease the volume down over the final 5s instead of a hard cut.
                if (remaining in 1..SLEEP_FADE_MS && playing) {
                    sleepFadeActive = true
                    player.volume = (remaining.toFloat() / SLEEP_FADE_MS).coerceIn(0f, 1f)
                }
                if (remaining <= 0L) {
                    webServer.addLog("SLEEP", "timer fired at pos=${player.currentPosition}ms song=${_state.value.currentSong?.title}")
                    player.pause(); player.volume = 1f; sleepFadeActive = false
                    _state.update { it.copy(sleepTimerEndsAt = null, isPlaying = false) }
                }
            } else if (sleepFadeActive) {
                player.volume = 1f; sleepFadeActive = false   // timer cancelled mid-fade → restore
            }

            // HTTP prefetch N+2 at 2/3 through current song
            if (playing && (playState == Player.STATE_READY || playState == Player.STATE_BUFFERING) && !crossfadeInProgress) {
                // Local lossless files can report TIME_UNSET duration — fall back to catalog metadata.
                val dur = player.duration.takeIf { it > 0 }
                    ?: (_state.value.queue.getOrNull(_state.value.queueIndex)?.durationMs ?: 0L)
                val pos = player.currentPosition
                val s = _state.value
                val n2Song = if (s.userQueue.size >= 2) s.userQueue[1]
                             else if (s.userQueue.size == 1) s.queue.getOrNull(s.queueIndex + 2)
                             else s.queue.getOrNull(s.queueIndex + 2)
                if (dur > 0 && pos >= dur * 3 / 4 && n2Song != null && s.isFullStream
                    && preloadedForSongId != n2Song.id) {
                    preloadedForSongId = n2Song.id
                    prefetchSong(n2Song)
                    webServer.addLog("PRE", "prefetch N+2 at pos=${pos}ms/${dur}ms song=${n2Song.title}")
                }
            }

            // Crossfade: old player fades out over 5s; new player fades IN only for the last 3s
            if (playing && (playState == Player.STATE_READY || playState == Player.STATE_BUFFERING) && !crossfadeInProgress) {
                val s = _state.value
                // Local lossless files can report TIME_UNSET duration (fragmented MP4 index not
                // built yet) — without this fallback the fire window never computes for them
                // and AutoMix silently degrades to a hard advance. Catalog duration is exact.
                val dur = player.duration.takeIf { it > 0 }
                    ?: (s.queue.getOrNull(s.queueIndex)?.durationMs ?: 0L)
                val pos = player.currentPosition
                val remaining = dur - pos
                val nextIdx = s.queueIndex + 1
                // Repeat One replays the current song, so there is no "next" to fade
                // into — fading would swap in the wrong track entirely. Repeat All on
                // the last song wraps to index 0, but only if that isn't the same song.
                val wrapsToStart = s.repeatMode == RepeatMode.All &&
                    nextIdx >= s.queue.size && s.queue.size > 1
                val hasNext = s.repeatMode != RepeatMode.One &&
                    (s.userQueue.isNotEmpty() || nextIdx < s.queue.size || wrapsToStart)
                // AutoMix runs its own beat-matched transition independently of the plain crossfade
                // toggle — so it fires even when crossfade is OFF (keeps the two features separate; this
                // is why AutoMix "did nothing" before: the fade was gated on crossfadeEnabled alone).
                // AutoMix uses its OWN window (last ~10s), NOT the crossfade duration — the two are fully
                // separate. Within a 2.5s arm band above that it starts early on a strong beat onset, so the
                // blend lands "on the beat". Plain crossfade still uses crossfadeDurationMs.
                val amFadeMs = autoMixTransitionMs      // user-configurable fade length (default 10s)
                val amBeatStart = autoMixEnabled &&
                    remaining in (amFadeMs + 1)..(amFadeMs + AUTOMIX_BEAT_ARM_MS) &&
                    beatAnalyzer.energy.value > 0.22f
                // AutoMix start-point: END = classic window. HALF/LATER open the fire window at that
                // fraction of the track (a mid-song DJ cut). The fade is still bounded to amFadeMs
                // (fadeDurationMs coerce below), so a mid-song start fades over ~that then swaps.
                val amPointRemaining: Long =
                    if (autoMixEnabled && autoMixPoint.frac < 1f && dur > 0)
                        (dur * (1f - autoMixPoint.frac)).toLong()
                    else 0L
                val fireWindow = when {
                    autoMixEnabled && amPointRemaining > amFadeMs -> amPointRemaining
                    autoMixEnabled -> amFadeMs
                    else -> crossfadeDurationMs
                }
                // DYNAMIC: causally pick a mix-in point from live signals. Fire once per song when the
                // energy has clearly decayed from the track's peak (an outro / breakdown), we're past
                // 75% of the track (user call: dynamic must not cut in earlier — the last quarter of
                // the song always plays), there's still room before the END window, and we're NOT over a sung lyric line
                // (don't cut a held vocal). If it never triggers, the END window above fires (fallback).
                val curId = s.queue.getOrNull(s.queueIndex)?.id
                val e = beatAnalyzer.energy.value
                if (e > songEnergyPeak) songEnergyPeak = e
                // Pad the sung window: open ~0.3s before a line and hold ~1.1s after it ends. This
                // gives wiggle room for trailing vocals AND bridges the short gaps BETWEEN lines so
                // the lyric-gated Sing doesn't un-duck for a beat every time a new line comes in
                // (user: "when a new line comes it fades out for a sec"). Real instrumental breaks
                // (longer than the tail) still drop through, leaving the music untouched.
                val gLead = 300L; val gTail = 1_100L
                val overSungLine = s.lyrics.any { it.endMs > it.startMs && pos >= it.startMs - gLead && pos < it.endMs + gTail }
                // Sing vocal-range detector hint: learn the singing range only while a timed
                // lyric line is actually being sung (null = no usable timings → detector falls
                // back to its voice-likelihood ratio).
                com.applemusicktv.media.VocalAttenuationProcessor.sungNow =
                    if (sungSpansMs(s.lyrics) != null) overSungLine else null
                val dynamicFire = autoMixEnabled &&
                    autoMixPoint == com.applemusicktv.data.AutoMixPoint.DYNAMIC && dur > 0 &&
                    dynamicFiredSongId != curId &&
                    pos >= (dur * 3) / 4 &&
                    remaining > amFadeMs + 2_000L &&
                    songEnergyPeak > 0.05f && e in 0.015f..(songEnergyPeak * 0.5f) &&
                    !overSungLine
                val mixNow = forceMixNow && autoMixEnabled
                // VOCAL-AWARE FIRE (Orpheon co-vocal idea, docs/orpheon-automix-research.md):
                // a natural END/beat-arm fire that lands while the OUTGOING song still has a
                // sung line up AND the incoming song's first sung line starts inside the fade
                // window puts two voices on top of each other. Defer the fire until the
                // outgoing line ends (bounded: line must end within 6s and we never defer past
                // the last 3.5s, so a final chorus sung to the end still fades). mixNow (skip /
                // wand) is user-initiated and never deferred. Fail-open: no lyrics → no defer.
                val inFireWindow = remaining in 0..fireWindow || amBeatStart
                var vocalDefer = false
                if (autoMixEnabled && !mixNow && inFireWindow && remaining > 3_500L && hasNext) {
                    val nextForVocal = s.userQueue.firstOrNull()
                        ?: s.queue.getOrNull(nextIdx)
                        ?: s.queue.firstOrNull().takeIf { wrapsToStart }
                    val outSpan = sungSpanAtOrAfter(s.lyrics, pos)
                    val inFirstSung = nextForVocal?.let { sungSpansMs(lyricsCache[it.id] ?: emptyList())?.firstOrNull()?.first }
                    if (outSpan != null && outSpan.first <= pos && pos < outSpan.last &&
                        inFirstSung != null && inFirstSung < fireWindow &&
                        outSpan.last - pos in 1..6_000L) {
                        vocalDefer = true
                        if (vocalDeferLoggedLineEndMs != outSpan.last) {
                            vocalDeferLoggedLineEndMs = outSpan.last
                            webServer.addLog("AMIX", "vocal defer: outgoing line ends at ${outSpan.last}ms, incoming first sung at ${inFirstSung}ms — holding fire")
                        }
                    }
                }
                // Early mix-now guard (manual wand / skip-armed): nothing to beat-match in the
                // first 4s, or while the outgoing BPM is still unknown (≈0) — plain quick skip.
                val outBpm = mainProc?.bpm ?: 0f
                val earlyMixNow = mixNow && (pos < 4_000L || outBpm <= 0f)
                if (earlyMixNow) {
                    forceMixNow = false
                    webServer.addLog("AMIX", "mix-now suppressed: pos=${pos}ms bpm=$outBpm — hard skip")
                    logAction("mix-now suppressed (early/unknown bpm) → hard skip")
                    hardNext()
                }
                // Skip reasons (once per song): inside the fire window but the arm block below
                // won't run — say why, so intermittent "AutoMix didn't kick in" reports are
                // diagnosable from the log instead of silent. (gapless + vocal-defer already log.)
                if (dur <= 0L && amSkipLoggedForSongId != curId) {
                    amSkipLoggedForSongId = curId
                    webServer.addLog("AMIX", "skip reason: duration unknown (dur=$dur) — fire window never computes")
                }
                if ((autoMixEnabled || s.crossfadeEnabled) && dur > 0 && remaining in 0..fireWindow &&
                    !crossfadeInProgress && amSkipLoggedForSongId != curId) {
                    val nextForReason = s.userQueue.firstOrNull()
                        ?: s.queue.getOrNull(nextIdx)
                        ?: s.queue.firstOrNull().takeIf { wrapsToStart }
                    val reason = when {
                        vocalDefer -> null // already logged with detail above
                        !hasNext -> "no next song (repeat-one or end of queue)"
                        !s.isFullStream -> "not full stream (preview/no MUT) — crossfade needs full stream"
                        nextForReason != null && nextForReason.id == crossfadeSkipSongId ->
                            "next song marked skip after an earlier cfExo failure"
                        else -> null
                    }
                    if (reason != null) {
                        amSkipLoggedForSongId = curId
                        webServer.addLog("AMIX", "skip reason: $reason (remaining=${remaining}ms)")
                    }
                }
                if (!earlyMixNow && !vocalDefer && dur > 0 && hasNext && (s.crossfadeEnabled || autoMixEnabled) &&
                    (remaining in 0..fireWindow || amBeatStart || dynamicFire || mixNow)) {
                    if (mixNow) { forceMixNow = false; webServer.addLog("AMIX", "mix-now firing at pos=${pos}ms remaining=${remaining}ms") }
                    if (dynamicFire) { dynamicFiredSongId = curId; webServer.addLog("AMIX", "dynamic: mix-in at pos=${pos}ms remaining=${remaining}ms e=%.2f peak=%.2f".format(e, songEnergyPeak)) }
                    val nextSong = s.userQueue.firstOrNull()
                        ?: s.queue.getOrNull(nextIdx)
                        ?: s.queue.firstOrNull().takeIf { wrapsToStart }
                    if (cfWindowLoggedForSongId != s.queue.getOrNull(s.queueIndex)?.id) {
                        webServer.addLog("CFXO", "crossfade window: remaining=${remaining}ms next=${nextSong?.title} isFullStream=${s.isFullStream} enabled=${s.crossfadeEnabled} skip=${nextSong?.id == crossfadeSkipSongId}")
                    }
                    // Gapless: consecutive tracks off the same album were often mastered
                    // to run continuous (live records, mixes, segued sides). Fading them
                    // talks over the transition the artist built, so hand off cleanly
                    // instead. albumId is null on some library rows — fall back to name.
                    val cur = s.queue.getOrNull(s.queueIndex)
                    val sameAlbum = cur != null && nextSong != null &&
                        (if (cur.albumId != null && nextSong.albumId != null) cur.albumId == nextSong.albumId
                         else cur.albumName.isNotBlank() && cur.albumName == nextSong.albumName)
                    val consecutive = cur?.trackNumber != null && nextSong?.trackNumber != null &&
                        nextSong.trackNumber == cur.trackNumber + 1
                    val gapless = sameAlbum && consecutive && s.userQueue.isEmpty()
                    // Log once per song, not once per 200ms poll — this block re-evaluates
                    // for the whole crossfade window and each addLog is an HTTP POST.
                    if (cfWindowLoggedForSongId != cur?.id) {
                        cfWindowLoggedForSongId = cur?.id
                        if (gapless) {
                            webServer.addLog("CFXO", "gapless: same album consecutive tracks — no fade into ${nextSong?.title}")
                        }
                    }
                    val abortPairNow = "${s.queue.getOrNull(s.queueIndex)?.id}>${nextSong?.id}"
                    val plainFallback = nextSong != null && crossfadePlainFallbackPair == abortPairNow && !crossfadePlainAttempted
                    // Under ~5s left, AutoMix's own prep (BPM probe + tempo-lock + the pre-wait for a
                    // cold decrypt) doesn't reliably fit before the song just ends on its own — that's
                    // what ate EVERLASTING: its fallback-to-AAC decrypt + pre-wait ran past the natural
                    // end of the outgoing track, the pre-wait aborted the mix, and the hard "song ended"
                    // advance then skipped straight to the next-next queue slot instead of ever playing
                    // it. Below this budget, skip AutoMix's extra work entirely and just do the plain
                    // equal-power crossfade — same as `plainFallback` elsewhere in this block.
                    val amAllowed = autoMixEnabled && !plainFallback && remaining > 5_000L
                    if (nextSong != null && s.isFullStream && !gapless && (nextSong.id != crossfadeSkipSongId || plainFallback) &&
                        (crossfadeLastAbortMs == 0L || System.currentTimeMillis() - crossfadeLastAbortMs >= 8_000L)) {
                        if (plainFallback) {
                            crossfadePlainAttempted = true
                            webServer.addLog("AMIX", "mix: AutoMix deck aborted at cap — plain crossfade fallback (proxy deck, no tempo-lock) for ${nextSong.title}")
                        }
                        crossfadeInProgress = true
                        crossfadeOutgoingSong = cur   // so prev() mid-mix can return to the outgoing song
                        // Planner-lite (natural fires only; skip/wand mix-now keeps today's
                        // instant behaviour): entry offset / fade cap / duck / stretch cap
                        // scored from sung spans + Spotify keys. Fail-open defaults.
                        val mixPlan = if (amAllowed && !mixNow) {
                            planMixLite(
                                posMs = pos, fadeMs = amFadeMs,
                                outLines = s.lyrics,
                                inLines = lyricsCache[nextSong.id] ?: emptyList(),
                                outKey = cur?.id?.let { audioFeaturesCache[it]?.key },
                                inKey = audioFeaturesCache[nextSong.id]?.key,
                            )
                        } else MixPlanLite()
                        if (mixPlan.note.isNotBlank() || mixPlan.entryOffsetMs > 0) {
                            webServer.addLog("AMIX", "plan: ${mixPlan.note} duck=${mixPlan.duckOutgoing} stretchCap=${mixPlan.stretchCap} → ${nextSong.title}")
                        }
                        // Start fading the outgoing lyrics out NOW — before the midpoint flip — so the
                        // previous song's lines don't keep scrolling through the first half of the fade.
                        _state.update { it.copy(crossfadeActive = true) }
                        // buildCrossfadeExo has no DRM of its own, so in standalone mode
                        // the fade partner must get a Widevine source too — otherwise it
                        // fetches a proxy URL that may not even be reachable, errors out,
                        // and every transition silently degrades to a hard cut.
                        // Plain fallback forces the proxy deck: the standalone/Widevine deck is
                        // what just failed, so retrying it (even un-tempo-locked) would loop.
                        val cfStandalone = if (plainFallback) false else useStandalone()
                        val cfExo = buildCrossfadeExo().also { e ->
                            e.volume = 0f
                            // Per-deck Sing gate for the INCOMING song (see VocalAttenuationProcessor.trackAllowed).
                            cfVocal?.trackAllowed = nextSong.isVocalAttenuationAllowed
                            cfGain?.assignedTrackKey = nextSong.id   // incoming deck levels/measures under ITS key
                            // AutoMix: let the incoming player's beat proc run (onset-only) during the
                            // vol-0 lead so we have its BPM to tempo-match. buildCrossfadeExo just set cfProc.
                            if (amAllowed) cfProc?.probe = true
                            if (!cfStandalone) {
                                e.setMediaItem(buildMediaItem(nextSong, repo.streamUrl(nextSong.id)))
                                if (mixPlan.entryOffsetMs > 0) e.seekTo(mixPlan.entryOffsetMs)
                                e.prepare()
                                e.play()
                            }
                        }
                        if (cfStandalone) {
                            viewModelScope.launch {
                                // DRM failsafe for the mix deck (mirrors the main player's onPlayerError
                                // chain): standalone source → its catalog copy on-device → proxy ONLY if
                                // reachable. Poking a dead proxy here was the ERROR_CODE_DRM_LICENSE_
                                // ACQUISITION_FAILED stuck-mix bug when a track couldn't be licensed
                                // on-device and the server was off.
                                val src = buildStandaloneSource(nextSong) ?: run {
                                    val mut = mutPrefs.getMUT()
                                    val catId = runCatching {
                                        appleClient.resolveCatalogFor(nextSong.id, mut)
                                            ?: appleClient.searchCatalogSongId(nextSong.title, nextSong.artistName, mut, nextSong.durationMs)
                                    }.getOrNull()
                                    if (catId != null) {
                                        webServer.addLog("AMIX", "mix: on-device source failed for ${nextSong.title} — trying catalog copy $catId")
                                        buildStandaloneSource(nextSong.copy(id = catId))
                                    } else null
                                }
                                when {
                                    src != null -> {
                                        cfExo.setMediaSource(src)
                                        if (mixPlan.entryOffsetMs > 0) cfExo.seekTo(mixPlan.entryOffsetMs)
                                        cfExo.prepare(); cfExo.play()
                                    }
                                    serverPrefs.serverReachable -> {
                                        cfExo.setMediaItem(buildMediaItem(nextSong, repo.streamUrl(nextSong.id)))
                                        if (mixPlan.entryOffsetMs > 0) cfExo.seekTo(mixPlan.entryOffsetMs)
                                        cfExo.prepare(); cfExo.play()
                                    }
                                    else -> {
                                        // Nothing can play this track on-device and the proxy is down:
                                        // abort the crossfade (don't touch the proxy, don't fade into a
                                        // dead deck) and keep the current song playing. Mark the track so
                                        // the next natural advance plays it through the main path, which
                                        // has the full retry/skip failsafe.
                                        webServer.addLog("ERROR", "DRM: couldn't decrypt \"${nextSong.title}\" on-device, server down — mix aborted, current song continues")
                                        // (no toast — see cfExo errListener: mix abort ≠ playback failure)
                                        crossfadeSkipSongId = nextSong.id
                                        crossfadeInProgress = false; crossfadeExo = null
                                        cfExoErrListener?.let { runCatching { cfExo.removeListener(it) } }; cfExoErrListener = null
                                        try { cfExo.stop(); cfExo.release() } catch (_: Exception) {}
                                        _state.update { it.copy(crossfadeActive = false) }
                                        // Revert-with-lyrics: outgoing song still on screen — reload its lyrics if cleared.
                                        val curNowId = _state.value.currentSong?.id
                                        if (curNowId != null && _state.value.lyrics.isEmpty()) { loadLyrics(curNowId); loadMotion(curNowId) }
                                    }
                                }
                            }
                        }
                        val preFadeQueue = s.queue; val preFadeIdx = s.queueIndex; val preFadeUserQueue = s.userQueue
                        val newUserQueue = if (s.userQueue.isNotEmpty()) s.userQueue.drop(1) else s.userQueue
                        val newQueue = if (s.userQueue.isNotEmpty()) {
                            s.queue.toMutableList().also { it.add((s.queueIndex + 1).coerceIn(0, it.size), nextSong) }
                        } else s.queue
                        // Repeat All off the end of the queue wraps to 0; coerceIn would
                        // otherwise clamp to lastIndex and leave the index on the song
                        // we're fading *out* of.
                        val actualNextIdx = if (wrapsToStart && s.userQueue.isEmpty()) 0
                            else (s.queueIndex + 1).coerceIn(0, newQueue.lastIndex)
                        val errListener = object : Player.Listener {
                            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                webServer.addLog("CFXO", "cfExo error: ${error.errorCodeName} — restoring old player")
                                if (error.errorCodeName.contains("DRM")) {
                                    // Log only, NO toast: a mix-deck abort is not a playback failure —
                                    // the current song keeps playing and loads the target on advance
                                    // (the toast version read as "DRM failed" while the song loaded fine).
                                    webServer.addLog("ERROR", "DRM: couldn't decrypt \"${nextSong.title}\" (${error.errorCodeName})")
                                }
                                fadeJob?.cancel()
                                crossfadeInProgress = false; crossfadeExo = null; cfExoErrListener = null
                                noteCrossfadeAbort(nextSong.id, preFadeQueue.getOrNull(preFadeIdx)?.id)
                                cfExo.removeListener(this); cfExo.release()
                                player.volume = 1f
                                // Aborted mix: the outgoing song keeps playing — clear its vocal duck
                                // (mainVocal is still the outgoing deck unless already promoted, in which
                                // case its duck is 0 anyway) and restore ITS Sing gate, which flipDisplay
                                // may have overwritten with the incoming song's.
                                mainVocal?.duckOverride = 0f
                                val prevSong = preFadeQueue.getOrNull(preFadeIdx)
                                com.applemusicktv.media.VocalAttenuationProcessor.allowed =
                                    prevSong?.isVocalAttenuationAllowed ?: true
                                // cfExo almost always fails at prepare — BEFORE the midpoint display flip —
                                // so the old song is still on screen. Only wipe + reload motion/lyrics if
                                // the display had actually flipped to the incoming track; otherwise leaving
                                // them alone avoids a needless motion "reload" flicker. And ALWAYS clear
                                // crossfadeActive here, or the "Mixing" pill stays stuck on after the error.
                                val flipped = _state.value.currentSong?.id != prevSong?.id
                                _state.update { it.copy(
                                    currentSong = prevSong, song = prevSong,
                                    queue = preFadeQueue, queueIndex = preFadeIdx, userQueue = preFadeUserQueue,
                                    crossfadeActive = false,
                                    lyrics = if (flipped) emptyList() else it.lyrics,
                                    motionUrl = if (flipped) null else it.motionUrl,
                                )}
                                // Reverted to the outgoing song: always re-assert ITS lyrics/motion (not only when flipped) so a failed mix leaves lyrics on.
                                if (prevSong != null && (flipped || _state.value.lyrics.isEmpty())) { loadLyrics(prevSong.id); loadMotion(prevSong.id) }
                            }
                        }
                        cfExoErrListener = errListener
                        cfExo.addListener(errListener)
                        crossfadeExo = cfExo
                        val oldPlayer = player
                        // DO NOT flip the on-screen song here. The old track is still the AUDIBLE one for
                        // the first half of the fade — flipping now showed the incoming song's art/title/
                        // lyrics while you still heard the outgoing song ("playing Ice Cube with Michael
                        // Jackson on screen"). The display + queue flip happens at the fade MIDPOINT below,
                        // once the incoming track is the louder one (same point the beat bus hands over).
                        // Cap by the user's transition setting itself (NOT +beat-arm: the arm only
                        // shifts WHEN we fire, it must not lengthen the fade — with the pre-wait and
                        // settle on top, +2.5s made a 6s setting run ~13.5s end-to-end).
                        val fadeDurationMs = if (amAllowed) remaining.coerceIn(300L, mixPlan.fadeCapMs ?: amFadeMs)
                                             else remaining.coerceIn(300L, crossfadeDurationMs)
                        // Mid-song fire (skip / Dynamic / Later-Half mix-now): the incoming track
                        // may not be decoded yet, so the fade job pre-waits for cfExo READY below
                        // instead of fading into silence then snapping back. Natural end-of-song
                        // fires (remaining <= amFadeMs) keep today's behaviour — no pre-wait.
                        val midSong = remaining > amFadeMs + 3000
                        // Cancel the song-start fade-in first. On a track shorter than
                        // ~2x the crossfade length the two windows overlap, and without
                        // this both jobs drive the same player's volume — one up, one
                        // down — and the old job is orphaned when the field is reassigned.
                        fadeJob?.cancel()
                        // AutoMix: equal-power fade + tempo-lock the incoming track. Captured here so
                        // the fade loop reads a stable snapshot. outProc = the player we're fading OUT
                        // (currently the active beat proc); cfProc = the incoming one, measuring its BPM
                        // during this lead because we set probe=true above. Nothing below runs when off.
                        val amOn = amAllowed
                        val outProc = mainProc
                        val inProc = cfProc
                        val outVocal = mainVocal   // duck THIS player's vocals first (the outgoing song)
                        crossfadeOutVocal = outVocal
                        val outSongId = _state.value.currentSong?.id
                        fadeJob = viewModelScope.launch {
                            val startVol = oldPlayer.volume
                            var tempoLocked = false
                            // Vocal duck (planner-lite): smoothed gain dipping the OUTGOING
                            // deck while both decks are inside sung spans — the incoming
                            // voice takes the foreground instead of two voices at full level.
                            var duckGain = 1f
                            // Hand the beat bus to the incoming song once it's the louder
                            // one. Otherwise the visuals pulse to the outgoing song's tail
                            // (often a quiet outro) for the whole crossfade and read as dead.
                            var beatPromoted = false
                            var displayFlipped = false
                            // Flip the on-screen song (art/title/lyrics/motion/queue) to the incoming track
                            // once it's the dominant one — matches what you HEAR, no more wrong-song-on-screen.
                            fun flipDisplay() {
                                if (displayFlipped) return
                                displayFlipped = true
                                webServer.addLog("AMIX", "display flip → ${nextSong.title}")
                                // Fade-promoted songs never pass through playQueueItem, so
                                // commit the incoming track's Sing gate here (the processor
                                // ramps mix smoothly, so flipping the gate mid-fade is click-free).
                                com.applemusicktv.media.VocalAttenuationProcessor.allowed = nextSong.isVocalAttenuationAllowed
                                _state.update { it.copy(
                                    currentSong = nextSong, song = nextSong, lyrics = emptyList(), motionUrl = null,
                                    queue = newQueue, queueIndex = actualNextIdx, userQueue = newUserQueue,
                                    progressMs = 0L, crossfadeActive = false, servedCodec = "",
                                )}
                                loadLyrics(nextSong.id); loadMotion(nextSong.id)
                                if (nextSong.artistId == null || nextSong.albumId == null) enrichSongIds(nextSong.id)
                            }
                            // Expose the flip so a mid-mix skip (next() override) can commit the
                            // incoming song instantly — idempotent via displayFlipped.
                            crossfadeCommitFlip = { flipDisplay() }
                            // PRE-WAIT (all fires): hold the outgoing player at full volume until
                            // cfExo is actually decoded (STATE_READY) BEFORE touching any volume.
                            // The old code faded into a still-buffering cfExo, then after the fade
                            // restored oldPlayer.volume=1 ("abruptly back to song 1") and did a
                            // second quick fade. A mid-song-only wait (previous fix) didn't cover
                            // natural/beat-arm fires or a >10s standalone decrypt build.
                            // Timeout ⇒ ABORT before the fade ever starts: release cfExo, old track
                            // keeps playing untouched (natural fires just end → normal advance).
                            // Budget: nearly all remaining song time (600ms min-fade reserve, capped
                            // 15s) — the old 8s cap aborted cold standalone decrypts (10-20s on this
                            // device) that would have landed inside a 10-16s transition window; and a
                            // timeout no longer poisons the pair (see noteCrossfadeAbort), so a retry
                            // on the now-warm cache can still fire inside the window.
                            val preWaitTimeoutMs = if (midSong) 15_000L else (remaining - 600L).coerceIn(1_000L, 15_000L)
                            val waitStart = System.currentTimeMillis()
                            while (cfExo.playbackState != Player.STATE_READY &&
                                System.currentTimeMillis() - waitStart < preWaitTimeoutMs &&
                                crossfadeInProgress && crossfadeExo != null) {
                                delay(100)
                            }
                            if (!crossfadeInProgress || crossfadeExo == null) return@launch
                            var waitedMs = System.currentTimeMillis() - waitStart
                            if (cfExo.playbackState != Player.STATE_READY) {
                                webServer.addLog("AMIX", "AMIX pre-wait: timed out after ${waitedMs}ms (state=${cfExo.playbackState}) — aborting before fade, old track continues")
                                crossfadeInProgress = false; crossfadeExo = null; cfExoErrListener = null
                                noteCrossfadeAbort(nextSong.id, outSongId)
                                cfExo.removeListener(errListener)
                                try { cfExo.stop(); cfExo.release() } catch (_: Exception) {}
                                oldPlayer.volume = startVol
                                _state.update { it.copy(crossfadeActive = false) }
                                // Reverted before the fade started: re-assert outgoing lyrics/motion if empty.
                                if (outSongId != null && _state.value.lyrics.isEmpty()) { loadLyrics(outSongId); loadMotion(outSongId) }
                                return@launch
                            }
                            webServer.addLog("AMIX", "AMIX pre-wait: cfExo ready in ${waitedMs}ms")
                            // Standalone tempo-lock needs the incoming BPM measured, not guessed:
                            // Spotify features are unavailable without the proxy, and the onset
                            // probe needs a few seconds of audio. When the fire is early/dynamic
                            // (plenty of track left), hold the fade start (incoming deck muted,
                            // outgoing still full) until cfProc estimates a BPM or budget ends.
                            if (amOn && (inProc?.bpm ?: 0f) <= 0f && audioFeaturesCache[nextSong.id] == null) {
                                val bpmWaitMs = (remaining - fadeDurationMs - 2_000L).coerceIn(0L, 12_000L)
                                if (bpmWaitMs > 0) {
                                    webServer.addLog("AMIX", "probe: waiting up to ${bpmWaitMs}ms for incoming BPM (muted lead)")
                                    val probeStart = System.currentTimeMillis()
                                    while (System.currentTimeMillis() - probeStart < bpmWaitMs &&
                                        crossfadeInProgress && crossfadeExo != null &&
                                        (inProc?.bpm ?: 0f) <= 0f) {
                                        delay(200)
                                    }
                                    val probedMs = System.currentTimeMillis() - probeStart
                                    waitedMs += probedMs
                                    webServer.addLog("AMIX", "probe: incoming bpm=${inProc?.bpm} after ${probedMs}ms")
                                }
                            }
                            if (amOn) webServer.addLog("AMIX", "fade start: equal-power, probing incoming BPM (out=${outProc?.bpm})")
                            // The setting budgets the WHOLE transition: pre-wait time (cold decrypt)
                            // is subtracted from the fade (300ms grace for a warm deck), so a warm
                            // fire still gets the full fade and a cold one stays inside the setting.
                            val effectiveFadeMs = (fadeDurationMs - (waitedMs - 300L).coerceAtLeast(0L))
                                .coerceIn(if (midSong) 1_500L else 600L, fadeDurationMs)
                            val steps = 50
                            val stepMs = effectiveFadeMs / steps
                            // Flip the visuals ~1s BEFORE the audio midpoint — the on-screen song was
                            // changing a touch late. Clamp so very short fades still flip around their
                            // middle (never at step 0).
                            // ~1s before the equal-power midpoint (sin=cos at 0.5), clamped so
                            // even very long mix-now fades flip around the perceptual handover —
                            // never at the very end. (Was coerceIn(0.12,0.5): a 0.12 floor let
                            // short effective fades flip early, and nothing logged the moment.)
                            val flipFrac = ((effectiveFadeMs / 2f - 1000f) / effectiveFadeMs).coerceIn(0.35f, 0.5f)
                            for (i in 1..steps) {
                                val frac = i.toFloat() / steps
                                if (amOn) {
                                    // Equal-power (sin/cos): constant perceived loudness across the
                                    // overlap — a linear fade dips ~6 dB at the midpoint.
                                    val a = frac * (Math.PI.toFloat() / 2f)
                                    // Vocal-out: the FIRST thing to recede from song 1 is its vocals.
                                    // Ramp the outgoing player's vocal duck up over the first third of
                                    // the fade — fully ducked by frac=0.33 while the equal-power cos
                                    // curve still has it near full volume, so you hear its vocals drop
                                    // out before the track itself fades under song 2. (No-op on tracks
                                    // that forbid attenuation / mono — the processor gates those.)
                                    outVocal?.duckOverride = ((frac / 0.33f).coerceIn(0f, 1f)) * AUTOMIX_VOCAL_DUCK
                                    if (mixPlan.duckOutgoing) {
                                        val outPos = runCatching { oldPlayer.currentPosition }.getOrDefault(0L)
                                        val inPos = runCatching { cfExo.currentPosition }.getOrDefault(0L)
                                        val bothSung =
                                            mixPlan.outSpans?.any { outPos in it } == true &&
                                            mixPlan.inSpans?.any { inPos in it } == true
                                        // Drift away: the deeper into the fade, the further
                                        // song 1's voice recedes under song 2's (0.55 -> 0.30).
                                        val target = if (bothSung) (0.55f - 0.25f * frac).coerceAtLeast(0.30f) else 1f
                                        duckGain += (target - duckGain) * 0.35f
                                    }
                                    // Headroom 0.85 during the overlap: tempo-locked decks are
                                    // beat-aligned, so correlated transients (kick+snare together)
                                    // sum past 1.0 at the midpoint and clip ("fried speakers"
                                    // crunch after AutoMix). Settle after the loop restores cf to 1.0.
                                    oldPlayer.volume = (startVol * kotlin.math.cos(a) * duckGain * 0.85f).coerceIn(0f, 1f)
                                    cfExo.volume = (kotlin.math.sin(a) * 0.85f).coerceIn(0f, 1f)
                                    // Tempo-lock once both BPMs are known (cfProc needs a few seconds of
                                    // the incoming track first). Pitch-preserving via Media3's Sonic.
                                    if (!tempoLocked) {
                                        // Prefer Spotify's analysed BPM (prefetched) over on-device onset estimates.
                                        // Both-converge: each deck moves half-way (√ratio) to the shared tempo.
                                        val apiOut = outSongId?.let { audioFeaturesCache[it]?.bpm }?.toFloat()
                                        val apiIn = audioFeaturesCache[nextSong.id]?.bpm?.toFloat()
                                        val outBpm = apiOut ?: (outProc?.bpm ?: 0f)
                                        val inBpm = apiIn ?: (inProc?.bpm ?: 0f)
                                        val pair = autoMixSpeedPair(outBpm, inBpm, mixPlan.stretchCap)
                                        if (pair != null) {
                                            val outSpeed = pair.first
                                            val inSpeed = pair.second
                                            // <=1% correction on the incoming deck: resample instead of
                                            // Sonic (pitch drifts <17 cents, restored after the swap).
                                            val resample = kotlin.math.abs(inSpeed - 1f) <= 0.01f
                                            runCatching { cfExo.setPlaybackParameters(androidx.media3.common.PlaybackParameters(inSpeed, if (resample) inSpeed else 1f)) }
                                            // Outgoing deck pitch-preserves its half — it is fading out and
                                            // released at the swap, so no restore needed for it.
                                            runCatching { oldPlayer.setPlaybackParameters(androidx.media3.common.PlaybackParameters(outSpeed, 1f)) }
                                            amSpeedPlayer = cfExo; amResample = resample
                                            tempoLocked = true
                                            webServer.addLog("AMIX", "tempo lock (both converge): out=$outBpm×${"%.3f".format(outSpeed)} in=$inBpm×${"%.3f".format(inSpeed)} src=${if (apiOut != null || apiIn != null) "api" else "onset"}")
                                        }
                                    }
                                } else {
                                    oldPlayer.volume = (startVol * (1f - frac)).coerceAtLeast(0f)
                                    cfExo.volume = frac.coerceAtMost(1f)
                                }
                                if (frac >= flipFrac) {
                                    flipDisplay()
                                    if (!beatPromoted && cfExo.playbackState == Player.STATE_READY) {
                                        promoteCrossfadeBeat(); beatPromoted = true
                                    }
                                }
                                delay(stepMs)
                            }
                            // NOTE: do NOT clear the outgoing vocal duck here. The settle below (and the
                            // buffering-hold) still plays the old deck at descending volume — clearing
                            // the duck now resurrects its vocals for that tail ("vocals gone, then back").
                            // It is cleared just before oldPlayer is released.
                            // AutoMix: if it never tempo-locked, say why (so the log shows WHY it sounded
                            // like a plain fade — BPM unknown, or the two tracks were > ±8% apart).
                            if (amOn && !tempoLocked) webServer.addLog("AMIX", "no tempo lock (equal-power only): out=${outProc?.bpm} in=${inProc?.bpm} — bpm unknown or beyond pair tolerance (each deck ±${((mixPlan.stretchCap ?: autoMixMaxStretch) * 100).toInt()}%)")
                            // Guarantee the flip even if the loop exited early / never crossed 0.5.
                            flipDisplay()
                            if (!crossfadeInProgress || crossfadeExo == null) {
                                webServer.addLog("CFXO", "cfExo released during fade — aborting swap")
                                return@launch
                            }
                            // Defensive grace if cfExo regressed to BUFFERING after the pre-wait:
                            // HOLD the faded volumes (old=0, cf=1) — restoring oldPlayer.volume=1
                            // here was the audible snap back to song 1. Silence while buffering
                            // beats resurrecting the outgoing track; the swap lands when ready.
                            if (cfExo.playbackState == Player.STATE_BUFFERING) {
                                val waitMs = if (serverPrefs.serverReachable) 8_000L else 0L
                                webServer.addLog("CFXO", "cfExo buffering after fade — holding faded volumes, waiting ${waitMs}ms (reachable=${serverPrefs.serverReachable})")
                                oldPlayer.volume = 0f; cfExo.volume = 1f
                                val deadline = System.currentTimeMillis() + waitMs
                                while (cfExo.playbackState == Player.STATE_BUFFERING
                                    && System.currentTimeMillis() < deadline
                                    && crossfadeInProgress) {
                                    delay(100)
                                }
                            }
                            if (!crossfadeInProgress || crossfadeExo == null) {
                                webServer.addLog("CFXO", "cfExo released while waiting for ready — aborting")
                                return@launch
                            }
                            if (cfExo.playbackState == Player.STATE_READY) {
                                // Settle fade from the CURRENT volumes (normally old≈0/cf≈1, i.e.
                                // already done). Interpolating from captured volumes — NOT from
                                // (1-f)/f — so this can never re-raise the outgoing track.
                                val oldFrom = oldPlayer.volume; val cfFrom = cfExo.volume
                                val qSteps = 6
                                repeat(qSteps) { i ->
                                    val f = (i + 1).toFloat() / qSteps
                                    oldPlayer.volume = (oldFrom * (1f - f)).coerceIn(0f, 1f)
                                    cfExo.volume = (cfFrom + (1f - cfFrom) * f).coerceIn(0f, 1f)
                                    delay(60)
                                }
                                oldPlayer.removeListener(playerListener)
                                outVocal?.duckOverride = 0f
                                oldPlayer.volume = 0f; oldPlayer.stop(); oldPlayer.release()
                                cfExo.removeListener(errListener); cfExoErrListener = null
                                cfExo.addListener(playerListener)
                                player = cfExo; crossfadeExo = null; crossfadeInProgress = false
                                promoteCrossfadeBeat()
                                restoreAutoMixSpeed()   // glide a tempo-locked incoming track back to 1×
                                webServer.addLog("CFXO", "fade complete → cfExo isPlaying=${cfExo.isPlaying}")
                                // The main player's FMT log fires on STATE_READY, which the crossfade
                                // deck already passed before the swap — report its format here so
                                // crossfade-arrived tracks get codec/bitrate/channels in the logs too.
                                run {
                                    val f = cfExo.audioFormat
                                    val served = when {
                                        f?.sampleMimeType == "audio/eac3" ||
                                            f?.sampleMimeType == "audio/eac3-joc" -> if ((f.channelCount ?: 2) >= 6) "Atmos" else "Dolby"
                                        f?.sampleMimeType == "audio/flac" -> if ((f.sampleRate ?: 0) > 48000) "Hi-Res" else "Lossless"
                                        f?.sampleMimeType == "audio/alac" -> if ((f.sampleRate ?: 0) > 48000) "Hi-Res" else "Lossless"
                                        else -> ""
                                    }
                                    if (served.isNotEmpty()) _state.update { it.copy(servedCodec = served) }
                                    mainGain?.referenceTierNow = isReferenceTier(served)
                                    val cleanId = nextSong.id.replace(Regex("[^A-Za-z0-9._-]"), "_")
                                    val isNativeLocal = listOf("flac", "m4a").any { ext ->
                                        java.io.File(context.cacheDir, "lossless2/$cleanId.$ext").let { it.exists() && it.length() > 1_000_000 }
                                    }
                                    webServer.addLog(
                                        "FMT",
                                        "codec=${f?.sampleMimeType ?: "?"} " +
                                            "bitrate=${f?.bitrate ?: -1} rate=${f?.sampleRate ?: -1}Hz " +
                                            "ch=${f?.channelCount ?: -1} enc=${f?.pcmEncoding ?: -1} " +
                                            "path=${if (isNativeLocal) "native" else if (cfStandalone) "standalone" else "proxy"} " +
                                            "buffered=${cfExo.bufferedPercentage}% via=crossfade",
                                    )
                                }
                                mediaSession?.release(); mediaSession = buildMediaSession(cfExo)
                                _state.update { it.copy(isPlaying = cfExo.isPlaying) }
                                val sNow = _state.value
                                val prefetchNext = sNow.userQueue.firstOrNull() ?: sNow.queue.getOrNull(sNow.queueIndex + 1)
                                if (prefetchNext != null && preloadedForSongId != prefetchNext.id) {
                                    preloadedForSongId = prefetchNext.id; prefetchSong(prefetchNext)
                                }
                            } else {
                                webServer.addLog("CFXO", "cfExo state=${cfExo.playbackState} — giving up, playing next directly")
                                crossfadeInProgress = false; crossfadeExo = null; cfExoErrListener = null
                                try { cfExo.removeListener(errListener); cfExo.stop(); cfExo.release() } catch (_: Exception) {}
                                outVocal?.duckOverride = 0f
                                oldPlayer.volume = 1f
                                playQueueItem(_state.value.queueIndex, skipFadeIn = true)
                            }
                        }
                    }
                }
            }

            delay(if (playing && nowPlayingVisible) 200L else if (playing) 1_000L else 500L)
        }
    }

    private fun buildMediaItem(song: Song, uri: String) = MediaItem.Builder()
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(song.title)
                .setArtist(song.artistName)
                .setAlbumTitle(song.albumName)
                .setArtworkUri(song.artworkUrl(600)?.let { android.net.Uri.parse(it) })
                .build()
        ).build()

    fun showNotification(title: String, body: String, id: Int = 42) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "am_alerts"
        if (nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Apple Music Alerts", NotificationManager.IMPORTANCE_HIGH)
                    .also { it.description = "Auth and service alerts" }
            )
        }
        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(id, notif)
    }

    private suspend fun checkAppleServiceStatus() {
        val result = repo.getAppleStatus().getOrNull() ?: return
        if (!result.ok) {
            val affected = result.services
                .filter { it.status != "operational" }
                .joinToString(", ") { it.name }
                .ifEmpty { "Apple Music" }
            webServer.addLog("SVCMON", "Apple service issue detected — $affected")
            showNotification(
                title = "Apple Music — Service Disruption",
                body  = "Upstream issue detected ($affected). Expect degraded performance.",
                id    = 43,
            )
        }
    }

    private fun showAuthNotification() {
        val url = webServer.serverUrl().replace(":8080", "").let { "$it:8080" }
        showNotification(
            title = "Action Required — Token Expired",
            body  = "Your Apple Music session has ended. Visit $url to re-authenticate.",
            id    = 42,
        )
    }

    @Volatile private var lastNativeSessionExpiredNotifyMs = 0L

    /**
     * Confirmed against the original Python Hiro reference (session.py classify_session_failure):
     * a bare HTTP 401/403 from the native dispatch call is UNCONDITIONALLY treated as an expired
     * session there, triggering automatic relogin from a stored password/password-provider. We
     * never store the native password (by design — it only ever lives in memory during the 2FA
     * retry, see ProfileSwitcherViewModel), so we can't silently relogin the same way; the native
     * acquire path was instead just failing over to AAC on every track with nothing user-visible,
     * which is why lossless/Atmos looked "broken" rather than "needs a fresh sign-in." Surface it
     * like the MUT-expiry notification, rate-limited to once an hour so it doesn't fire per-track.
     */
    private fun maybeNotifyNativeSessionExpired(message: String?) {
        if (message == null || !(" HTTP 401" in message || " HTTP 403" in message)) return
        profilePrefs.setNativeExpired(true)
        val now = System.currentTimeMillis()
        if (now - lastNativeSessionExpiredNotifyMs < 3_600_000L) return
        lastNativeSessionExpiredNotifyMs = now
        toast("Lossless/Atmos sign-in expired — sign in again from your phone (Account)")
    }

    override fun onCleared() {
        audioDeviceCallback?.let {
            runCatching { context.getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(it) }
        }
        audioDeviceCallback = null
        webServer.guestAddToQueue = null
        webServer.guestPlayNext = null
        webServer.guestMoveUserQueue = null
        webServer.guestTogglePlayPause = null
        webServer.guestPlayUserQueue = null
        webServer.guestJumpMainQueue = null
        webServer.guestStateProvider = null
        saveState()
        lyricsJob?.cancel()
        motionJob?.cancel()
        fadeJob?.cancel()
        stopNotification()
        com.applemusicktv.media.NowPlayingNotificationState.session = null
        mediaSession?.release()
        mediaSession = null
        crossfadeExo?.let { cfExoErrListener?.let { l -> it.removeListener(l) }; it.stop(); it.release() }
        crossfadeExo = null; cfExoErrListener = null
        player.stop()
        player.clearMediaItems()
        player.release()
        super.onCleared()
    }
}
