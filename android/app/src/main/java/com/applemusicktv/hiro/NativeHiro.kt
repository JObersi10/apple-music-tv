package com.applemusicktv.hiro

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * On-device Hiro-equivalent facade (provision/login/acquire) — the Kotlin
 * counterpart of backends/port.py + runtime.py login/run, scoped to the
 * Android store path. All crypto/protocol pieces are vector-tested ports.
 */
class NativeHiro(
    private val http: HiroHttp,
    private val stateDir: File,
    private val userAgent: String = "Music/6.0 Android/14 model/Pixel 8 build/1447 (dt:66)",
    private val storefront: String = "143441",
    private val clock: () -> Double = { System.currentTimeMillis() / 1000.0 },
) {
    data class LoginResult(
        val dsid: String, val storefront: String, val sessionFile: String,
        val mediaUserToken: String? = null,
    )

    /** Diagnostics sink (wired to the TV's :8080 logs by InAppWebServer). Tag + message, no secrets. */
    var diagnosticLogger: ((String, String) -> Unit)? = null

    private fun dlog(tag: String, message: String) {
        runCatching { diagnosticLogger?.invoke(tag, message) }
    }

    private fun readJson(file: File): JSONObject? =
        if (file.isFile) runCatching { JSONObject(file.readText()) }.getOrNull() else null

    private fun writeJson(file: File, value: Any?) {
        file.parentFile?.mkdirs()
        val text = when (value) {
            is JSONObject -> value.toString()
            is JSONArray -> value.toString()
            else -> JSONObject.wrap(value).toString()
        }
        file.writeText(text)
    }

    @Suppress("UNCHECKED_CAST")
    private fun jsonToMap(obj: JSONObject): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for (key in obj.keys()) {
            out[key] = when (val v = obj[key]) {
                is JSONObject -> jsonToMap(v)
                is JSONArray -> (0 until v.length()).map { idx ->
                    when (val e = v[idx]) {
                        is JSONObject -> jsonToMap(e)
                        is JSONArray -> (0 until e.length()).map { e[it] }
                        else -> e
                    }
                }
                JSONObject.NULL -> null
                else -> v
            }
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    fun loadProfile(): DeviceProfile? {
        val data = readJson(File(stateDir, "device.json")) ?: return null
        return try {
            val profile = DeviceProfile.fromDict(jsonToMap(data))
            validateStoreProfile(profile)
            profile
        } catch (e: Exception) {
            null
        }
    }

    fun loadSession(): StoreSession? {
        val data = readJson(File(stateDir, "store.json")) ?: return null
        return try { StoreSession.fromDict(jsonToMap(data)) } catch (e: Exception) { null }
    }

    /** Email used for the current native session (persisted at login; identity.json fallback). */
    fun loadAccountEmail(): String? {
        readJson(File(stateDir, "account.json"))?.optString("email")?.takeIf { it.isNotEmpty() }?.let { return it }
        readJson(File(stateDir, "identity.json"))?.optString("username")?.takeIf { it.isNotEmpty() }?.let { return it }
        // Logins from before account.json existed: the stored store-auth response carries
        // account.accountInfo.appleId — that's the account email, name the profile with it.
        val info = loadSession()?.account?.get("accountInfo") as? Map<*, *>
        return (info?.get("appleId") as? String)?.takeIf { it.isNotEmpty() }
    }

    /** Drop the native session files (local profile deletion). Keeps the provisioned device. */
    fun logout() {
        listOf("store.json", "session.json", "account.json").forEach { File(stateDir, it).delete() }
        sessionCacheValue = false
        sessionCacheAtMs = 0L
    }

    fun hasSession(): Boolean {
        val session = loadSession() ?: return false
        return session.dsid.isNotEmpty() && session.passwordToken.isNotEmpty() && loadProfile() != null
    }

    @Volatile
    private var sessionCacheAtMs = 0L

    @Volatile
    private var sessionCacheValue = false

    /** Cached hasSession for hot paths (5s TTL, file IO + JSON parse avoided per call). */
    fun hasSessionCached(): Boolean {
        val now = System.currentTimeMillis()
        if (now - sessionCacheAtMs < 5_000L) return sessionCacheValue
        val value = runCatching { hasSession() }.getOrDefault(false)
        sessionCacheValue = value
        sessionCacheAtMs = now
        return value
    }

    fun provision(username: String): DeviceProfile {
        stateDir.mkdirs()
        val stored = readJson(File(stateDir, "identity.json"))
        val storedDevice = readJson(File(stateDir, "device.json"))
        val effectiveUsername = username.ifEmpty { stored?.optString("username") ?: "" }
        require(effectiveUsername.isNotEmpty()) {
            "provision needs a username when identity.json is absent"
        }
        val expectedAid = Identity.androidIdFromUsername(effectiveUsername)
        fun guidF2(guid: Any?): String? {
            val g = guid?.toString() ?: return null
            val parts = g.split(".")
            return if (parts.size > 2) parts[2] else null
        }
        var f2: String? = null
        for (candidate in listOf(stored, storedDevice)) {
            if (candidate == null) continue
            val candAid = candidate.optString("android_id")
            val candF2 = guidF2(candidate.opt("guid"))
            if (candAid == expectedAid && candF2 != null) { f2 = candF2; break }
        }
        val identity = Identity.identityFromUsername(effectiveUsername, f2 = f2)
        val profile = Profile.provisionStore(
            http, identity, now = clock.invoke() ?: 0.0, storefront = storefront)
        writeJson(File(stateDir, "identity.json"), mapOf(
            "username" to effectiveUsername,
            "android_id" to identity.androidId,
            "guid" to identity.guid,
            "device_id" to identity.deviceId,
        ))
        writeJson(File(stateDir, "device.json"), profile.toDict())
        return profile
    }

    private fun openSap(client: StoreClient): SapSetupSession {
        val bag = client.loadBag()
        val headers = client.baseHeaders().filterKeys {
            it !in setOf("X-Apple-AMD", "X-Apple-AMD-M", "X-Apple-Store-Front")
        }
        return SapDriver.openSapSession(http, bag, headers, platform = "android")
    }

    private fun attachLoginProvisioner(client: StoreClient, identity: DeviceIdentity) {
        client.provisioner = { spim, result, response ->
            val bag = client.bag ?: emptyMap<String, Any>()
            val finishUrl = bag["amd-finish-provisioning"] as? String
            val responseStorefront = headerValue(responseHeaders(response), "x-set-apple-store-front")
            val effectiveStorefront = responseStorefront.ifEmpty { storefront }
            var provisionIdentity = identity
            val devicePath = File(stateDir, "device.json")
            if (devicePath.isFile) {
                val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                    .format(java.util.Date())
                var backup = File(devicePath.parentFile, devicePath.name + ".bak-$stamp")
                var counter = 1
                while (backup.exists()) {
                    backup = File(devicePath.parentFile, devicePath.name + ".bak-$stamp-$counter")
                    counter++
                }
                devicePath.copyTo(backup)
                val existing = loadProfile()
                if (existing != null && existing.androidId.isNotEmpty()) {
                    provisionIdentity = DeviceIdentity(
                        androidId = existing.androidId,
                        guid = existing.guid.ifEmpty { identity.guid },
                        deviceId = existing.deviceId.ifEmpty { identity.deviceId },
                    )
                }
            }
            val profile = Profile.provisionStoreFromChallenge(
                http, provisionIdentity, spim, now = clock.invoke() ?: 0.0,
                storefront = effectiveStorefront, finishUrl = finishUrl)
            writeJson(devicePath, profile.toDict())
            profile
        }
    }

    private fun loginIdentity(email: String): DeviceIdentity {
        val stored = readJson(File(stateDir, "identity.json"))
        if (stored != null && stored.has("android_id") && stored.optString("android_id").isNotEmpty()) {
            val guid = stored.optString("guid")
            val f2 = guid.split(".").getOrNull(2)
            return if (f2 != null) Identity.buildIdentity(stored.optString("android_id"), f2 = f2)
            else Identity.buildIdentity(stored.optString("android_id"))
        }
        if (stored != null && stored.has("username") && stored.optString("username").isNotEmpty()) {
            return Identity.identityFromUsername(stored.optString("username"))
        }
        if (email.isNotEmpty()) return Identity.identityFromUsername(email)
        throw IllegalArgumentException("first-boot login needs an identity.json or an account email")
    }

    fun login(email: String, password: String, twoFactor: (() -> String)? = null): LoginResult {
        val profile = loadProfile()
        dlog("HIRO", "login start email=$email profile=${if (profile == null) "none — provisioning path" else "existing device"}")
        val client: StoreClient
        val loginGuid: String?
        if (profile == null) {
            val identity = loginIdentity(email)
            val agent = if (identity.androidId.isNotEmpty()) Identity.androidUserAgent(identity.androidId) else userAgent
            client = StoreClient(
                http = http,
                guidIn = identity.guid,
                machineIdHeaderIn = "",
                otpHeaderIn = { "" },
                sapIn = null,
                clock = clock,
                userAgentIn = agent,
                protocol = "android_amp",
            )
            attachLoginProvisioner(client, identity)
            dlog("HIRO", "provisioning armed on SAP challenge")
            loginGuid = identity.guid.ifEmpty { null }
        } else {
            client = StoreClient(
                http = http,
                sapIn = null,
                clock = clock,
                userAgentIn = userAgent,
                protocol = "android_amp",
                profileIn = profile,
            )
            loginGuid = profile.guid.ifEmpty { profile.storeId }
        }
        dlog("HIRO", "SAP setup start (bag + cert + exchange)")
        client.sap = openSap(client)
        dlog("HIRO", "SAP session ready — store auth start")
        val session = try {
            client.login(email, password, twoFactor, guidOverride = loginGuid, platform = "android")
        } catch (e: Exception) {
            dlog("HIRO", "store auth failed: ${e.message}")
            throw e
        }
        dlog("HIRO", "store auth OK dsid=${session.dsid} storefront=${session.storefront}")
        val storeFile = File(stateDir, "store.json")
        writeJson(storeFile, session.toDict())
        writeJson(File(stateDir, "session.json"), session.toDict())
        // Who is signed in (NO tokens here) — account lists label the native profile with it.
        writeJson(File(stateDir, "account.json"), mapOf(
            "email" to email,
            "dsid" to session.dsid,
            "storefront" to session.storefront,
        ))
        // Exchange the fresh store session for an amp-api MUT so a native-only sign-in
        // also unlocks Home/Library/search standalone. Failure is non-fatal (fallback: paste/web MUT).
        val mediaUserToken = runCatching {
            AmpTokens.acquireAmpTokens(client, session) { m -> dlog("HIRO", m) }.mediaUserToken
        }.onFailure { dlog("HIRO", "MUT exchange failed: ${it.message}") }.getOrNull()
        return LoginResult(
            dsid = session.dsid, storefront = session.storefront,
            sessionFile = File(stateDir, "session.json").absolutePath,
            mediaUserToken = mediaUserToken,
        )
    }

    /** Exchange the STORED session for a MUT (boot-time fill-in when login predates the exchange). */
    fun exchangeMediaUserToken(): String? {
        val profile = loadProfile() ?: return null
        val session = loadSession() ?: return null
        val client = StoreClient(
            http = http, sapIn = null, clock = clock, userAgentIn = userAgent,
            protocol = "android_amp", profileIn = profile)
        client.sap = openSap(client)
        return AmpTokens.acquireAmpTokens(client, session) { m -> dlog("HIRO", m) }.mediaUserToken
    }

    fun acquire(
        adamId: String,
        quality: String,
        outFile: File,
        headers: Map<String, String>? = null,
        allowAlac: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): LiveAcquire.AcquireResult {
        val profile = loadProfile()
            ?: throw IllegalStateException("native acquire needs a provisioned device profile (device.json)")
        val session = loadSession()
            ?: throw IllegalStateException("native acquire needs a store session (store.json) — log in first")
        val client = StoreClient(
            http = http, sapIn = null, clock = clock, userAgentIn = userAgent,
            protocol = "android_amp", profileIn = profile)
        dlog("HIRODL", "acquire start adam=$adamId q=$quality")
        client.sap = openSap(client)
        return LiveAcquire.acquireToFile(
            http, client, session, profile, adamId, quality, outFile, headers = headers,
            allowAlac = allowAlac,
            log = { message -> dlog("HIRODL", message) },
            isCancelled = isCancelled)
    }

    /** Rendition labels available for a track (Get Info), via the same dispatch as acquire.
     *  This used to fail completely silently — any dispatch error just became an empty list
     *  with nothing logged, which is why "renditions don't load" had no trail to follow. */
    fun listCodecLabels(adamId: String): List<String> {
        val profile = loadProfile() ?: run { dlog("HIRODL", "listCodecLabels adam=$adamId: no profile"); return emptyList() }
        val session = loadSession() ?: run { dlog("HIRODL", "listCodecLabels adam=$adamId: no session"); return emptyList() }
        return try {
            val client = StoreClient(
                http = http, sapIn = null, clock = clock, userAgentIn = userAgent,
                protocol = "android_amp", profileIn = profile)
            client.sap = openSap(client)
            val labels = LiveAcquire.listVariantLabels(http, client, session, profile, adamId)
            dlog("HIRODL", "listCodecLabels adam=$adamId: ${labels.size} rendition(s)")
            labels
        } catch (e: Exception) {
            dlog("HIRODL", "listCodecLabels adam=$adamId failed: ${e.message}")
            emptyList()
        }
    }
}
