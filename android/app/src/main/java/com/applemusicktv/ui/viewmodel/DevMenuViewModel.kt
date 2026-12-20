package com.applemusicktv.ui.viewmodel

import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.applemusicktv.data.CrossfadePreferences
import com.applemusicktv.data.AudioQualityPreferences
import com.applemusicktv.data.AccentStore
import com.applemusicktv.data.ProfilePreferences
import com.applemusicktv.data.LyricsOffsetPreferences
import com.applemusicktv.data.MutPreferences
import com.applemusicktv.data.ServerPreferences
import com.applemusicktv.data.StandalonePreferences
import com.applemusicktv.data.repository.MusicRepository
import com.applemusicktv.media.BeatAnalyzer
import com.applemusicktv.data.NetworkLog
import com.applemusicktv.media.InAppWebServer
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject

data class LogEntry(val level: String, val message: String)

data class DevMenuState(
    val serverOk:       Boolean        = false,
    val hasBearer:      Boolean        = false,
    val hasMUT:         Boolean        = false,
    val mutSetAt:       String?        = null,
    val webServerUrl:   String         = "",
    val pcServerIp:     String         = "",
    val standaloneMode: Boolean        = false,
    val standaloneOn:   Boolean        = false,
    /** Raw standalone toggle is ON but a quality tier + device profile overrides it (PC lossless wins). */
    val standaloneOverridden: Boolean = false,
    val losslessOn:     Boolean        = false,
    val hiResOn:        Boolean        = false,
    val atmosOn:        Boolean        = false,
    val loadBestFirstOn: Boolean       = false,
    val atmosPassthroughOn: Boolean    = false,
    val activeProfileKind: String = "mut",    val accentLabel: String = "Apple Red",    val lyricsOffsetMs: Long           = 0L,
    val crossfadeMs:    Long           = 7_000L,
    val beatLatencyMs:  Long           = 0L,
    val logs:           List<LogEntry> = emptyList(),
    /** The phone page asked the TV to open the Apple sign-in (keyboard relay option). */
    val openSignIn:     Boolean        = false,
    /** Settings "Advanced" master toggle — visibility only; never disables a feature. */
    val advanced:       Boolean        = false,
    /** Native (Kotlin Hiro) login state for the Audio Quality pane. */
    val nativeHiroSignedIn: Boolean = false,
    val nativeHiroBusy: Boolean = false,
    /** Last login attempt hit Apple's 2FA challenge — the pane must show the code box. */
    val nativeHiroNeedsCode: Boolean = false,
    /** Human-readable result of the last native login attempt (shown in the pane). */
    val nativeHiroStatus: String = "",
    /** Email of the native account when known — shown instead of a generic "native login". */
    val nativeHiroEmail: String = "",
)

@HiltViewModel
class DevMenuViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val repo: MusicRepository,
    private val webServer: InAppWebServer,
    private val guestQueuePrefs: com.applemusicktv.data.GuestQueuePreferences,
    private val mutPrefs: MutPreferences,
    private val serverPrefs: ServerPreferences,
    private val lyricsOffsetPrefs: LyricsOffsetPreferences,
    private val crossfadePrefs: CrossfadePreferences,
    private val standalonePrefs: StandalonePreferences,
    private val qualityPrefs: AudioQualityPreferences,
    private val profilePrefs: ProfilePreferences,
    private val beatAnalyzer: BeatAnalyzer,
    private val nativeHiroProvider: com.applemusicktv.data.NativeHiroProvider,
    private val languagePrefs: com.applemusicktv.data.LanguagePreferences,
) : ViewModel() {

    fun languageOverride(): String = languagePrefs.override
    fun setLanguageOverride(code: String) { languagePrefs.override = code }

    private val prefs = context.getSharedPreferences("devmenu_prefs", Context.MODE_PRIVATE)
    private val appCtx: Context = context

    private val _state = MutableStateFlow(DevMenuState(
        webServerUrl   = webServer.serverUrl(),
        advanced       = prefs.getBoolean("advanced", false),
        pcServerIp     = serverPrefs.getPcServerIp(),
        lyricsOffsetMs = lyricsOffsetPrefs.getOffset(),
        crossfadeMs    = crossfadePrefs.getDuration(),
        beatLatencyMs  = beatAnalyzer.latencyMs,
        standaloneOn   = standalonePrefs.rawEnabled(),
        standaloneOverridden = standalonePrefs.qualityOverrideActive(),
        losslessOn     = qualityPrefs.isLossless(),
        hiResOn        = qualityPrefs.isHiRes(),
        atmosOn        = qualityPrefs.isAtmos(),
        loadBestFirstOn = qualityPrefs.loadBestFirst(),
        atmosPassthroughOn = qualityPrefs.atmosPassthrough(),
        activeProfileKind = (profilePrefs.activeType() ?: "mut"),        accentLabel = AccentStore.currentOption().label,
        nativeHiroSignedIn = runCatching { nativeHiroProvider.hiro.hasSessionCached() }.getOrDefault(false),
        nativeHiroEmail = runCatching { nativeHiroProvider.hiro.loadAccountEmail() }.getOrNull().orEmpty(),
    ))
    val state: StateFlow<DevMenuState> = _state

    /** Passed to AppleSignInScreen so the :8080/signin phone relay can type into its WebView. */
    val signInWebServer: InAppWebServer get() = webServer

    /** Guest Queue (S6) dialog prefs — level + rotating token. */
    val guestPrefs: com.applemusicktv.data.GuestQueuePreferences get() = guestQueuePrefs

    init {
        AccentStore.init(context)
        _state.update { it.copy(accentLabel = AccentStore.currentOption().label) }
        refresh()
        // TV's own LAN IP can change (DHCP) while Settings is open — keep the phone-server URL current.
        viewModelScope.launch {
            while (isActive) {
                val url = webServer.serverUrl()
                if (url != _state.value.webServerUrl) _state.update { it.copy(webServerUrl = url) }
                kotlinx.coroutines.delay(3_000)
            }
        }
        // Phone chose "type my Apple ID here" on :8080 → bring the sign-in up on this TV.
        viewModelScope.launch {
            webServer.signInRequested.collect { if (it) _state.update { s -> s.copy(openSignIn = true) } }
        }
        // Native login can be driven from the phone user page (:8080/signin) — mirror its
        // shared state into this pane so the TV status matches the phone page exactly.
        viewModelScope.launch {
            webServer.nativeLoginState.collect { ns ->
                _state.update { s -> s.copy(
                    nativeHiroBusy = ns.busy,
                    nativeHiroNeedsCode = ns.needsCode,
                    nativeHiroSignedIn = ns.signedIn || s.nativeHiroSignedIn,
                    nativeHiroStatus = ns.status,
                    nativeHiroEmail = ns.email.ifEmpty { s.nativeHiroEmail },
                ) }
            }
        }
    }

    /** The screen has acted on a phone sign-in request (dialog opened or already open). */
    fun consumeSignInRequest() {
        _state.update { it.copy(openSignIn = false) }
        webServer.signInRequested.value = false
    }

    /** Developer token used to init MusicKit JS in the on-TV "Connect to Apple Music" WebView. */
    suspend fun developerToken(): String? = runCatching { repo.getDeveloperToken() }.getOrNull()

    fun refresh(onDone: () -> Unit = {}) = viewModelScope.launch {
        _state.update { it.copy(webServerUrl = webServer.serverUrl()) }
        runCatching { repo.refreshProfiles() }
        log("INFO", "Refreshing status...")
        runCatching { repo.getAuthStatus() }.onSuccess { s ->
            val localHasMUT = mutPrefs.hasMUT()
            _state.update { it.copy(serverOk = true, hasBearer = s.hasBearer, hasMUT = localHasMUT, mutSetAt = s.mutSetAt, standaloneMode = false, activeProfileKind = (profilePrefs.activeType() ?: "mut")) }
            log(if (localHasMUT) "OK" else "WARN", "MUT: ${if (localHasMUT) "active" else "not set"}")
            log(if (s.hasBearer) "OK" else "WARN", "Bearer: ${if (s.hasBearer) "active" else "not ready"}")
        }.onFailure {
            // Standalone mode (no PC server) is the normal case — the token still lives locally, so read
            // it from prefs here too. Otherwise the Account section shows "Music-User-Token: not set" even
            // when it's saved, because hasMUT was only populated on the server-reachable path.
            _state.update { s -> s.copy(serverOk = false, standaloneMode = true, hasMUT = mutPrefs.hasMUT()) }
            // Only call it "unreachable" when the proxy is actually intended (PC configured +
            // standalone off). Proxy-off is a normal mode, not a failure.
            val proxyIntended = serverPrefs.hasPcServer() && !standalonePrefs.rawEnabled()
            if (proxyIntended) {
                log(if (mutPrefs.hasMUT()) "OK" else "WARN", "Server unreachable — standalone; MUT ${if (mutPrefs.hasMUT()) "active" else "not set"}")
            } else {
                log("INFO", "Standalone — PC proxy off; MUT ${if (mutPrefs.hasMUT()) "active" else "not set"}")
            }
        }
        onDone()   // reload Home/Library AFTER status (incl. reachability) is settled
    }

    fun recheckServer(playerVm: PlayerViewModel, onDone: () -> Unit = {}) = viewModelScope.launch {
        log("INFO", "Re-checking server...")
        playerVm.recheckServer().join()   // flips serverReachable FIRST
        refresh()
        onDone()                          // …then reload Home/Library on the fresh path (was a race)
    }

    /** Provision the on-device Hiro identity (step 2: lossless without the PC). */
    fun setPcServerIp(ip: String) {
        serverPrefs.setPcServerIp(ip)
        _state.update { it.copy(pcServerIp = ip) }
        log("INFO", if (ip.isEmpty()) "PC server cleared — using default" else "PC server set to $ip → ${serverPrefs.effectiveBaseUrl()}")
    }

    fun setMUT(token: String) = viewModelScope.launch {
        log("INFO", "Saving Music-User-Token (${token.length} chars)...")
        runCatching { repo.setMUT(token) }.onSuccess {
            log("OK", "Token saved — library + streaming now active")
            refresh()
        }.onFailure { log("ERROR", "Failed: ${it.message}") }
    }

    fun clearMUT() = viewModelScope.launch {
        runCatching { repo.clearMUT() }.onSuccess {
            log("WARN", "Token cleared")
            refresh()
        }.onFailure { log("ERROR", it.message ?: "Failed") }
    }

    // ── User settings (mirror of the phone web page) ──────────────────────
    /** Advanced visibility only — hidden features keep running at their saved values. */
    fun setAdvanced(on: Boolean) {
        prefs.edit { putBoolean("advanced", on) }
        _state.update { it.copy(advanced = on) }
    }

    fun setCrossfade(ms: Long) {
        crossfadePrefs.setDuration(ms)
        val v = crossfadePrefs.getDuration()
        _state.update { it.copy(crossfadeMs = v) }
        log("OK", "Crossfade ${"%.1f".format(v / 1000f)}s — from next song")
    }

    fun setLyricsOffset(ms: Long) {
        lyricsOffsetPrefs.setOffset(ms)
        _state.update { it.copy(lyricsOffsetMs = lyricsOffsetPrefs.getOffset()) }
    }


    fun setBeatLatency(ms: Long) {
        val v = ms.coerceIn(0L, 500L)
        beatAnalyzer.latencyMs = v
        beatAnalyzer.resetBeat()
        _state.update { it.copy(beatLatencyMs = v) }
    }

    fun toggleStandalone() {
        val on = !standalonePrefs.rawEnabled()
        standalonePrefs.setEnabled(on)
        _state.update { it.copy(standaloneOn = on, standaloneOverridden = standalonePrefs.qualityOverrideActive()) }
        log("OK", "PC proxy ${if (on) "OFF" else "ON"} — from next song")
    }

    fun toggleLossless() {
        val on = !qualityPrefs.isLossless()
        qualityPrefs.setLossless(on)
        _state.update { it.copy(losslessOn = on, standaloneOverridden = standalonePrefs.qualityOverrideActive()) }
        log("OK", "Lossless (ALAC) ${if (on) "ON" else "OFF"} — needs device profile + next song")
    }

    fun toggleHiRes() {
        val on = !qualityPrefs.isHiRes()
        qualityPrefs.setHiRes(on)
        _state.update { it.copy(hiResOn = on, standaloneOverridden = standalonePrefs.qualityOverrideActive()) }
        log("OK", "Hi-Res lossless ${if (on) "ON" else "OFF"} — needs device profile + next song")
    }

    fun toggleAtmos() {
        val on = !qualityPrefs.isAtmos()
        qualityPrefs.setAtmos(on)
        _state.update { it.copy(atmosOn = on, standaloneOverridden = standalonePrefs.qualityOverrideActive()) }
        log("OK", "Dolby Atmos ${if (on) "ON" else "OFF"} — needs device profile + next song")
    }

    fun toggleLoadBestFirst() {
        val on = !qualityPrefs.loadBestFirst()
        qualityPrefs.setLoadBestFirst(on)
        _state.update { it.copy(loadBestFirstOn = on) }
        log("OK", "Load highest quality first ${if (on) "ON" else "OFF"} — ${if (on) "track start waits until lossless ready (up to 60s)" else "track start waits 5s for lossless, else AAC"}")
    }

    fun toggleAtmosPassthrough() {
        val on = !qualityPrefs.atmosPassthrough()
        qualityPrefs.setAtmosPassthrough(on)
        _state.update { it.copy(atmosPassthroughOn = on) }
        log("OK", "Atmos passthrough ${if (on) "ON" else "OFF"} — ${if (on) "bitstream to AVR, beat/tempo processing off (applies on restart)" else "decode to PCM through the beat/tempo chain"}")
    }

    fun cycleAccent(dir: Int) {
        val opts = AccentStore.options
        val idx = opts.indexOfFirst { it.label == _state.value.accentLabel }
        val next = opts[(idx + dir).coerceIn(0, opts.lastIndex)]
        AccentStore.setOption(appCtx, next)
        _state.update { it.copy(accentLabel = next.label) }
        log("OK", "Accent: ${next.label}")
    }

    /** Pre-formatted HTTP lines from the direct client's interceptor. */
    fun networkLogs(): List<String> = NetworkLog.getAll()

    /** The app's real log stream (the same ring buffer :8080/logs serves — PLR/HIRODL/ACT/etc.,
     *  everything webServer.addLog writes). The Logs category's own `state.logs` only ever held
     *  DevMenu's own handful of internal action confirmations (nothing fed it from the rest of
     *  the app), so "app logs don't show up" was that: the pane was reading the wrong, nearly-
     *  always-empty buffer. */
    fun appLogs(): List<String> = webServer.getLogs()

    fun clearLogs() = _state.update { it.copy(logs = emptyList()) }

    private fun log(level: String, message: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { it.copy(logs = it.logs + LogEntry(level, "[$time] $message")) }
    }
}
