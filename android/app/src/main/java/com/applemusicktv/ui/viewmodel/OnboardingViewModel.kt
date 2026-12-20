package com.applemusicktv.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.applemusicktv.data.CrossfadePreferences
import com.applemusicktv.data.MutPreferences
import com.applemusicktv.data.ProfilePreferences
import com.applemusicktv.data.OnboardingPreferences
import com.applemusicktv.data.ServerPreferences
import com.applemusicktv.data.repository.MusicRepository
import com.applemusicktv.media.InAppWebServer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ServerCheck { Idle, Checking, Ok, Failed }

data class OnboardingState(
    val step:         Int          = 1,
    val ipDraft:      String       = "",
    val serverCheck:  ServerCheck  = ServerCheck.Idle,
    val serverError:  String?      = null,
    val phoneUrl:     String       = "",
    val hasMut:       Boolean      = false,
    val hasDevice:    Boolean      = false,
    val serverBaseUrl: String = "",
    val remoteChoice: String       = OnboardingPreferences.REMOTE_AUTO,
    val crossfadeMs:  Long         = CrossfadePreferences.DEFAULT_MS,
    /** A token was already stored when step 2 opened — don't skip past the screen. */
    val tokenPresetOnEntry: Boolean = false,
    /** The phone page asked the TV to open the Apple sign-in (keyboard relay option). */
    val openSignIn:       Boolean = false,
    /** On-device native (Kotlin Hiro) session exists — set by the phone-page native login. */
    val nativeSignedIn:   Boolean = false,
    val nativeBusy:       Boolean = false,
    val nativeNeedsCode:  Boolean = false,
    val nativeStatus:     String  = "",
    val nativeEmail:      String  = "",
)

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val onboarding: OnboardingPreferences,
    private val serverPrefs: ServerPreferences,
    private val mutPrefs: MutPreferences,
    private val profilePrefs: ProfilePreferences,
    private val crossfadePrefs: CrossfadePreferences,
    private val repo: MusicRepository,
    private val webServer: InAppWebServer,
) : ViewModel() {

    private val _state = MutableStateFlow(
        OnboardingState(
            ipDraft = serverPrefs.getPcServerIp(),
            phoneUrl = webServer.serverUrl(),
            hasMut = mutPrefs.hasMUT(),
            hasDevice = profilePrefs.profiles.value.any { it.type == "device" },
            serverBaseUrl = serverPrefs.effectiveBaseUrl(),
            crossfadeMs = crossfadePrefs.getDuration(),
            remoteChoice = onboarding.remoteOverride,
            nativeSignedIn = webServer.nativeLoginState.value.signedIn,
            nativeEmail = webServer.nativeLoginState.value.email,
        )
    )
    val state: StateFlow<OnboardingState> = _state

    /** Passed to AppleSignInScreen so the :8080/signin phone relay can type into its WebView. */
    val signInWebServer: InAppWebServer get() = webServer

    init {
        // The TV's own LAN IP can change (DHCP) while onboarding is open — re-read the phone
        // server URL so the shown address + QR code stay current without reopening the screen.
        viewModelScope.launch {
            while (isActive) {
                val url = webServer.serverUrl()
                if (url != _state.value.phoneUrl) _state.update { it.copy(phoneUrl = url) }
                delay(3_000)
            }
        }
        // Phone chose "type my Apple ID here" on :8080 → bring the sign-in up on this TV.
        viewModelScope.launch {
            webServer.signInRequests.collect { _state.update { it.copy(openSignIn = true) } }
        }
        // Native login driven from the phone user page (:8080/signin) — mirror it here so
        // onboarding can advance on the native session exactly like a landed device profile.
        viewModelScope.launch {
            webServer.nativeLoginState.collect { ns ->
                val wasSignedIn = _state.value.nativeSignedIn
                _state.update { cur ->
                    cur.copy(
                        nativeSignedIn = ns.signedIn || cur.nativeSignedIn,
                        hasDevice = cur.hasDevice || ns.signedIn,
                        nativeBusy = ns.busy,
                        nativeNeedsCode = ns.needsCode,
                        nativeStatus = ns.status,
                        nativeEmail = ns.email.ifEmpty { cur.nativeEmail },
                    )
                }
                // Landed mid-onboarding: advance from the account step by itself, like a token.
                // Step 1 is StepAccount (OnboardingScreen's `when(step) { 1 -> StepAccount ... }`) —
                // this used to check step == 2 (StepRemote), which the user is never still on when
                // they finish signing in from the phone, so native sign-in never actually advanced
                // onboarding by itself; the MUT-token path a few lines above was already == 1-correct.
                if (!wasSignedIn && ns.signedIn && _state.value.step == 1) next()
            }
        }
    }

    /** The screen has acted on a phone sign-in request (dialog opened or already open). */
    fun consumeSignInRequest() { _state.update { it.copy(openSignIn = false) } }

    private var mutPollJob: Job? = null

    val totalSteps = 4

    fun setIpDraft(v: String) = _state.update { it.copy(ipDraft = v, serverCheck = ServerCheck.Idle, serverError = null) }

    /**
     * Save the IP and ping it. We save first because the Retrofit base URL is derived
     * from ServerPreferences — pinging before saving would test the old address.
     */
    fun checkServer() {
        val ip = _state.value.ipDraft.trim()
        serverPrefs.setPcServerIp(ip)
        _state.update { it.copy(serverCheck = ServerCheck.Checking, serverError = null) }
        viewModelScope.launch {
            val ok = runCatching { repo.pingServer() }.getOrDefault(false)
            serverPrefs.serverReachable = ok
            _state.update {
                it.copy(
                    serverCheck = if (ok) ServerCheck.Ok else ServerCheck.Failed,
                    serverError = if (ok) null else describeFailure(ip),
                )
            }
        }
    }

    private fun describeFailure(ip: String): String = when {
        ip.isEmpty() -> "No address entered."
        ip.contains(' ') -> "Address contains a space."
        !ip.startsWith("http") && !ip.matches(Regex("""^[\d.]+(:\d+)?$""")) ->
            "Doesn't look like an IP. Expected something like 192.168.1.190"
        else -> "Couldn't reach $ip. Check the server is running (bun run start) and that the TV and PC are on the same network."
    }

    /**
     * Poll /auth/status while step 2 is open so the flow advances by itself once the
     * token is pasted on the phone.
     *
     * Only auto-advances on a false→true transition. The proxy persists the MUT in
     * auth-state.json across restarts, so a token is very often already present when
     * the step opens — advancing on that flashed straight past the screen.
     */
    fun startMutPolling() {
        if (mutPollJob?.isActive == true) return
        mutPollJob = viewModelScope.launch {
            var sawTokenOnEntry: Boolean? = null
            var sawDeviceOnEntry: Boolean? = null
            while (isActive) {
                // Only the token stored ON THE DEVICE counts. The proxy persists its own
                // copy in auth-state.json, so asking the server "do you have a MUT?"
                // returns true long after the app's own copy is gone — which reported a
                // token that isn't there, and the app needs its local copy for the
                // X-Music-User-Token header on every library request.
                val has = mutPrefs.hasMUT()
                if (has != _state.value.hasMut) _state.update { it.copy(hasMut = has) }
                runCatching { repo.refreshProfiles() }
                val hasDev = profilePrefs.profiles.value.any { it.type == "device" }
                if (hasDev != _state.value.hasDevice) _state.update { it.copy(hasDevice = hasDev) }
                if (sawDeviceOnEntry == null) sawDeviceOnEntry = hasDev
                if (hasDev && sawDeviceOnEntry == false) { next(); return@launch }
                if (sawTokenOnEntry == null) {
                    sawTokenOnEntry = has
                    _state.update { it.copy(tokenPresetOnEntry = has) }
                }
                if (has && sawTokenOnEntry == false) {
                    // The phone POSTs to the app, which syncs to the proxy — but if the
                    // token only landed server-side, push our copy up too.
                    runCatching { repo.syncMUTToServer(mutPrefs.getMUT()) }
                    next()
                    return@launch
                }
                delay(2_000)
            }
        }
    }

    fun stopMutPolling() { mutPollJob?.cancel(); mutPollJob = null }

    /** Developer token used to init MusicKit JS in the on-TV "Connect to Apple Music" WebView. */
    suspend fun developerToken(): String? = runCatching { repo.getDeveloperToken() }.getOrNull()

    /** Store a token captured by the in-app Apple Music sign-in WebView; the poll above then advances. */
    /** Device profile appeared (device sign-in) - advance like a landed token. */
    /** Re-check now after finishing the phone device sign-in page. */
    fun checkDeviceNow() {
        viewModelScope.launch {
            // Native first: a completed on-TV native login counts as device-signed-in,
            // no PC proxy profile needed.
            if (webServer.nativeLoginState.value.signedIn || _state.value.nativeSignedIn) {
                _state.update { it.copy(nativeSignedIn = true, hasDevice = true) }
                next()
                return@launch
            }
            runCatching { repo.refreshProfiles() }
            val hasDev = profilePrefs.profiles.value.any { it.type == "device" }
            _state.update { it.copy(hasDevice = hasDev) }
            if (hasDev) next()
        }
    }

    fun onDeviceProfileReady() { _state.update { it.copy(hasDevice = true) }; next() }

    fun signInWithToken(token: String) = viewModelScope.launch {
        runCatching { repo.setMUT(token) }
        _state.update { it.copy(hasMut = true) }
    }

    fun setRemote(choice: String) {
        onboarding.remoteOverride = choice
        _state.update { it.copy(remoteChoice = choice) }
    }

    fun setCrossfade(ms: Long) {
        crossfadePrefs.setDuration(ms)
        _state.update { it.copy(crossfadeMs = crossfadePrefs.getDuration()) }
    }

    fun next() = _state.update { it.copy(step = (it.step + 1).coerceAtMost(totalSteps)) }
    fun back() = _state.update { it.copy(step = (it.step - 1).coerceAtLeast(1)) }

    fun finish() {
        stopMutPolling()
        onboarding.markCompleted()
    }

}
