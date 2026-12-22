package com.applemusicktv.media

import android.content.Context
import android.net.wifi.WifiManager
import com.applemusicktv.data.CrossfadePreferences
import com.applemusicktv.data.ServerPreferences
import com.applemusicktv.data.StandalonePreferences
import com.applemusicktv.data.LyricsOffsetPreferences
import com.applemusicktv.data.MutPreferences
import com.applemusicktv.data.NetworkLog
import com.applemusicktv.data.repository.MusicRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.*
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.KeyStore
import java.security.KeyPairGenerator
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InAppWebServer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: MutPreferences,
    private val repo: MusicRepository,
    private val lyricsOffsetPrefs: LyricsOffsetPreferences,
    private val crossfadePrefs: CrossfadePreferences,
    private val standalonePrefs: StandalonePreferences,
    private val serverPrefs: ServerPreferences,
    private val beatAnalyzer: BeatAnalyzer,
    private val appleClient: AppleDirectClient,
    private val guestPrefs: com.applemusicktv.data.GuestQueuePreferences,
    private val nativeHiroProvider: com.applemusicktv.data.NativeHiroProvider,
    private val profilePrefs: com.applemusicktv.data.ProfilePreferences,
) {
    private val logs = ArrayDeque<String>(300)
    private val sseClients = java.util.concurrent.CopyOnWriteArrayList<java.io.OutputStream>()
    // Port 8001: live event stream for curl
    private val eventClients = java.util.concurrent.CopyOnWriteArrayList<java.io.OutputStream>()
    private var job: Job? = null
    private var eventJob: Job? = null
    private var appScope: CoroutineScope? = null
    private var serverSocket: ServerSocket? = null
    private var eventSocket: ServerSocket? = null
    // True only when the main listener actually came up over TLS. serverUrl() reads this so the
    // scheme it advertises (guest QR/link, sign-in banner, :8080 status url) matches the real
    // socket — on this Fire TV the PKCS12 unwrap fails and we fall back to plain HTTP, and an
    // https:// link at a plain-HTTP socket is exactly the "site can't be reached" the guest hit.
    @Volatile private var tlsActive = false
    val port = 8080
    val eventPort = 8081

    /**
     * Phone-keyboard relay for the on-TV Apple sign-in WebView (AppleSignInScreen).
     * While that dialog is open it registers a handler here; the /signin page on this server
     * POSTs {target, text, enter} to /relay-input and the handler mirrors the text into the
     * focused web field via JS — so the password is typed on the phone, not mangled by the
     * Fire TV on-screen keyboard. Returns false when no usable field/WebView exists.
     * CRITICAL: [text] is a password — never log it (length + target only, see handleRelay).
     */
    @Volatile var signInRelay: ((target: String, text: String, enter: Boolean) -> Boolean)? = null

    /**
     * "Open the Apple sign-in on the TV" requests from the phone page (POST /request-signin).
     * Onboarding and Dev-menu ViewModels collect this and open their AppleSignInScreen dialog, so
     * choosing the keyboard option on the phone brings the login up on the TV by itself — the user
     * never has to hunt for the on-TV button first. Replay 0: a request with nobody listening
     * (app on the home screen) is dropped, not queued to pop a dialog later at a weird time.
     */
    val signInRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Sticky counterpart to [signInRequests]: survives until consumed. AppShell (always
     *  composed) watches this and navigates to DevMenu when a phone-page QR/sign-in request
     *  arrives while the TV is sitting on Home — the SharedFlow emit alone never reached
     *  DevMenuViewModel because that VM doesn't exist until DevMenu is opened. */
    val signInRequested = MutableStateFlow(false)

    /**
     * Native (Kotlin Hiro) on-device login, driven from the phone user page (/signin →
     * POST /native-login) or the DevMenu Audio Quality pane — one shared state so both
     * surfaces always agree. The password/code are never stored in this state or logged.
     */
    data class NativeLoginState(
        val busy: Boolean = false,
        val needsCode: Boolean = false,
        val signedIn: Boolean = false,
        val status: String = "",
        /** Account email for the current/last attempt — labels the profile lists. Not a secret. */
        val email: String = "",
    )

    val nativeLoginState = MutableStateFlow(NativeLoginState())
    private val nativeBusyFlag = java.util.concurrent.atomic.AtomicBoolean(false)
    private val nativeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Start a native login (async). False when one is already running. Never logs secrets. */
    fun startNativeLogin(email: String, password: String, code: String): Boolean {
        if (!nativeBusyFlag.compareAndSet(false, true)) return false
        val cleanEmail = email.trim()
        val cleanCode = code.replace(" ", "")
        val prev = nativeLoginState.value
        nativeLoginState.value = prev.copy(
            busy = true,
            email = cleanEmail,
            status = "Signing in on this TV… (first run provisions the device and can take a minute)")
        addLog("INFO", "Native login started (phone page) for $cleanEmail …")
        nativeScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    nativeHiroProvider.hiro.login(
                        cleanEmail, password,
                        twoFactor = if (cleanCode.isEmpty()) null else ({ cleanCode }))
                }
                nativeLoginState.value = NativeLoginState(
                    signedIn = true,
                    email = cleanEmail,
                    status = "Signed in natively on this TV (storefront ${result.storefront}). " +
                        "Lossless/Atmos acquire on-device now; fallback stays MUT AAC.")
                addLog("OK", "Native login OK — dsid=${result.dsid} storefront=${result.storefront}")
                // Store the exchanged MUT so Home/Library/search work standalone right away.
                val fetchedMut = result.mediaUserToken?.takeIf { it.isNotEmpty() }
                fetchedMut?.let { mut ->
                    runCatching { prefs.setMUT(mut) }
                    addLog("OK", "MUT stored from native login (len=${mut.length})")
                }
                if (fetchedMut == null) {
                    // Exchange failed silently inside login() (HIRO log has the reason).
                    // Make it visible: boot retries, and manual paste stays available.
                    addLog("WARN", "MUT exchange at login failed — will retry at boot; manual paste available (onboarding option 1 / phone page)")
                    nativeLoginState.value = nativeLoginState.value.copy(
                        status = nativeLoginState.value.status +
                            " MUT auto-fetch failed (see HIRO log) — retries at boot; or paste one manually (onboarding option 1).")
                }
                // Native login is an explicit account action: surface it in the account
                // lists immediately (local entry — the PC proxy list knows nothing of it).
                runCatching {
                    profilePrefs.upsertNativeProfile(cleanEmail, result.storefront, activate = true)
                    profilePrefs.setNativeExpired(false)   // a fresh successful login clears the flag
                }
            } catch (e: Exception) {
                val msg = e.message ?: e.toString()
                val (needsCode, status) = when {
                    msg.contains("requires a fresh verification code") -> true to
                        "Apple sent a verification code to your trusted devices. " +
                        "Enter the 6-digit code on this page, then tap Sign in again."
                    msg.contains("verification code rejected") -> true to
                        "Apple rejected that code. Get a fresh one on a trusted device, enter it here, then tap Sign in again."
                    else -> prev.needsCode to "Native sign-in failed: $msg"
                }
                nativeLoginState.value = NativeLoginState(
                    needsCode = needsCode, signedIn = prev.signedIn, status = status, email = cleanEmail)
                addLog("WARN", "Native login failed: $msg")
            } finally {
                nativeBusyFlag.set(false)
                nativeLoginState.value = nativeLoginState.value.copy(busy = false)
            }
        }
        return true
    }

    // ── Guest Queue (S6) ────────────────────────────────────────────────────
    // PlayerViewModel registers these (it owns the queue); the /guest* routes below enforce the
    // TV-set permission level server-side before ever invoking them. Token rotates per QR display.
    @Volatile var guestAddToQueue: ((com.applemusicktv.data.model.Song) -> Unit)? = null
    @Volatile var guestPlayNext: ((com.applemusicktv.data.model.Song) -> Unit)? = null
    @Volatile var guestMoveUserQueue: ((from: Int, to: Int) -> Unit)? = null
    @Volatile var guestTogglePlayPause: (() -> Unit)? = null
    @Volatile var guestPlayUserQueue: ((index: Int) -> Unit)? = null
    @Volatile var guestJumpMainQueue: ((offset: Int) -> Unit)? = null
    @Volatile var guestStateProvider: (() -> GuestSnapshot)? = null

    /** Read-only view of playback for the guest page (now-playing + the guest-managed queue). */
    data class GuestSnapshot(
        val nowTitle: String?,
        val nowArtist: String?,
        val nowArtworkUrl: String?,
        val isPlaying: Boolean,
        val queue: List<com.applemusicktv.data.model.Song>,          // guest-added "Up Next"
        val mainQueue: List<com.applemusicktv.data.model.Song> = emptyList(),  // the TV's own upcoming queue
    )

    private val wsPrefs = context.getSharedPreferences("webserver_prefs", Context.MODE_PRIVATE)
    /** User toggle (Dev → Web Server). Default ON. */
    val isEnabled: Boolean get() = wsPrefs.getBoolean("web_enabled", true)
    val running: Boolean get() = job?.isActive == true

    /** Called once at app start: remember the scope and start only if enabled. */
    fun boot(scope: CoroutineScope) {
        appScope = scope
        // Route Hiro diagnostics into the :8080 logs (login/SAP/acquire steps, no secrets).
        nativeHiroProvider.hiro.diagnosticLogger = { tag, msg -> addLog(tag, msg) }
        // Restore native-login state from the on-disk session: after a restart the flow must
        // already say signed-in (with the account email) or every surface — quality toggles,
        // switcher, nav badge — thinks nobody is logged in. Also (re)seed the account lists
        // with the native entry, refreshing its label to the email when we can resolve one.
        // activate=false: never re-activates over a profile the user picked afterwards.
        runCatching {
            val hiro = nativeHiroProvider.hiro
            if (hiro.hasSessionCached()) {
                val email = hiro.loadAccountEmail().orEmpty()
                if (nativeLoginState.value.email.isEmpty()) {
                    nativeLoginState.value = NativeLoginState(
                        signedIn = true, email = email,
                        status = if (email.isNotEmpty())
                            "Signed in natively on this TV as $email. Lossless/Atmos acquire on-device now; fallback stays MUT AAC."
                        else
                            "Signed in natively on this TV. Lossless/Atmos acquire on-device now; fallback stays MUT AAC.",
                    )
                }
                val wasAbsent = profilePrefs.profiles.value.none {
                    it.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID }
                profilePrefs.upsertNativeProfile(
                    email.takeIf { it.isNotEmpty() }, hiro.loadSession()?.storefront, activate = false)
                if (wasAbsent) addLog("OK", "Native account added to profile list")
                // Fill in a MUT from the stored session when this login predates the exchange.
                if (!prefs.hasMUT()) {
                    nativeScope.launch {
                        runCatching { hiro.exchangeMediaUserToken() }
                            .onSuccess { mut ->
                                if (!mut.isNullOrEmpty()) {
                                    prefs.setMUT(mut)
                                    addLog("OK", "MUT acquired from native session (len=${mut.length})")
                                }
                            }
                            .onFailure { addLog("INFO", "MUT exchange at boot failed: ${it.message}") }
                    }
                }
            }
        }
        if (isEnabled || guestPrefs.enabled()) start(scope)
        // Keep the server reachable for GUESTS even when the phone web server is toggled off. If
        // Guest Queue gets enabled from the TV while the web server is off, bring the socket up.
        scope.launch {
            guestPrefs.enabled.collect { on -> if (on && job?.isActive != true) appScope?.let { start(it) } }
        }
    }

    /** Toggle from Settings — starts or stops the phone web server and persists the choice. */
    fun setEnabled(on: Boolean) {
        wsPrefs.edit().putBoolean("web_enabled", on).apply()
        if (on) appScope?.let { start(it) }
        else if (!guestPrefs.enabled()) stop()  // keep serving /guest* when guests still need it
    }

    /**
     * HTTPS listener using the self-signed keystore shipped in assets (server.jks).
     * The phone browser warns once about the untrusted cert — tap proceed. This stops the
     * sign-in relay password (and token pastes) travelling the LAN in plaintext; it is NOT
     * verification-grade TLS (the keystore password is in the APK, so anyone with the APK
     * could mint a lookalike cert — passive sniffing is what's being prevented).
     * Falls back to plain HTTP if TLS init fails for any reason, so the page never bricks.
     */
    private fun createListenerSocket(): ServerSocket {
        // TLS on this Fire TV (MTK, API 30) is a proven dead end: Conscrypt has no PBKDF2 so the
        // bundled PKCS12 can't unwrap, framework BouncyCastle is stripped, and runtime AndroidKeyStore
        // keygen hung the box twice. So :8080 serves plain HTTP (LAN-only, trusted home network). We
        // still TRY the bundled PKCS12 first in case a future ROM can parse it, then fall back to HTTP.
        try {
            val pw = "amtvtls".toCharArray()
            // keytool emits PKCS12 by default; Android's default type (BKS) rejects it
            // with "Wrong version of key store" (seen live 2026-12-10), so ask for PKCS12.
            val ks = try { KeyStore.getInstance("PKCS12") } catch (_: Exception) { KeyStore.getInstance(KeyStore.getDefaultType()) }
            context.assets.open("server.jks").use { ks.load(it, pw) }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(ks, pw)
            val sslCtx = SSLContext.getInstance("TLS")
            sslCtx.init(kmf.keyManagers, null, null)
            return sslCtx.serverSocketFactory.createServerSocket(port).also { serverSocket = it; tlsActive = true }
        } catch (e: Exception) {
            addLog("WARN", "TLS init failed (${e.message}) — serving plain HTTP")
            return ServerSocket(port).also { serverSocket = it; tlsActive = false }
        }
    }

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        appScope = scope
        // Stream network-request lines live too, so :8081 and the web page show ALL logs, not just app logs.
        NetworkLog.listener = { line -> broadcastLive(line) }
        // Let any class log to this stream without injecting the server (nav, data loads, lyrics source…).
        com.applemusicktv.data.AppLog.sink = { level, msg -> addLog(level, msg) }
        job = scope.launch(Dispatchers.IO) {
            val server = try { createListenerSocket() } catch (_: Exception) { return@launch }
            while (isActive) {
                try { val s = server.accept(); launch { handle(s) } } catch (_: Exception) { if (!isActive) break }
            }
            try { server.close() } catch (_: Exception) {}
        }
        eventJob = scope.launch(Dispatchers.IO) {
            val server = try { ServerSocket(eventPort).also { eventSocket = it } } catch (e: Exception) {
                addLog("WARN", "Event port $eventPort in use — kill previous instance and restart")
                return@launch
            }
            while (isActive) {
                try { val s = server.accept(); launch { handleEvent(s) } } catch (_: Exception) { if (!isActive) break }
            }
            try { server.close() } catch (_: Exception) {}
        }
        addLog("OK", "Web server started — open ${serverUrl()} on your phone")
        val ip = serverUrl().substringAfter("://").substringBefore(":")
        addLog("OK", "Event stream: curl http://$ip:$eventPort")
    }

    // Close the sockets too — cancelling the job alone leaves accept() blocked and the port bound.
    fun stop() {
        job?.cancel(); eventJob?.cancel()
        runCatching { serverSocket?.close() }; serverSocket = null
        runCatching { eventSocket?.close() }; eventSocket = null
        addLog("OK", "Web server stopped")
    }

    fun addLog(level: String, msg: String) {
        val t = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val line = "[$t][$level] $msg"
        synchronized(logs) {
            if (logs.size >= 300) logs.removeFirst()
            logs.addLast(line)
        }
        broadcastLive(line)
        // Debug mirror to the PC proxy console. SKIP when the proxy isn't reachable —
        // otherwise every log line blocks an IO thread up to connectTimeout (1s) trying
        // to reach a dead host. In standalone-primary mode the app logs constantly during
        // playback, which saturated the IO dispatcher and starved Coil image decode →
        // stuttery menu scroll. The :8081 SSE stream still carries logs live.
        if (!serverPrefs.serverReachable) return
        appScope?.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val body = """{"level":"$level","msg":${org.json.JSONObject.quote(msg)}}"""
                val conn = java.net.URL("${repo.serverBaseUrl()}/api/log")
                    .openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.connectTimeout = 1000
                conn.readTimeout = 1000
                conn.outputStream.write(body.toByteArray())
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {}
        }
    }

    /** Push one line to every live listener — SSE (web page) and the raw :8081 event stream. */
    private fun broadcastLive(line: String) {
        val sseData = "data: ${line.replace("\n", " ")}\n\n".toByteArray()
        val deadSse = mutableListOf<java.io.OutputStream>()
        for (out in sseClients) { try { out.write(sseData); out.flush() } catch (_: Exception) { deadSse.add(out) } }
        sseClients.removeAll(deadSse)
        val eventLine = "${line.replace("\n", " ")}\n".toByteArray()
        appScope?.launch(kotlinx.coroutines.Dispatchers.IO) {
            val dead = mutableListOf<java.io.OutputStream>()
            for (out in eventClients) { try { out.write(eventLine); out.flush() } catch (_: Exception) { dead.add(out) } }
            eventClients.removeAll(dead)
        }
    }

    fun getLogs(): List<String> = synchronized(logs) { logs.toList() }

    fun serverUrl(): String {
        val wm = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val ip = wm.connectionInfo.ipAddress
        val scheme = if (tlsActive) "https" else "http"
        return "$scheme://${ip and 0xff}.${ip shr 8 and 0xff}.${ip shr 16 and 0xff}.${ip shr 24 and 0xff}:$port"
    }

    private fun handle(socket: Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val out = BufferedOutputStream(socket.getOutputStream())
            val reqLine = reader.readLine() ?: return
            val parts = reqLine.split(" ")
            val method = parts.getOrNull(0) ?: "GET"
            val path   = parts.getOrNull(1) ?: "/"
            val hdrs = mutableMapOf<String, String>()
            var line = reader.readLine()
            while (!line.isNullOrBlank()) {
                val idx = line.indexOf(": ")
                if (idx > 0) hdrs[line.substring(0, idx).lowercase()] = line.substring(idx + 2)
                line = reader.readLine()
            }
            var body = ""
            if (method == "POST") {
                val len = hdrs["content-length"]?.toIntOrNull() ?: 0
                val buf = CharArray(len); reader.read(buf, 0, len); body = String(buf)
            }
            val route = path.substringBefore('?')
            val query = path.substringAfter('?', "").split('&').filter { it.contains('=') }
                .associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            when {
                // Web server toggled OFF but still up for guests: block every management route,
                // keep only the /guest* surface reachable.
                !isEnabled && !route.startsWith("/guest") ->
                    send(out, if (method == "GET") 200 else 403, "text/html",
                        "<!DOCTYPE html><meta charset=UTF-8><body style='font-family:-apple-system,sans-serif;background:#0a0a0a;color:#888;padding:40px;text-align:center'><h2>Phone web server is off</h2><p>Turn it on from the TV (Settings &rarr; System) to manage your token here.<br>The Guest Queue is still reachable.</p></body>")
                method == "GET"  && path == "/"            -> send(out, 200, "text/html", html())
                method == "GET"  && path == "/status"      -> send(out, 200, "application/json", status())
                method == "GET"  && path == "/logs"        -> send(out, 200, "application/json", logsJson())
                method == "GET"  && path == "/stream"      -> { handleSse(socket, out); return }

                method == "GET"  && path == "/netlogs"     -> send(out, 200, "application/json", netLogsJson())
                method == "GET"  && path == "/signin"      -> send(out, 200, "text/html", signInHtml(), "Cache-Control: no-store\r\n")
                method == "GET"  && path == "/add-mut"     -> send(out, 200, "text/html", addMutHtml(), "Cache-Control: no-store\r\n")
                method == "POST" && path == "/add-mut"     -> handleAddMut(out, body)
                method == "GET"  && path == "/relay-status" -> send(out, 200, "application/json", "{\"active\":${signInRelay != null}}", "Cache-Control: no-store\r\n")
                method == "GET"  && path == "/native-status" -> send(out, 200, "application/json", nativeStatusJson(), "Cache-Control: no-store\r\n")
                method == "GET"  && path == "/report"      -> send(out, 200, "text/plain", bugReport(), "Content-Disposition: attachment; filename=\"amtv-bugreport.txt\"\r\n")
                method == "POST" && path == "/clear-crash"        -> { com.applemusicktv.util.CrashReporter.clear(context); addLog("OK", "Crash log cleared"); redirect(out, "/") }
                method == "POST" && path == "/set-token"          -> { applyToken(parseField(body, "mut")); redirect(out, "/") }
                method == "POST" && path == "/relay-input"        -> handleRelay(out, body)
                method == "POST" && path == "/native-login"       -> handleNativeLogin(out, body)
                method == "POST" && path == "/request-signin"     -> { signInRequested.value = true; signInRequests.tryEmit(Unit); redirect(out, "/signin") }
                method == "POST" && path == "/clear-token"         -> { prefs.setMUT(""); addLog("WARN","Token cleared"); redirect(out, "/") }
                method == "POST" && path == "/set-lyrics-offset"   -> { applyLyricsOffset(parseField(body, "offset")); redirect(out, "/") }
                method == "POST" && path == "/set-beat-latency"    -> { applyBeatLatency(parseField(body, "latency")); redirect(out, "/") }
                method == "POST" && path == "/set-crossfade"       -> { applyCrossfade(parseField(body, "crossfade")); redirect(out, "/") }
            method == "POST" && path == "/set-standalone"      -> { applyStandalone(parseField(body, "standalone")); redirect(out, "/") }
            method == "POST" && path == "/set-server-ip"       -> { applyServerIp(parseField(body, "serverip")); redirect(out, "/") }
                method == "POST" && path == "/set-volume-leveling" -> { applyVolumeLeveling(parseField(body, "vol")); redirect(out, "/") }
                method == "POST" && path == "/set-background-play" -> { applyBackgroundPlay(parseField(body, "bg")); redirect(out, "/") }
                method == "POST" && path == "/set-guest-level"     -> { applyGuestLevel(parseField(body, "level")); redirect(out, "/") }
                // Guest Queue (S6) — all routes 403 unless level != Off AND the ?t= token is current.
                method == "GET"  && route == "/guest"          -> if (guestAuthorized(query)) send(out, 200, "text/html", guestHtml(query["t"] ?: ""), "Cache-Control: no-store\r\n") else send(out, 403, "text/plain", "Guest queue is off, or this link expired. Ask the TV to show a fresh QR code.")
                method == "GET"  && route == "/guest-api"      -> if (guestAuthorized(query)) send(out, 200, "application/json", guestApiJson(), "Cache-Control: no-store\r\n") else send(out, 403, "application/json", "{\"error\":\"forbidden\"}")
                method == "GET"  && route == "/guest-search"   -> if (guestAuthorized(query)) send(out, 200, "application/json", guestSearchJson(query["q"] ?: ""), "Cache-Control: no-store\r\n") else send(out, 403, "application/json", "{\"error\":\"forbidden\"}")
                method == "POST" && route == "/guest-add"      -> handleGuestAdd(out, query, body)
                method == "POST" && route == "/guest-move"     -> handleGuestMove(out, query, body)
                method == "POST" && route == "/guest-transport" -> handleGuestTransport(out, query, body)
                method == "POST" && route == "/guest-play"      -> handleGuestPlay(out, query, body)
                else -> send(out, 404, "text/plain", "Not found")
            }
            out.flush(); socket.close()
        } catch (_: Exception) {}
    }

    private fun applyBeatLatency(raw: String) {
        val ms = raw.trim().toLongOrNull()
        if (ms == null || ms < 0) { addLog("ERROR", "Invalid beat latency: $raw"); return }
        beatAnalyzer.latencyMs = ms
        beatAnalyzer.resetBeat()
        addLog("OK", "Beat latency set to ${ms}ms — buffer reset")
    }

    /** Player settings live in the "player_state" prefs the ViewModel owns. */
    private fun playerPrefs() = context.getSharedPreferences("player_state", Context.MODE_PRIVATE)

    private fun applyVolumeLeveling(raw: String) {
        val on = raw.trim() == "1"
        GainProcessor.enabled = on   // takes effect on the audio thread immediately
        playerPrefs().edit().putBoolean("volume_leveling", on).apply()
        addLog("OK", "Volume leveling ${if (on) "ON" else "OFF"}")
    }

    private fun applyBackgroundPlay(raw: String) {
        val on = raw.trim() == "1"
        playerPrefs().edit().putBoolean("background_play", on).apply()
        addLog("OK", "Background play ${if (on) "ON" else "OFF"} — applies on next launch")
    }

    private fun applyServerIp(raw: String) {
        val ip = raw.trim()
        serverPrefs.setPcServerIp(ip)
        addLog("OK", if (ip.isEmpty()) "Proxy IP cleared — using the built-in default"
                     else "Proxy IP set to $ip")
    }

    private fun applyStandalone(raw: String) {
        val on = raw.trim() == "1" || raw.trim().equals("true", ignoreCase = true)
        standalonePrefs.setEnabled(on)
        addLog("OK", "Standalone playback ${if (on) "ON" else "OFF"} — applies from next song")
    }

    private fun applyCrossfade(raw: String) {
        val ms = raw.trim().toLongOrNull()
        if (ms == null) { addLog("ERROR", "Invalid crossfade: $raw"); return }
        crossfadePrefs.setDuration(ms)
        addLog("OK", "Crossfade set to ${crossfadePrefs.getDuration()}ms — applies from next song")
    }

    private fun applyLyricsOffset(raw: String) {
        val ms = raw.trim().toLongOrNull()
        if (ms == null) { addLog("ERROR", "Invalid offset: $raw"); return }
        lyricsOffsetPrefs.setOffset(ms)
        addLog("OK", "Lyrics offset set to ${ms}ms")
    }

    /** Phone page for adding a NAMED MUT profile from the account switcher — distinct from
     *  /set-token (which just overwrites the single global active token). Scanned via the QR
     *  on the switcher's "Paste a token" screen, since typing a long MUT on a TV remote is
     *  painful but the label+token fields stay there too for anyone on the TV itself. */
    private fun addMutHtml(message: String? = null): String = """<!DOCTYPE html><html lang=en><head><meta charset=UTF-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>Add a token — Apple Music TV</title><style>
*{box-sizing:border-box;margin:0;padding:0}body{font-family:-apple-system,sans-serif;background:#0a0a0a;color:#e5e5e7;padding:20px;max-width:620px;margin:auto}
h1{font-size:20px;font-weight:700;margin-bottom:2px}
.card{background:#111;border-radius:12px;padding:16px;margin-bottom:12px}
h2{font-size:10px;font-weight:600;color:#555;text-transform:uppercase;letter-spacing:.8px;margin-bottom:12px}
textarea{width:100%;background:#1c1c1e;border:1.5px solid #2c2c2e;border-radius:8px;color:#e5e5e7;font-family:monospace;font-size:11px;padding:10px;min-height:80px;outline:none;resize:vertical;margin-top:8px}
textarea:focus{border-color:#fa233b}
input[type=text]{width:100%;box-sizing:border-box;padding:10px;border-radius:8px;border:1.5px solid #2c2c2e;background:#1c1c1e;color:#fff;font-size:15px}
.btn{display:block;width:100%;padding:12px;border-radius:8px;font-size:14px;font-weight:600;border:none;cursor:pointer;margin-top:8px;text-align:center}
.btn-p{background:#fa233b;color:#fff}
code{color:#fa233b;font-family:monospace;font-size:11px}
</style></head><body>
<h1>Add a token</h1>
<div class=card>
<h2>Add a Music-User-Token</h2>
<div style="font-size:13px;color:#aaa;line-height:1.55">For your account switcher on the TV. Get it from the AM MUT Extractor app, or from <code>music.apple.com</code> in a desktop browser.</div>
<form method=POST action=/add-mut>
<input name=label type=text placeholder="Label (optional)">
<textarea name=mut placeholder="eyJra… paste your Music-User-Token here"></textarea>
<button class="btn btn-p" type=submit>Add Token</button>
</form>
${if (message != null) "<div style=\"font-size:13px;color:#6BCB77;margin-top:10px\">$message</div>" else ""}
</div>
</body></html>"""

    private fun handleAddMut(out: BufferedOutputStream, body: String) {
        val label = parseField(body, "label")
        val mut = parseField(body, "mut")
        if (mut.length < 20) { send(out, 200, "text/html", addMutHtml("Token too short — try again.")); return }
        appScope?.launch {
            runCatching { repo.addMutProfile(label, mut) }
                .onSuccess { addLog("OK", "Added MUT profile from phone (${mut.length} chars)") }
                .onFailure { addLog("WARN", "Add MUT profile failed: ${it.message}") }
        }
        send(out, 200, "text/html", addMutHtml("Added — switch to it on the TV's account list."))
    }

    private fun applyToken(mut: String) {
        if (mut.length < 20) { addLog("ERROR", "Token too short"); return }
        prefs.setMUT(mut)
        addLog("OK", "Music-User-Token saved (${mut.length} chars)")
        appScope?.launch {
            runCatching { repo.syncMUTToServer(mut) }.onFailure { addLog("WARN", "Server MUT sync failed: ${it.message}") }
        }
    }


    private fun handleEvent(socket: Socket) {
        try {
            socket.soTimeout = 0
            socket.tcpNoDelay = true
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val out = socket.getOutputStream()
            // Drain HTTP request headers
            var line = reader.readLine()
            while (!line.isNullOrBlank()) { line = reader.readLine() }
            val header = "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nCache-Control: no-cache\r\nConnection: keep-alive\r\nAccess-Control-Allow-Origin: *\r\n\r\n"
            out.write(header.toByteArray()); out.flush()
            // Dump EVERYTHING on connect: network request log + full app log backlog,
            // then keep streaming live app logs. `curl http://<firetv-ip>:8081`.
            out.write("===== NETWORK REQUESTS =====\n".toByteArray())
            for (n in NetworkLog.getAll()) { out.write("${n}\n".toByteArray()) }
            out.write("===== APP LOG =====\n".toByteArray())
            val backlog = synchronized(logs) { logs.toList() }
            for (l in backlog) { out.write("${l}\n".toByteArray()) }
            out.write("===== LIVE =====\n".toByteArray()); out.flush()
            eventClients.add(out)
            try { while (!socket.isClosed) Thread.sleep(500) } catch (_: Exception) {}
            eventClients.remove(out)
        } catch (_: Exception) {}
        try { socket.close() } catch (_: Exception) {}
    }

    private fun handleSse(socket: Socket, out: BufferedOutputStream) {
        val header = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: keep-alive\r\nAccess-Control-Allow-Origin: *\r\n\r\n"
        out.write(header.toByteArray()); out.flush()
        sseClients.add(out)
        try { while (!socket.isClosed) Thread.sleep(1000) } catch (_: Exception) {}
        sseClients.remove(out)
        try { socket.close() } catch (_: Exception) {}
    }

    private fun send(out: BufferedOutputStream, code: Int, type: String, body: String, extra: String = "") {
        val bytes = body.toByteArray()
        val status = mapOf(200 to "OK", 302 to "Found", 303 to "See Other", 400 to "Bad Request", 403 to "Forbidden", 404 to "Not Found", 409 to "Conflict", 503 to "Service Unavailable")[code] ?: "Error"
        val resp = "HTTP/1.1 $code $status\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n$extra\r\n"
        out.write(resp.toByteArray()); out.write(bytes)
    }

    private fun redirect(out: BufferedOutputStream, to: String) = send(out, 303, "text/plain", "", "Location: $to\r\n")

    /**
     * POST /relay-input {target:'email'|'password'|'code', text, enter} — phone page → TV WebView.
     * 409 (with a human-readable reason) when no sign-in is open on the TV, so the phone page can
     * say "open Sign In on the TV first" instead of falsely claiming the text was sent.
     * The [text] value is NEVER written to any log (app log, :8081 stream, proxy mirror, bug report):
     * only target + length + enter are recorded.
     */
    // ── Guest Queue (S6) handlers ────────────────────────────────────────────
    // Permission level + rotating token are enforced HERE, server-side, on every /guest* route:
    // Off → 403 everything; stale/missing token → 403; each action additionally checks its level.
    // Guest input is sanitised (ids/titles length-capped, no HTML/JS reflection of raw strings —
    // JSON goes out via org.json quoting). The guest page never sees MUT or any app token.

    private fun guestAuthorized(query: Map<String, String>): Boolean {
        val expected = guestPrefs.token()
        if (expected.isBlank()) return false
        if (guestPrefs.level() == com.applemusicktv.data.GuestLevel.OFF) return false
        return query["t"] == expected
    }

    private fun guestForbiddenLevel(out: BufferedOutputStream, needed: com.applemusicktv.data.GuestLevel) {
        send(out, 403, "application/json", "{\"error\":\"forbidden\",\"level\":\"${guestPrefs.level().name}\",\"needed\":\"${needed.name}\"}")
    }

    private fun guestApiJson(): String {
        val level = guestPrefs.level()
        val snap = guestStateProvider?.invoke()
        val queue = org.json.JSONArray()
        snap?.queue?.forEach { s ->
            queue.put(org.json.JSONObject()
                .put("id", s.id).put("title", s.title).put("artist", s.artistName)
                .put("artworkUrl", s.artworkUrl(200) ?: "")
                .put("durationMs", s.durationMs))
        }
        val mainQueue = org.json.JSONArray()
        snap?.mainQueue?.forEach { s ->
            mainQueue.put(org.json.JSONObject()
                .put("id", s.id).put("title", s.title).put("artist", s.artistName)
                .put("artworkUrl", s.artworkUrl(200) ?: "")
                .put("durationMs", s.durationMs))
        }
        val now = snap?.nowTitle?.let {
            org.json.JSONObject().put("title", it).put("artist", snap.nowArtist ?: "")
                .put("artworkUrl", snap.nowArtworkUrl ?: "")
                .put("playing", snap.isPlaying)
        } ?: org.json.JSONObject.NULL
        return org.json.JSONObject()
            .put("level", level.name)
            .put("canAdd", level.canAdd).put("canReorder", level.canReorder)
            .put("canTransport", level.canTransport)
            .put("now", now).put("queue", queue).put("mainQueue", mainQueue)
            .toString()
    }

    private fun guestSearchJson(q: String): String {
        val term = q.trim().take(120)
        if (term.isEmpty()) return "[]"
        val songs = runBlocking { repo.search(term, 15) }.getOrNull()?.songs.orEmpty()
        val arr = org.json.JSONArray()
        songs.forEach { s ->
            arr.put(org.json.JSONObject()
                .put("id", s.id).put("title", s.title).put("artistName", s.artistName)
                .put("albumName", s.albumName).put("artworkUrl", s.artworkUrl(200) ?: "")
                // Raw {w}x{h} template too: the phone shows the 200px thumb, but the TV stores
                // THIS on add so the big Now Playing cover can resize to 1000px (a baked 200px URL
                // blown up to ~260dp was the pixelated guest-song cover).
                .put("artworkTemplate", s.artworkUrl ?: "")
                .put("durationMs", s.durationMs))
        }
        return arr.toString()
    }

    private fun handleGuestAdd(out: BufferedOutputStream, query: Map<String, String>, body: String) {
        if (!guestAuthorized(query)) { guestForbiddenLevel(out, com.applemusicktv.data.GuestLevel.ADD); return }
        if (!guestPrefs.level().canAdd) { guestForbiddenLevel(out, com.applemusicktv.data.GuestLevel.ADD); return }
        val j = runCatching { org.json.JSONObject(body) }.getOrNull()
            ?: run { send(out, 400, "application/json", "{\"error\":\"bad json\"}"); return }
        fun capped(key: String, max: Int) = j.optString(key, "").trim().take(max)
        val id = capped("id", 64)
        if (id.isBlank()) { send(out, 400, "application/json", "{\"error\":\"missing id\"}"); return }
        val song = com.applemusicktv.data.model.Song(
            id = id,
            title = capped("title", 200).ifBlank { id },
            artistName = capped("artistName", 200),
            albumName = capped("albumName", 200),
            durationMs = j.optLong("durationMs", 0L).coerceIn(0L, 86_400_000L),
            artworkUrl = capped("artworkUrl", 2000).ifBlank { null },
            artworkBgColor = null,
            previewUrl = null,
        )
        val handler = if (j.optString("action") == "next") guestPlayNext else guestAddToQueue
        if (handler == null) { send(out, 503, "application/json", "{\"error\":\"player not ready\"}"); return }
        handler(song)
        addLog("GUEST", "add${if (j.optString("action") == "next") "-next" else ""} \"${song.title}\" — ${song.artistName}")
        send(out, 200, "application/json", "{\"ok\":true}")
    }

    private fun handleGuestMove(out: BufferedOutputStream, query: Map<String, String>, body: String) {
        if (!guestAuthorized(query)) { guestForbiddenLevel(out, com.applemusicktv.data.GuestLevel.REORDER); return }
        if (!guestPrefs.level().canReorder) { guestForbiddenLevel(out, com.applemusicktv.data.GuestLevel.REORDER); return }
        val j = runCatching { org.json.JSONObject(body) }.getOrNull()
            ?: run { send(out, 400, "application/json", "{\"error\":\"bad json\"}"); return }
        val move = guestMoveUserQueue
        if (move == null) { send(out, 503, "application/json", "{\"error\":\"player not ready\"}"); return }
        move(j.optInt("from", -1), j.optInt("to", -1))
        send(out, 200, "application/json", "{\"ok\":true}")
    }

    /** Tap-to-play a queued song (Transport level): source=user plays that guest-queue
     *  item now; source=main jumps the TV queue to that upcoming song, skipping ahead. */
    private fun handleGuestPlay(out: BufferedOutputStream, query: Map<String, String>, body: String) {
        if (!guestAuthorized(query)) { guestForbiddenLevel(out, com.applemusicktv.data.GuestLevel.TRANSPORT); return }
        if (!guestPrefs.level().canTransport) { guestForbiddenLevel(out, com.applemusicktv.data.GuestLevel.TRANSPORT); return }
        val j = runCatching { org.json.JSONObject(body) }.getOrNull()
            ?: run { send(out, 400, "application/json", "{\"error\":\"bad json\"}"); return }
        val idx = j.optInt("index", -1)
        if (idx < 0) { send(out, 400, "application/json", "{\"error\":\"bad index\"}"); return }
        val handler = if (j.optString("source") == "main") guestJumpMainQueue else guestPlayUserQueue
        if (handler == null) { send(out, 503, "application/json", "{\"error\":\"player not ready\"}"); return }
        handler(idx)
        addLog("GUEST", "play ${j.optString("source")} idx=$idx")
        send(out, 200, "application/json", "{\"ok\":true}")
    }

    private fun handleGuestTransport(out: BufferedOutputStream, query: Map<String, String>, body: String) {
        if (!guestAuthorized(query)) { guestForbiddenLevel(out, com.applemusicktv.data.GuestLevel.TRANSPORT); return }
        if (!guestPrefs.level().canTransport) { guestForbiddenLevel(out, com.applemusicktv.data.GuestLevel.TRANSPORT); return }
        val j = runCatching { org.json.JSONObject(body) }.getOrNull()
            ?: run { send(out, 400, "application/json", "{\"error\":\"bad json\"}"); return }
        if (j.optString("action") != "playpause") { send(out, 400, "application/json", "{\"error\":\"unknown action\"}"); return }
        val transport = guestTogglePlayPause
        if (transport == null) { send(out, 503, "application/json", "{\"error\":\"player not ready\"}"); return }
        transport()
        addLog("GUEST", "transport playpause")
        send(out, 200, "application/json", "{\"ok\":true}")
    }

    /** Phone guest page: search → Add / Play Next; live queue with ↑/↓ and (level permitting)
     *  play/pause. Polls /guest-api every 2s so TV-side changes show without a refresh. A 403
     *  (token rotated on the TV / level set to Off) surfaces an "expired" banner and stops the
     *  poll instead of silently blanking the queue — that silent-blank was the "stuck" freeze. */
    private fun guestHtml(token: String): String = """<!DOCTYPE html><html lang=en><head><meta charset=UTF-8>
<meta name=viewport content="width=device-width, initial-scale=1, viewport-fit=cover">
<title>Guest Queue</title>
<style>
:root{--bg:#000;--card:#161618;--card2:#1f1f22;--line:#262628;--red:#fa233b;--txt:#f2f2f5;--dim:#8e8e93}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent;touch-action:manipulation}
html{-webkit-text-size-adjust:100%}
body{background:var(--bg);color:var(--txt);font-family:-apple-system,system-ui,sans-serif;margin:0 auto;max-width:640px;padding:0 max(16px,env(safe-area-inset-left)) calc(48px + env(safe-area-inset-bottom)) max(16px,env(safe-area-inset-right));overscroll-behavior-y:contain}
header{position:sticky;top:0;background:linear-gradient(#000 78%,transparent);padding:calc(16px + env(safe-area-inset-top)) 0 12px;z-index:5}
.title{font-size:24px;font-weight:800;letter-spacing:-.3px}
.title span{color:var(--red)}
#banner{display:none;margin:8px 0;padding:11px 13px;border-radius:12px;font-size:13px;font-weight:600;line-height:1.4}
#banner.warn{display:block;background:#3a1113;color:#ff6b73;border:1px solid #5a1a1f}
#banner.off{display:block;background:#1c1c1e;color:var(--dim)}
.now{display:flex;align-items:center;gap:12px;background:var(--card);border-radius:16px;padding:12px;margin-bottom:14px}
.now img{width:56px;height:56px;border-radius:9px;background:#2a2a2e;object-fit:cover;flex-shrink:0}
.now .cap{font-size:11px;font-weight:700;letter-spacing:.8px;text-transform:uppercase;color:var(--red)}
.now .nt{font-size:16px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.now .na{font-size:13px;color:var(--dim);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.now button{margin-left:auto;flex-shrink:0;width:52px;height:52px;border-radius:50%;border:0;background:var(--red);color:#fff;font-size:22px;cursor:pointer}
.search{display:flex;gap:8px;margin-bottom:6px}
input[type=text]{flex:1;min-width:0;padding:14px;border-radius:13px;border:1px solid #333;background:var(--card2);color:#fff;font-size:16px;outline:none}
input[type=text]:focus{border-color:var(--red)}
h2{font-size:12px;font-weight:700;letter-spacing:.8px;text-transform:uppercase;color:var(--dim);margin:22px 2px 8px}
.row{display:flex;align-items:center;gap:12px;padding:12px 8px;border-radius:12px;min-height:60px}
.row:active{background:var(--card)}
.row img{width:50px;height:50px;border-radius:8px;background:#2a2a2e;object-fit:cover;flex-shrink:0}
.grow{flex:1;min-width:0}
.t{font-size:15px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.s{font-size:12px;color:var(--dim);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.acts{display:flex;gap:6px;flex-shrink:0}
button.pill{padding:11px 15px;border-radius:999px;border:0;background:var(--red);color:#fff;font-size:14px;font-weight:700;cursor:pointer;min-height:44px}
button.pill.ghost{background:var(--card2);color:#fff}
button.mv{width:44px;height:44px;border-radius:50%;border:0;background:var(--card2);color:#fff;font-size:18px;cursor:pointer}
button:disabled{opacity:.35}
.empty{color:var(--dim);font-size:14px;padding:14px 6px}
.qnum{width:22px;text-align:center;color:var(--dim);font-size:13px;font-weight:700;flex-shrink:0}
.spin{animation:p 1s infinite}@keyframes p{50%{opacity:.4}}
</style></head><body>
<header>
<div class=title>Guest <span>Queue</span></div>
<div id=banner></div>
</header>
<div class=now id=now><div class=grow><div class=na id=nowTxt>Connecting…</div></div></div>
<div class=search><input type=text id=q placeholder="Search songs to add…" autocomplete=off></div>
<div id=results></div>
<h2>Guest Queue</h2>
<div id=queue></div>
<h2>Up Next</h2>
<div id=mainq></div>
<script>
const T = ${org.json.JSONObject.quote(token)};
let LV = {canAdd:false,canReorder:false,canTransport:false};
let dead = false;          // stop polling once the link is expired/off
let lastQ = '';            // skip DOM rebuild when the queue hasn't changed
let lastMQ = '';           // same, for the TV's own queue
const $ = id => document.getElementById(id);
function esc(s){ return String(s||'').replace(/[&<>"]/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c])); }
function banner(cls, msg){ const b=$('banner'); b.className=cls||''; b.textContent=msg||''; }
// Every call carries the token. Returns {ok, status, data}. A 403 kills the session
// (token rotated on the TV or guest queue turned Off) — surfaced, never silent.
async function call(path, opts){
  try {
    const sep = path.includes('?') ? '&' : '?';
    const r = await fetch(path + sep + 't=' + encodeURIComponent(T), opts);
    const data = await r.json().catch(()=>null);
    if (r.status === 403){ expire(); return {ok:false, status:403, data}; }
    return {ok:r.ok, status:r.status, data};
  } catch(e){ return {ok:false, status:0, data:null}; }
}
function expire(){
  if (dead) return; dead = true;
  banner('warn','This link expired — the TV rotated the code or turned guest queue off. Scan the new QR on the TV.');
}
async function refresh(){
  if (dead) return;
  const {ok, status, data} = await call('/guest-api');
  if (!ok){
    if (status === 0) banner('off','Can’t reach the TV — same Wi-Fi? Retrying…');
    return;   // keep the last-known queue on screen; don't blank it
  }
  banner('', ''); LV = data;
  // Now playing
  const now = data.now;
  $('now').innerHTML = (now && now.title)
    ? (now.artworkUrl ? '<img src="'+esc(now.artworkUrl)+'">' : '<img>')
      + '<div class=grow><div class=cap>'+(now.playing?'Now Playing':'Paused')+'</div>'
      + '<div class=nt>'+esc(now.title)+'</div><div class=na>'+esc(now.artist)+'</div></div>'
      + (data.canTransport ? '<button id=tp>'+(now.playing?'⏸':'▶')+'</button>' : '')
    : '<div class=grow><div class=na>Nothing playing right now</div></div>';
  const tp = $('tp'); if (tp) tp.onclick = async () => { tp.disabled=true; await call('/guest-transport',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({action:'playpause'})}); refresh(); };
  // Queue — rebuild only when it changed (keeps taps from fighting the 2s poll)
  const q = data.queue || [];
  const sig = JSON.stringify(q.map(s=>s.id)) + data.canReorder + data.canTransport;
  if (sig !== lastQ){
    lastQ = sig;
    const box = $('queue'); box.innerHTML = '';
    q.forEach((s,i) => {
      const row = document.createElement('div'); row.className='row';
      row.innerHTML = '<div class=qnum><span style="color:#fa233b">\u25c6</span> '+(i+1)+'</div>'
        + (s.artworkUrl ? '<img src="'+esc(s.artworkUrl)+'">' : '<img>')
        + '<div class=grow><div class=t>'+esc(s.title)+'</div><div class=s>'+esc(s.artist)+'</div></div>'
        + (data.canReorder ? '<div class=acts><button class=mv data-m="-1" '+(i===0?'disabled':'')+'>↑</button><button class=mv data-m="1" '+(i===q.length-1?'disabled':'')+'>↓</button></div>' : '');
      if (data.canTransport){ row.style.cursor='pointer'; row.title='Tap to play now';
        row.onclick = async () => { row.style.opacity=.5; await call('/guest-play',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({source:'user',index:i})}); refresh(); }; }
      row.querySelectorAll('button').forEach(b => b.onclick = async (e) => { e.stopPropagation();
        const to = i + parseInt(b.dataset.m); if (to<0 || to>=q.length) return;
        row.querySelectorAll('button').forEach(x=>x.disabled=true);
        await call('/guest-move',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({from:i,to:to})});
        refresh();
      });
      box.appendChild(row);
    });
    if (!q.length) box.innerHTML = '<div class=empty>Queue is empty — search above to add a song.</div>';
  }
  // The TV's own upcoming queue (read-only) — rebuild only when it changed.
  const mq = data.mainQueue || [];
  const msig = JSON.stringify(mq.map(s=>s.id)) + data.canTransport;
  if (msig !== lastMQ){
    lastMQ = msig;
    const mbox = $('mainq'); mbox.innerHTML = '';
    mq.forEach((s,i) => {
      const row = document.createElement('div'); row.className='row';
      row.innerHTML = '<div class=qnum>'+(i+1)+'</div>'
        + (s.artworkUrl ? '<img src="'+esc(s.artworkUrl)+'">' : '<img>')
        + '<div class=grow><div class=t>'+esc(s.title)+'</div><div class=s>'+esc(s.artist)+'</div></div>';
      if (data.canTransport){ row.style.cursor='pointer'; row.title='Tap to jump to this song';
        row.onclick = async () => { row.style.opacity=.5; await call('/guest-play',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({source:'main',index:i})}); refresh(); }; }
      mbox.appendChild(row);
    });
    if (!mq.length) mbox.innerHTML = '<div class=empty>Nothing queued on the TV.</div>';
  }
}
async function search(){
  const term = $('q').value.trim(); if (!term) return;
  $('results').innerHTML = '<div class="empty spin">Searching…</div>';
  const {ok, data} = await call('/guest-search?q=' + encodeURIComponent(term));
  const box = $('results'); box.innerHTML = '';
  const songs = Array.isArray(data) ? data : [];
  if (!ok){ box.innerHTML = '<div class=empty>Search failed — try again.</div>'; return; }
  songs.forEach(s => {
    const row = document.createElement('div'); row.className='row';
    row.innerHTML = (s.artworkUrl ? '<img src="'+esc(s.artworkUrl)+'">' : '<img>')
      + '<div class=grow><div class=t>'+esc(s.title)+'</div><div class=s>'+esc(s.artistName)+'</div></div>'
      + '<div class=acts><button class="pill ghost">Next</button><button class=pill>+ Queue</button></div>';
    const [bNext, bAdd] = row.querySelectorAll('button');
    const send = async (action, btn) => {
      btn.disabled = true; const orig = btn.textContent; btn.textContent = '✓';
      const {ok} = await call('/guest-add',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:s.id,title:s.title,artistName:s.artistName,albumName:s.albumName,artworkUrl:(s.artworkTemplate||s.artworkUrl),durationMs:s.durationMs,action:action})});
      if (!ok){ btn.textContent = '✕'; }
      setTimeout(()=>{ btn.textContent = orig; btn.disabled = false; }, 1100);
      refresh();
    };
    bAdd.onclick = () => send('queue', bAdd);
    bNext.onclick = () => send('next', bNext);
    box.appendChild(row);
  });
  if (!box.children.length) box.innerHTML = '<div class=empty>No results.</div>';
}
$('q').addEventListener('keydown', e => { if (e.key === 'Enter'){ e.target.blur(); search(); } });
refresh();
setInterval(refresh, 2000);
</script></body></html>"""

    /** GET /native-status — phone page polls this for the native-login outcome. */
    private fun nativeStatusJson(): String {
        val s = nativeLoginState.value
        val signed = s.signedIn || runCatching { nativeHiroProvider.hiro.hasSessionCached() }.getOrDefault(false)
        return org.json.JSONObject()
            .put("busy", s.busy)
            .put("needsCode", s.needsCode)
            .put("signedIn", signed)
            .put("status", s.status)
            .toString()
    }

    /**
     * POST /native-login {email, password, code?} — phone user page → on-TV native login.
     * Acknowledges immediately; the outcome lands in [nativeLoginState] for /native-status
     * polling. Email/password/code are NEVER written to any log (email only, like profiles).
     */
    private fun handleNativeLogin(out: BufferedOutputStream, body: String) {
        val (email, password, code) = try {
            val j = org.json.JSONObject(body)
            Triple(j.optString("email", ""), j.optString("password", ""), j.optString("code", ""))
        } catch (_: Exception) {
            Triple(parseField(body, "email"), parseField(body, "password"), parseField(body, "code"))
        }
        if (email.isBlank() || password.isEmpty()) {
            send(out, 400, "application/json",
                "{\"ok\":false,\"error\":\"Email and password are required.\"}",
                "Cache-Control: no-store\r\n")
            return
        }
        val cleanCode = code.replace(" ", "")
        if (cleanCode.isNotEmpty() && (cleanCode.length != 6 || !cleanCode.all { it.isDigit() })) {
            send(out, 400, "application/json",
                "{\"ok\":false,\"error\":\"That code is not 6 digits.\"}",
                "Cache-Control: no-store\r\n")
            return
        }
        if (!startNativeLogin(email, password, cleanCode)) {
            send(out, 409, "application/json",
                "{\"ok\":false,\"error\":\"A native sign-in is already in progress on the TV.\"}",
                "Cache-Control: no-store\r\n")
            return
        }
        send(out, 200, "application/json", "{\"ok\":true}", "Cache-Control: no-store\r\n")
    }

    private fun handleRelay(out: BufferedOutputStream, body: String) {
        val (target, text, enter) = try {
            val j = org.json.JSONObject(body)
            Triple(
                j.optString("target", "email"),
                j.optString("text", ""),
                j.optBoolean("enter", false),
            )
        } catch (_: Exception) {
            Triple(parseField(body, "target"), parseField(body, "text"), parseField(body, "enter") == "true")
        }
        val kind = if (target in setOf("email", "password", "code", "connect")) target else "email"
        val handler = signInRelay
        val ok = handler != null && runCatching { handler(kind, text, enter) }.getOrDefault(false)
        if (!ok) {
            send(out, 409, "application/json",
                "{\"ok\":false,\"error\":\"No Apple sign-in is open on the TV. On the TV open Dev → Account → Sign In (or onboarding → Sign in on this TV), then try again.\"}",
                "Cache-Control: no-store\r\n")
            return
        }
        addLog("OK", "Phone relay → TV sign-in: $kind filled (${text.length} chars${if (enter) ", + Enter" else ""})")
        send(out, 200, "application/json", "{\"ok\":true}", "Cache-Control: no-store\r\n")
    }

    /** Phone page served at /signin: type here, it fills the field on the TV's Apple login. */
    private fun signInHtml(): String = """<!DOCTYPE html><html lang=en><head><meta charset=UTF-8>
<meta name=viewport content="width=device-width,initial-scale=1"><title>Apple Music TV — phone sign-in relay</title>
<style>
*{box-sizing:border-box}body{font-family:-apple-system,sans-serif;background:#0a0a0a;color:#e5e5e7;padding:20px;max-width:560px;margin:auto}
h1{font-size:19px;margin-bottom:4px}p{font-size:12px;color:#888;line-height:1.5;margin-bottom:10px}
label{display:block;font-size:11px;font-weight:600;color:#777;text-transform:uppercase;letter-spacing:.6px;margin:16px 0 6px}
input{width:100%;background:#1c1c1e;border:1.5px solid #2c2c2e;border-radius:8px;color:#fff;font-size:17px;padding:14px;outline:none}
input:focus{border-color:#fa233b}
.row{display:flex;gap:8px;margin-top:8px}
button{flex:1;padding:13px;border-radius:8px;font-size:14px;font-weight:600;border:none;cursor:pointer;background:#2c2c2e;color:#fff}
button:active{opacity:.7}button.go{background:#fa233b}
#st{margin-top:16px;font-size:13px;line-height:1.5;min-height:20px;color:#34c759}
#st.err{color:#ff453a}#open{color:#ffd60a;font-size:12px;margin-bottom:4px}
.note{font-size:11px;color:#555;margin-top:14px}
</style></head><body>
<h1>Sign in — type on your phone</h1>
<div id=open>Checking whether a sign-in is open on the TV…</div>
<form method=POST action=/request-signin style="margin:8px 0 4px"><button type=submit style="width:100%;padding:13px;border-radius:8px;font-size:14px;font-weight:600;border:none;cursor:pointer;background:#fa233b;color:#fff">Ask the TV to open sign-in</button></form>
<p>Use the red button above (or open <b>Sign In</b> on the TV — Dev → Account → Sign In, or the setup screen) so Apple’s login is on the TV screen.
Then type below: the text appears in the matching field on the TV screen. Filling a field never submits it —
<b>Send + Enter</b> presses Return in that field, which is Apple’s Continue / Sign In for <i>that step only</i>.
After sending a password or code it is cleared from this page.</p>
<label>Email / Apple ID</label>
<input id=email type=email autocomplete=username autocapitalize=off autocorrect=off spellcheck=false>
<div class=row><button onclick="send('email',false)">Fill email on TV</button><button class=go onclick="send('email',true)">Fill + Enter (continue)</button></div>
<label>Password</label>
<input id=password type=password autocomplete=current-password>
<div class=row><button onclick="send('password',false)">Fill password on TV</button><button class=go onclick="send('password',true)">Fill + Enter (sign in)</button></div>
<label>Verification code (2FA, if the TV asks)</label>
<input id=code type=text inputmode=numeric autocomplete=one-time-code autocapitalize=off autocorrect=off spellcheck=false>
<div class=row><button onclick="send('code',false)">Fill code on TV</button><button class=go onclick="send('code',true)">Fill + Enter</button></div>
<h1 id=native style="margin-top:28px">Native lossless sign-in (no web login)</h1>
<p>For on-device lossless/Atmos: this signs the TV in natively right here — no Apple web page on the TV
is involved, and nothing is typed on the TV. Leave the code empty on the first try; when Apple sends a
code to your trusted devices, enter it and tap again. The TV's Audio Quality pane shows the same status.
Password and code are cleared from this page right after sending.</p>
<label>Apple ID email</label>
<input id=nemail type=email autocomplete=username autocapitalize=off autocorrect=off spellcheck=false>
<label>Password</label>
<input id=npassword type=password autocomplete=current-password>
<label>Verification code (second attempt, if prompted)</label>
<input id=ncode type=text inputmode=numeric autocomplete=one-time-code autocapitalize=off autocorrect=off spellcheck=false>
<div class=row><button class=go onclick="nativeLogin()">Sign in natively on TV</button></div>
<div id=nst style="margin-top:10px;font-size:13px;line-height:1.5;min-height:20px;color:#34c759"></div>
<div id=st></div>
<div class=note>Sent only to your TV on this Wi-Fi, into the sign-in already open there. It is never logged.
The token itself is captured by the TV — Apple locks it to its own site, which is why the login stays on the TV screen.</div>
<script>
function setStatus(msg, err){ var el=document.getElementById('st'); el.textContent=msg||''; el.className=err?'err':''; }
async function pollOpen(){
  try {
    var r = await fetch('/relay-status', {cache:'no-store'});
    var s = await r.json();
    document.getElementById('open').textContent = s.active
      ? '● A sign-in is open on the TV — typing here will fill it.'
      : '○ No sign-in open on the TV yet — open Sign In on the TV first.';
  } catch(e) { document.getElementById('open').textContent = 'Could not reach the TV server.'; }
}
setInterval(pollOpen, 3000); pollOpen();
async function send(target, enter){
  var el = document.getElementById(target);
  var text = el.value;
  if (!text) { setStatus('That field is empty — type something first.', true); return; }
  setStatus('Sending…');
  try {
    var r = await fetch('/relay-input', {method:'POST', headers:{'Content-Type':'application/json'},
      body: JSON.stringify({target:target, text:text, enter:enter})});
    var s = await r.json().catch(function(){ return {}; });
    if (!r.ok || !s.ok) { setStatus(s.error || ('TV rejected it (HTTP ' + r.status + ')'), true); return; }
    if (target !== 'email') el.value = '';
    setStatus('Sent ' + target + ' (' + text.length + ' chars)' + (enter ? ' + Enter — watch the TV for the next step.' : ' — watch it appear on the TV.'));
  } catch(e) { setStatus('Could not reach the TV. Is its web server on and are you on the same Wi-Fi?', true); }
}
function setNStatus(msg, err){ var el=document.getElementById('nst'); if(!el) return; el.textContent=msg||''; el.style.color=err?'#ff453a':'#34c759'; }
async function pollNative(){
  try {
    var r = await fetch('/native-status', {cache:'no-store'});
    var s = await r.json();
    if (s.busy) setNStatus('Signing in on the TV…');
    else if (s.signedIn) setNStatus(s.status || 'Native session active on this TV.');
    else if (s.needsCode) setNStatus(s.status || 'Enter the 6-digit code, then tap Sign in again.', true);
    else if (s.status) setNStatus(s.status, true);
  } catch(e) { setNStatus('Could not reach the TV server.', true); }
}
setInterval(pollNative, 3000); pollNative();
async function nativeLogin(){
  var em = document.getElementById('nemail').value;
  var pw = document.getElementById('npassword').value;
  var cd = document.getElementById('ncode').value;
  if (!em || !pw) { setNStatus('Email and password are required.', true); return; }
  setNStatus('Sending to the TV…');
  try {
    var r = await fetch('/native-login', {method:'POST', headers:{'Content-Type':'application/json'},
      body: JSON.stringify({email:em, password:pw, code:cd})});
    var s = await r.json().catch(function(){ return {}; });
    document.getElementById('npassword').value = '';
    document.getElementById('ncode').value = '';
    if (!r.ok || !s.ok) { setNStatus(s.error || ('TV rejected it (HTTP ' + r.status + ')'), true); return; }
    setNStatus('Sent — the TV is signing in now. If Apple sends a code, the prompt appears here.');
    pollNative();
  } catch(e) { setNStatus('Could not reach the TV. Is its web server on and are you on the same Wi-Fi?', true); }
}
</script>
</body></html>"""

    private fun parseField(body: String, field: String) =
        body.split("&").find { it.startsWith("$field=") }?.removePrefix("$field=")
            ?.replace("+", " ")?.let { URLDecoder.decode(it, "UTF-8") } ?: ""

    /** A single self-contained text dump for bug reports: environment + crash + logs. */
    private fun bugReport(): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val crash = com.applemusicktv.util.CrashReporter.lastCrash(context)
        return buildString {
            appendLine("===== Apple Music TV — bug report =====")
            appendLine("Generated: $ts")
            appendLine("App: v${com.applemusicktv.BuildConfig.VERSION_NAME} (${com.applemusicktv.BuildConfig.VERSION_CODE})")
            appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
            appendLine("Standalone: ${standalonePrefs.rawEnabled()} · Token set: ${prefs.hasMUT()}")
            appendLine()
            appendLine("===== LAST CRASH =====")
            appendLine(crash ?: "(none recorded)")
            appendLine()
            appendLine("===== NETWORK REQUESTS =====")
            NetworkLog.getAll().forEach { appendLine(it) }
            appendLine()
            appendLine("===== APP LOG =====")
            getLogs().forEach { appendLine(it) }
        }
    }

    private fun status(): String {
        val snap = runCatching { guestStateProvider?.invoke() }.getOrNull()
        val npTitle = org.json.JSONObject.quote(snap?.nowTitle ?: "")
        val npArtist = org.json.JSONObject.quote(snap?.nowArtist ?: "")
        return """{"hasMUT":${prefs.hasMUT()},"mutLen":${prefs.getMUT().length},"url":"${serverUrl()}","signInOpen":${signInRelay != null},"hasCrash":${com.applemusicktv.util.CrashReporter.lastCrash(context) != null},"npTitle":$npTitle,"npArtist":$npArtist,"npPlaying":${snap?.isPlaying == true}}"""
    }
    // Proper JSON escaping. The old naive concat only swapped " → ', so any log line with a
    // backslash, newline, tab or control char (a path, the "\u0000advancing" guard sentinel, etc.)
    // produced MALFORMED JSON → the :8080 page's JSON.parse threw and the whole app-log view went
    // blank/stale. org.json.JSONArray escapes everything correctly.
    private fun logsJson() = org.json.JSONArray(getLogs()).toString()
    private fun netLogsJson() = org.json.JSONArray(NetworkLog.getAll()).toString()

    private fun applyGuestLevel(v: String?) {
        val lvl = com.applemusicktv.data.GuestLevel.entries.firstOrNull { it.name.equals(v?.trim(), true) }
            ?: com.applemusicktv.data.GuestLevel.OFF
        guestPrefs.setLevel(lvl)
        if (lvl != com.applemusicktv.data.GuestLevel.OFF) { guestPrefs.setEnabled(true); guestPrefs.ensureToken() }
        addLog("OK", "Guest level → ${lvl.label}")
    }

    /** Render a QR matrix as an inline SVG (server-side) with a 4-module quiet zone. */
    private fun qrSvg(text: String, px: Int = 220): String {
        val m = com.applemusicktv.util.QrCode.encode(text) ?: return ""
        val n = m.size; val margin = 4; val dim = n + margin * 2
        val sb = StringBuilder()
        sb.append("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 $dim $dim' width='$px' height='$px' shape-rendering='crispEdges' style='border-radius:8px'>")
        sb.append("<rect width='$dim' height='$dim' fill='#fff'/>")
        for (y in 0 until n) for (x in 0 until n) if (m[y][x]) sb.append("<rect x='${x + margin}' y='${y + margin}' width='1' height='1' fill='#000'/>")
        sb.append("</svg>")
        return sb.toString()
    }

    private fun html(): String {
        val has = prefs.hasMUT()
        val preview = if (has) prefs.getMUT().take(32) + "…" else ""
        val currentOffset = lyricsOffsetPrefs.getOffset()
        val currentBeatLatency = beatAnalyzer.latencyMs
        val standaloneOn = standalonePrefs.rawEnabled()
        val serverIp = serverPrefs.getPcServerIp()
        val pp = context.getSharedPreferences("player_state", Context.MODE_PRIVATE)
        val volLevelOn = pp.getBoolean("volume_leveling", false)
        val bgPlayOn = pp.getBoolean("background_play", true)
        val currentCrossfade = crossfadePrefs.getDuration()
        val crossfadeSec = "%.1f".format(currentCrossfade / 1000f)
        val gLevel = guestPrefs.level()
        val gToken = if (gLevel != com.applemusicktv.data.GuestLevel.OFF) guestPrefs.ensureToken() else guestPrefs.token()
        val guestUrl = "${serverUrl()}/guest?t=$gToken"
        val guestQr = if (gLevel != com.applemusicktv.data.GuestLevel.OFF && gToken.isNotBlank()) qrSvg(guestUrl) else ""
        val guestLevelButtons = com.applemusicktv.data.GuestLevel.entries.joinToString("") { lvl ->
            val sel = lvl == gLevel
            "<button name=level value=${lvl.name} class='btn ${if (sel) "btn-p" else "btn-s"}' type=submit style='text-align:left;margin-top:0'>${lvl.label}<div style='font-size:10px;font-weight:400;color:${if (sel) "#ffd7dc" else "#555"}'>${lvl.hint}</div></button>"
        }
        val logRows = getLogs().reversed().take(80).joinToString("") { log ->
            val cls = when { log.contains("[OK]") -> "g"; log.contains("[ERROR]") -> "r"; log.contains("[WARN]") -> "y"; else -> "d" }
            "<div class=$cls>${log.replace("<","&lt;")}</div>"
        }.ifEmpty { "<div class=d>No logs yet.</div>" }
        val netRows = NetworkLog.getAll().reversed().take(100).joinToString("") { log ->
            val cls = when { log.contains("✓") -> "g"; log.contains("✗") -> "r"; else -> "d" }
            "<div class=$cls>${log.replace("<","&lt;")}</div>"
        }.ifEmpty { "<div class=d>No requests yet.</div>" }
        return """<!DOCTYPE html><html lang=en><head><meta charset=UTF-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>Apple Music TV</title><style>
*{box-sizing:border-box;margin:0;padding:0}body{font-family:-apple-system,sans-serif;background:#0a0a0a;color:#e5e5e7;padding:20px;max-width:620px;margin:auto}
h1{font-size:20px;font-weight:700;margin-bottom:2px}
.sub{font-size:11px;color:#444;margin-bottom:20px;font-family:monospace}
.card{background:#111;border-radius:12px;padding:16px;margin-bottom:12px}
h2{font-size:10px;font-weight:600;color:#555;text-transform:uppercase;letter-spacing:.8px;margin-bottom:12px}
.row{display:flex;align-items:center;gap:10px;margin-bottom:10px}
.dot{width:9px;height:9px;border-radius:50%;flex-shrink:0}
.dot-g{background:#34c759}.dot-r{background:#ff3b30}
.g{color:#34c759}.r{color:#ff3b30}.y{color:#ffd60a}.d{color:#555}
.label{font-size:13px;color:#ccc}
.sub2{font-size:10px;color:#555;font-family:monospace;word-break:break-all;margin-top:2px}
textarea{width:100%;background:#1c1c1e;border:1.5px solid #2c2c2e;border-radius:8px;color:#e5e5e7;font-family:monospace;font-size:11px;padding:10px;min-height:80px;outline:none;resize:vertical}
textarea:focus{border-color:#fa233b}
.btn{display:block;width:100%;padding:12px;border-radius:8px;font-size:14px;font-weight:600;border:none;cursor:pointer;margin-top:8px;text-align:center}
.btn-p{background:#fa233b;color:#fff}.btn-s{background:#1c1c1e;color:#888}
.btn:active{opacity:.7}
ol{font-size:12px;color:#666;line-height:2.4;padding-left:18px}code{color:#fa233b;font-family:monospace;font-size:11px}
.logs{background:#080808;border-radius:8px;padding:10px;max-height:240px;overflow-y:auto;font-family:monospace;font-size:10px;line-height:1.8}
.rbar{display:flex;justify-content:space-between;align-items:center;margin-bottom:8px}
.rbtn{background:none;border:1px solid #222;color:#555;padding:4px 12px;border-radius:6px;font-size:11px;cursor:pointer}
.rbtn:active{color:#aaa}
</style>
<script>
function refresh(){
  fetch('/status').then(r=>r.json()).then(s=>{
    const el=document.getElementById('status');
    if(el)el.innerHTML=s.hasMUT?'<div class="row"><div class="dot dot-g"></div><div><div class=label>Music-User-Token active</div></div></div>':'<div class="row"><div class="dot dot-r"></div><div><div class=label>No token</div></div></div>';
    const np=document.getElementById('np');
    if(np){if(s.npTitle){np.style.display='flex';document.getElementById('npt').textContent=(s.npPlaying?'▶ ':'⏸ ')+s.npTitle;document.getElementById('npa').textContent=s.npArtist||'';}else{np.style.display='none';}}
  });
  fetch('/logs').then(r=>r.json()).then(logs=>{
    const el=document.getElementById('applogs');
    if(el)el.innerHTML=logs.reverse().slice(0,80).map(l=>{const c=l.includes('[OK]')?'g':l.includes('[ERROR]')?'r':l.includes('[WARN]')?'y':'d';return'<div class='+c+'>'+l.replace(/</g,'&lt;')+'</div>';}).join('')||'<div class=d>No logs.</div>';
  });
  fetch('/netlogs').then(r=>r.json()).then(logs=>{
    const el=document.getElementById('netlogs');
    if(el)el.innerHTML=logs.reverse().slice(0,100).map(l=>{const c=l.includes('✓')?'g':l.includes('✗')?'r':'d';return'<div class='+c+'>'+l.replace(/</g,'&lt;')+'</div>';}).join('')||'<div class=d>No requests.</div>';
  });
}
setInterval(refresh,3000);refresh();
function copyLogs(id){
  fetch(id==='applogs'?'/logs':'/netlogs').then(r=>r.json()).then(logs=>{
    const text=logs.reverse().join('\n');
    const b=document.getElementById('copy-'+id);
    const done=()=>{const orig=b.textContent;b.textContent='Copied!';setTimeout(()=>b.textContent=orig,1500);};
    // navigator.clipboard only exists in a secure context (HTTPS/localhost). This
    // page is served over plain HTTP on a LAN IP, so it's usually undefined — fall
    // back to a hidden textarea + execCommand, which works in insecure contexts.
    if(navigator.clipboard&&window.isSecureContext){
      navigator.clipboard.writeText(text).then(done).catch(()=>legacyCopy(text,done,b));
    } else { legacyCopy(text,done,b); }
  });
}
function legacyCopy(text,done,b){
  try{
    const ta=document.createElement('textarea');
    ta.value=text;ta.style.position='fixed';ta.style.top='0';ta.style.left='0';ta.style.opacity='0';
    document.body.appendChild(ta);ta.focus();ta.select();
    const ok=document.execCommand('copy');
    document.body.removeChild(ta);
    if(ok)done();else{b.textContent='Copy failed';setTimeout(()=>b.textContent='Copy',1500);}
  }catch(e){b.textContent='Copy failed';setTimeout(()=>b.textContent='Copy',1500);}
}
</script>
</head><body>
<h1>Apple Music TV</h1>
<p class=sub>${serverUrl()}</p>

<div id=np class=card style="display:none;align-items:center;gap:12px">
<div class=dot style="background:#34c759"></div>
<div style="flex:1;min-width:0"><div id=npt class=label style="white-space:nowrap;overflow:hidden;text-overflow:ellipsis"></div><div id=npa class=sub2 style="color:#888;font-family:-apple-system,sans-serif"></div></div>
</div>

<div class=card>
<h2>Status</h2>
<div id=status>
<div class=row><div class="dot ${if(has)"dot-g" else "dot-r"}"></div><div><div class=label>Music-User-Token</div>${if(has)"<div class=sub2>$preview</div>" else "<div class=sub2 style=color:#555>Not set — paste below</div>"}</div></div>
</div>
</div>

<div class=card>
<h2>Connect Apple Music — pick one</h2>
<div style="font-size:13px;color:#aaa;line-height:1.55"><b style="color:#fff">Option 1 — Native sign-in (recommended).</b>
Email, password and 2FA happen right here on the phone; the TV signs itself in, directly, with no web page and no computer. This is also the only path that unlocks Lossless, Hi-Res and Dolby Atmos. Leave the code box empty first — if Apple sends a code, come back and enter it.</div>
<form method=GET action=/signin>
<button class="btn btn-p" type=submit>Start native sign-in</button>
</form>
<div style="font-size:13px;color:#aaa;line-height:1.55;margin-top:16px"><b style="color:#fff">Option 2 — Type your Apple ID on this phone, the other way.</b>
Press the button and Apple's real sign-in page opens <b>on the TV</b>; you then type your email / password / code on the next page here, and it fills in on the TV as you type, with the TV grabbing the token itself. (The login has to happen on the TV: Apple locks the token to its own site, so a phone-only sign-in isn't possible this way.) AAC only — no Lossless/Hi-Res/Atmos.</div>
<form method=POST action=/request-signin>
<button class="btn btn-p" type=submit>Open sign-in on the TV, then type here</button>
</form>
<div style="font-size:10px;color:#555;margin-top:8px">No phone handy? On the TV: Dev → Account → Sign In opens the same Apple login, typed with the remote.</div>
<div style="font-size:13px;color:#aaa;line-height:1.55;margin-top:16px"><b style="color:#fff">Option 3 — Paste a Music-User-Token.</b>
For when you already have one. Get it from the AM MUT Extractor app, or from <code>music.apple.com</code> in a desktop browser (see "How to get your token" below). AAC only — no Lossless/Hi-Res/Atmos.</div>
<form method=POST action=/set-token>
<textarea name=mut placeholder="eyJra… paste your Music-User-Token here"></textarea>
<button class="btn btn-p" type=submit>Save Token</button>
</form>
${if(has)"<form method=POST action=/clear-token><button class='btn btn-s' type=submit>Clear Token</button></form>" else ""}
</div>

<div class=card>
<h2>Lyrics Offset</h2>
<div class=row><div class=label>Current offset</div><div class=sub2 style=color:#aaa>${currentOffset}ms</div></div>
<form method=POST action=/set-lyrics-offset>
<input name=offset type=number value="$currentOffset" placeholder="0" style="width:100%;background:#1c1c1e;border:1.5px solid #2c2c2e;border-radius:8px;color:#e5e5e7;font-family:monospace;font-size:13px;padding:10px;outline:none;margin-top:4px">
<button class="btn btn-p" type=submit style=margin-top:8px>Set Offset (ms)</button>
</form>
<div style="font-size:10px;color:#555;margin-top:8px">Positive = lyrics show earlier. Negative = later. Try +200 if lyrics feel late.</div>
</div>

<div class=card>
<h2>Beat Latency</h2>
<div class=row><div class=label>Current latency</div><div class=sub2 style=color:#aaa>${currentBeatLatency}ms</div></div>
<form method=POST action=/set-beat-latency>
<input name=latency type=range min=0 max=500 step=10 value="$currentBeatLatency" oninput="document.getElementById('bv').textContent=this.value+'ms'" style="width:100%;accent-color:#fa233b;margin-top:8px">
<div style="font-size:12px;color:#aaa;text-align:center;margin-top:4px"><span id=bv>${currentBeatLatency}ms</span></div>
<button class="btn btn-p" type=submit style=margin-top:8px>Apply &amp; Reset</button>
</form>
<div style="font-size:10px;color:#555;margin-top:8px">0 = TV speakers. ~200 = typical Bluetooth. Resets beat buffer on apply.</div>
</div>

<div class=card>
<h2>Computer (proxy server)</h2>
<div class=row><div class=label>Current</div><div class=sub2 style=color:#aaa>${if (serverIp.isEmpty()) "not set" else serverIp}</div></div>
<form method=POST action=/set-server-ip>
<input name=serverip type=text inputmode=decimal placeholder="192.168.1.190" value="$serverIp" style="width:100%;box-sizing:border-box;padding:10px;margin-top:8px;border-radius:6px;border:1px solid #333;background:#0d0d0d;color:#fff;font-family:monospace;font-size:15px">
<button class="btn btn-p" type=submit style=margin-top:8px>Set Computer IP</button>
</form>
<div style="font-size:10px;color:#555;margin-top:8px">Port 3000 is assumed. Needed for browse, library, search and lyrics. Leave blank to use the built-in default.</div>
</div>

<!-- Standalone toggle moved to the on-TV Dev menu (Settings → Standalone playback); removed here so
     there's one source of truth. The footer still shows its current status. -->

<div class=card>
<h2>Guest Queue</h2>
<div style="font-size:12px;color:#aaa;margin-bottom:10px">Let guests add songs from their phone. Tap a level to set what they can do:</div>
<form method=POST action=/set-guest-level><div style="display:flex;flex-direction:column;gap:6px">$guestLevelButtons</div></form>
${if (guestQr.isNotEmpty()) "<div style='text-align:center;margin-top:14px'><div style='display:inline-block'>$guestQr</div><div class=sub2 style='color:#aaa;margin-top:8px;word-break:break-all'>Scan to join — $guestUrl</div></div>" else "<div style='font-size:11px;color:#555;margin-top:10px'>Pick a level above to show the join QR code.</div>"}
</div>

<div class=card>
<h2>Volume Leveling</h2>
<div class=row><div class=label>Status</div><div class=sub2 style="color:${if (volLevelOn) "#6bcb77" else "#aaa"}">${if (volLevelOn) "ON — evening out loudness" else "OFF — each track at its own level"}</div></div>
<form method=POST action=/set-volume-leveling>
<input type=hidden name=vol value="${if (volLevelOn) "0" else "1"}">
<button class="btn ${if (volLevelOn) "" else "btn-p"}" type=submit style=margin-top:8px>${if (volLevelOn) "Turn OFF" else "Turn ON"}</button>
</form>
<div style="font-size:10px;color:#555;margin-top:8px">Slow automatic gain so quiet masters come up and loud ones come down. Takes effect immediately. Watch it work in the App Logs (VOL lines).</div>
</div>

<div class=card>
<h2>Background Play</h2>
<div class=row><div class=label>Status</div><div class=sub2 style="color:${if (bgPlayOn) "#6bcb77" else "#aaa"}">${if (bgPlayOn) "ON — keeps playing in background" else "OFF — pauses when you leave"}</div></div>
<form method=POST action=/set-background-play>
<input type=hidden name=bg value="${if (bgPlayOn) "0" else "1"}">
<button class="btn ${if (bgPlayOn) "" else "btn-p"}" type=submit style=margin-top:8px>${if (bgPlayOn) "Turn OFF" else "Turn ON"}</button>
</form>
<div style="font-size:10px;color:#555;margin-top:8px">Applies on the next app launch.</div>
</div>

<div class=card>
<h2>Crossfade</h2>
<div class=row><div class=label>Current length</div><div class=sub2 style=color:#aaa>${crossfadeSec}s</div></div>
<form method=POST action=/set-crossfade>
<input name=crossfade type=range min=${CrossfadePreferences.MIN_MS} max=${CrossfadePreferences.MAX_MS} step=500 value="$currentCrossfade" oninput="document.getElementById('cv').textContent=(this.value/1000).toFixed(1)+'s'" style="width:100%;accent-color:#fa233b;margin-top:8px">
<div style="font-size:12px;color:#aaa;text-align:center;margin-top:4px"><span id=cv>${crossfadeSec}s</span></div>
<button class="btn btn-p" type=submit style=margin-top:8px>Set Crossfade</button>
</form>
<div style="font-size:10px;color:#555;margin-top:8px">Applies from the next song — a fade already running keeps its length. Longer fades need the next track prefetched earlier.</div>
</div>

<div class=card>
<h2>Bug Report</h2>
<div class=row><div class=label>Last crash</div><div class=sub2 style="color:${if (com.applemusicktv.util.CrashReporter.lastCrash(context) != null) "#ff3b30" else "#6bcb77"}">${if (com.applemusicktv.util.CrashReporter.lastCrash(context) != null) "crash on file" else "none"}</div></div>
<a class="btn btn-p" href=/report download style=text-decoration:none>Download Bug Report</a>
<form method=POST action=/clear-crash><button class="btn btn-s" type=submit>Clear crash log</button></form>
<div style="font-size:10px;color:#555;margin-top:8px">Bundles app version, device, the last crash and recent app + network logs into one text file to share.</div>
</div>

<div class=card>
<h2>How to get your token</h2>
<ol>
<li>Open <strong style=color:#ccc>music.apple.com</strong> in Chrome · sign in</li>
<li>DevTools (F12) → Network tab</li>
<li>Play any song</li>
<li>Find request to <code>amp-api-edge.music.apple.com</code></li>
<li>Copy the <code>Media-User-Token</code> request header value</li>
</ol>
</div>

<div class=card>
<div class=rbar><h2 style=margin:0>Network Activity</h2><div style=display:flex;gap:6px><button class=rbtn id=copy-netlogs onclick="copyLogs('netlogs')">Copy</button><button class=rbtn onclick=refresh()>↻</button></div></div>
<div class=logs id=netlogs>$netRows</div>
</div>

<div class=card>
<div class=rbar><h2 style=margin:0>App Logs</h2><div style=display:flex;gap:6px><button class=rbtn id=copy-applogs onclick="copyLogs('applogs')">Copy</button><button class=rbtn onclick=refresh()>↻</button></div></div>
<div class=logs id=applogs>$logRows</div>
</div>
</body></html>"""
    }
}
