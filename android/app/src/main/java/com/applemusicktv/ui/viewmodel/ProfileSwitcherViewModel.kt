package com.applemusicktv.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.applemusicktv.data.ProfileMirror
import com.applemusicktv.data.ProfilePreferences
import com.applemusicktv.data.ServerPreferences
import com.applemusicktv.media.InAppWebServer
import com.applemusicktv.data.repository.MusicRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext

data class ProfileSwitcherState(
    val profiles: List<ProfileMirror> = emptyList(),
    val activeId: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val serverBaseUrl: String = "http://127.0.0.1:3000/",
    val loginState: String = "", // "", starting, waiting_code, done, failed
    val loginOutput: String = "",
    /** TV's own :8080 user page, native-login section (device sign-in no longer needs the PC proxy). */
    val tvSigninUrl: String = "",
    /** TV's own :8080 add-a-named-MUT-profile page — scan to paste a long token from the phone
     *  instead of typing it on the TV remote. */
    val mutAddUrl: String = "",
    val nativeSignedIn: Boolean = false,
    val nativeEmail: String = "",
)

@HiltViewModel
class ProfileSwitcherViewModel @Inject constructor(
    private val repo: MusicRepository,
    private val profilePrefs: ProfilePreferences,
    private val serverPrefs: ServerPreferences,
    private val standalonePrefs: com.applemusicktv.data.StandalonePreferences,
    private val webServer: InAppWebServer,
    @ApplicationContext private val appCtx: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(
        ProfileSwitcherState(
            profiles = profilePrefs.profiles.value,
            activeId = profilePrefs.activeId.value,
            serverBaseUrl = serverPrefs.effectiveBaseUrl(),
            tvSigninUrl = webServer.serverUrl().trimEnd('/') + "/signin#native",
            mutAddUrl = webServer.serverUrl().trimEnd('/') + "/add-mut",
            nativeSignedIn = webServer.nativeLoginState.value.signedIn,
        ),
    )
    val state: StateFlow<ProfileSwitcherState> = _state

    private var loginJob: Job? = null
    // Credentials for the current native-login attempt, kept in memory only for the
    // two-phase 2FA retry (phase 2 replays email+password+code). Cleared on done/clear.
    private var pendingEmail: String = ""
    private var pendingPassword: String = ""

    init {
        refresh()
        viewModelScope.launch {
            webServer.nativeLoginState.collect { ns ->
                _state.update { s ->
                    s.copy(
                        nativeSignedIn = ns.signedIn || s.nativeSignedIn,
                        nativeEmail = ns.email.ifEmpty { s.nativeEmail },
                    )
                }
            }
        }
    }

    fun refresh(silent: Boolean = false) {
        if (!silent) _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            // TV's own LAN IP (WifiManager) — independent of the proxy, so refresh it every poll
            // in case DHCP changed it while the dialog is open.
            val url = webServer.serverUrl().trimEnd('/') + "/signin#native"
            if (url != _state.value.tvSigninUrl) _state.update { it.copy(tvSigninUrl = url) }
            val addMutUrl = webServer.serverUrl().trimEnd('/') + "/add-mut"
            if (addMutUrl != _state.value.mutAddUrl) _state.update { it.copy(mutAddUrl = addMutUrl) }
            runCatching { repo.refreshProfiles() }.onSuccess {
                _state.update {
                    it.copy(
                        loading = false,
                        profiles = profilePrefs.profiles.value,
                        activeId = profilePrefs.activeId.value,
                    )
                }
            }.onFailure {
                _state.update { s ->
                    // Only nag when the proxy is actually intended (PC configured + standalone
                    // off). In standalone/native mode the local list is the source of truth.
                    val proxyIntended = serverPrefs.hasPcServer() && !standalonePrefs.rawEnabled()
                    s.copy(
                        loading = false,
                        error = if (proxyIntended) "Server unreachable — ${it.message}" else null,
                    )
                }
            }
        }
    }

    fun activate(id: String) {
        // Tapping the ALREADY-active row (the natural reaction to seeing "(expired)" on it —
        // there's nothing else to tap to "fix" it) unconditionally force-restarted the whole app
        // with zero warning, which read exactly like a crash/kick-out. Re-activating what's
        // already active is a no-op by definition; just refresh so a flag change (e.g. a 401
        // that just landed) shows up without the restart.
        if (id == _state.value.activeId) { refresh(); return }
        viewModelScope.launch {
            val ok = runCatching { repo.activateProfile(id) }.isSuccess
            if (ok) restartApp() else refresh()
        }
    }

    /** Profile switches restart the app clean into the persisted profile. */
    private fun restartApp() {
        val intent = appCtx.packageManager.getLaunchIntentForPackage(appCtx.packageName)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) }
        if (intent != null) {
            appCtx.startActivity(intent)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    fun addMut(label: String, mut: String) {
        viewModelScope.launch {
            runCatching { repo.addMutProfile(label, mut.trim()) }
                .onSuccess { refresh() }
                .onFailure { _state.update { s -> s.copy(error = "Add MUT failed: ${it.message}") } }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            runCatching { repo.deleteProfile(id) }.onFailure {
                _state.update { s -> s.copy(error = "Delete failed: ${it.message}") }
            }
            refresh()
        }
    }

    /** Poll the shared on-TV native-login state into this form's loginState vocabulary. */
    private suspend fun pollNativeLogin() {
        while (true) {
            val ns = webServer.nativeLoginState.value
            val now = when {
                ns.signedIn -> "done"
                ns.busy -> "starting"
                ns.needsCode -> "waiting_code"
                ns.status.startsWith("Native sign-in failed") -> "failed"
                else -> "starting"
            }
            _state.update { it.copy(loginState = now, loginOutput = ns.status) }
            if (now == "done") {
                pendingPassword = ""
                refresh()
                break
            }
            if (now == "failed") break
            delay(1_000)
        }
    }

    fun startDeviceLogin(email: String, password: String, label: String = "") {
        loginJob?.cancel()
        pendingEmail = email.trim()
        pendingPassword = password
        _state.update { it.copy(loginState = "starting", loginOutput = "", error = null) }
        loginJob = viewModelScope.launch {
            // Native on-TV login (was: PC proxy Hiro subprocess job). Same form, same states.
            if (!webServer.startNativeLogin(pendingEmail, pendingPassword, "")) {
                _state.update { it.copy(loginState = "failed", loginOutput = "A native sign-in is already in progress on the TV.") }
                return@launch
            }
            pollNativeLogin()
        }
    }

    fun submitCode(code: String) {
        if (pendingEmail.isEmpty()) return
        viewModelScope.launch {
            if (!webServer.startNativeLogin(pendingEmail, pendingPassword, code.trim())) {
                _state.update { s -> s.copy(loginOutput = s.loginOutput + "\nCode submit failed: a sign-in is already in progress.") }
                return@launch
            }
            _state.update { it.copy(loginState = "starting") }
            loginJob?.cancel()
            loginJob = viewModelScope.launch { pollNativeLogin() }
        }
    }

    fun clearLogin() {
        loginJob?.cancel()
        pendingPassword = ""
        _state.update { it.copy(loginState = "", loginOutput = "") }
    }
}
