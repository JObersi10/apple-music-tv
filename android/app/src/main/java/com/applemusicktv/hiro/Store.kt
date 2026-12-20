package com.applemusicktv.hiro

import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class StoreError(message: String, cause: Throwable? = null) : Exception(message, cause)

data class Cookie(
    val name: String,
    val value: String,
    var domain: String,
    var path: String = "/",
    var expires: Double? = null,
) {
    fun matches(host: String, path: String, now: Double): Boolean {
        if (expires != null && expires!! <= now) return false
        val domain = domain.trimStart('.').lowercase()
        val h = host.lowercase()
        if (!(h == domain || h.endsWith(".$domain"))) return false
        return path.startsWith(this.path)
    }
}

class CookieJar {
    private val lock = ReentrantLock()
    val cookies: MutableList<Cookie> = mutableListOf()

    fun updateFromHeaders(url: String, headers: List<Pair<String, String>>) {
        val parsed = URI(url)
        val host = parsed.host ?: ""
        val path = parsed.path?.ifEmpty { "/" } ?: "/"
        for ((name, value) in headers) {
            if (!name.equals("set-cookie", ignoreCase = true)) continue
            val parts = value.split(";").map { it.trim() }
            if (parts.isEmpty() || !parts[0].contains('=')) continue
            val eq = parts[0].indexOf('=')
            val cookie = Cookie(parts[0].substring(0, eq).trim(), parts[0].substring(eq + 1).trim(), host, path)
            for (attribute in parts.drop(1)) {
                val lowered = attribute.lowercase()
                when {
                    lowered.startsWith("domain=") -> cookie.domain = attribute.substringAfter('=').trim()
                    lowered.startsWith("path=") -> cookie.path = attribute.substringAfter('=').trim()
                    lowered.startsWith("expires=") -> cookie.expires =
                        parseCookieTime(attribute.substringAfter('=').trim())
                    lowered.startsWith("max-age=") -> {
                        val secs = attribute.substringAfter('=').trim().toLongOrNull()
                        if (secs != null) cookie.expires = System.currentTimeMillis() / 1000.0 + secs
                    }
                }
            }
            lock.withLock {
                cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain }
                cookies.add(cookie)
            }
        }
    }

    fun headerFor(url: String, now: Double? = null): String {
        val nowSec = now ?: (System.currentTimeMillis() / 1000.0)
        val parsed = URI(url)
        val host = parsed.host ?: ""
        val path = parsed.path?.ifEmpty { "/" } ?: "/"
        val matching = lock.withLock {
            cookies.filter { it.matches(host, path, nowSec) }.toMutableList()
        }
        matching.sortByDescending { it.path.length }
        return matching.joinToString("; ") { "${it.name}=${it.value}" }
    }

    fun toList(): List<Map<String, Any?>> = lock.withLock {
        cookies.map { mapOf("name" to it.name, "value" to it.value, "domain" to it.domain, "path" to it.path, "expires" to it.expires) }
    }

    companion object {
        fun fromList(items: List<*>?): CookieJar {
            val jar = CookieJar()
            for (item in items.orEmpty()) {
                val m = item as? Map<*, *> ?: continue
                jar.cookies.add(Cookie(
                    name = m["name"] as String,
                    value = m["value"] as String,
                    domain = m["domain"] as? String ?: "",
                    path = m["path"] as? String ?: "/",
                    expires = (m["expires"] as? Number)?.toDouble(),
                ))
            }
            return jar
        }
    }
}

fun parseCookieTime(value: String): Double? {
    val fmts = listOf(
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "EEE, dd-MMM-yy HH:mm:ss zzz",
        "EEEE, dd-MMM-yy HH:mm:ss zzz",
    )
    for (pattern in fmts) {
        try {
            val fmt = SimpleDateFormat(pattern, Locale.US)
            fmt.isLenient = false
            return fmt.parse(value)?.time?.let { it / 1000.0 }
        } catch (e: Exception) {
            continue
        }
    }
    return null
}

data class StoreSession(
    val guid: String,
    val userAgent: String,
    val machineId: String,
    val storefront: String,
    val cookies: CookieJar,
    val account: Map<String, Any?> = emptyMap(),
) {
    val dsid: String get() = account["dsPersonId"]?.toString() ?: ""
    val passwordToken: String get() = account["passwordToken"]?.toString() ?: ""

    fun toDict(): Map<String, Any?> = mapOf(
        "guid" to guid, "user_agent" to userAgent, "machine_id" to machineId,
        "storefront" to storefront, "cookies" to cookies.toList(), "account" to account,
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromDict(data: Map<String, Any?>): StoreSession = StoreSession(
            guid = data["guid"] as String,
            userAgent = Identity.normalizeAndroidUserAgent(
                (data["user_agent"] as? String)?.takeIf { it.isNotEmpty() } ?: StoreClient.DEFAULT_AGENT),
            machineId = data["machine_id"] as? String ?: "",
            storefront = data["storefront"] as? String ?: StoreClient.DEFAULT_STOREFRONT,
            cookies = CookieJar.fromList(data["cookies"] as? List<*>),
            account = data["account"] as? Map<String, Any?> ?: emptyMap(),
        )
    }
}

object StoreBody {
    fun decode(body: ByteArray): Any? {
        val text = body.dropWhile { it == ' '.code.toByte() || it == '\n'.code.toByte() ||
            it == '\r'.code.toByte() || it == '\t'.code.toByte() }.toByteArray()
        if (text.isEmpty()) throw StoreError("empty store response")
        return when (text[0].toInt() and 0xFF) {
            '{'.code, '['.code -> JsonLite.parse(text.decodeToString())
            '<'.code -> Plist.parse(body)
            else -> throw StoreError("unrecognised store response format")
        }
    }
}

fun storefrontFromBag(bag: Map<*, *>): String {
    if (!bag.containsKey("storeFrontId")) return StoreClient.DEFAULT_STOREFRONT
    return bag["storeFrontId"].toString() + (bag["storefront-header-suffix"]?.toString() ?: "")
}

fun describeProfileKind(profile: DeviceProfile?): String {
    val state = profile?.state ?: return "unknown profile (missing state)"
    return when {
        state.profile == AdiState.PROFILE_STORE -> "store"
        state.profile == AdiState.PROFILE_GRANDSLAM -> "GSA (secondary=${state.secondary.size}B)"
        else -> "unknown profile (0x${state.profile.toLong().toString(16).uppercase().padStart(16, '0')})"
    }
}

fun validateStoreProfile(profile: DeviceProfile?) {
    if (profile == null || profile.state.profile != AdiState.PROFILE_STORE) {
        throw StoreError(
            "Store login requires a store device profile, got ${describeProfileKind(profile)}. " +
                "Next: provision or select a store profile via --store-state <dir>.")
    }
}

class StoreClient(
    val http: HiroHttp,
    guidIn: String? = null,
    machineIdHeaderIn: String? = null,
    otpHeaderIn: (() -> String)? = null,
    sapIn: SapSetupSession? = null,
    val clock: (() -> Double)? = null,
    userAgentIn: String? = null,
    val protocol: String = "android_amp",
    val bagUrl: String = STORE_BAG_URL,
    profileIn: DeviceProfile? = null,
    provisionerIn: ((spim: ByteArray, result: Map<*, *>, response: HiroHttpResponse) -> DeviceProfile)? = null,
) {
    var profile: DeviceProfile? = null
    var provisioner: ((spim: ByteArray, result: Map<*, *>, response: HiroHttpResponse) -> DeviceProfile)? = provisionerIn
    var guid: String
    var machineIdHeader: String
    var otpHeader: () -> String
    var sap: SapSetupSession? = sapIn
    var userAgent: String
    var bag: Map<*, *>? = null
    var storefront: String = DEFAULT_STOREFRONT

    init {
        if (profileIn != null) {
            validateStoreProfile(profileIn)
            profile = profileIn
            guid = guidIn ?: profileIn.storeId
            machineIdHeader = machineIdHeaderIn ?: profileIn.machineIdHeader()
            otpHeader = otpHeaderIn ?: { profileIn.otpHeader(clock?.invoke()) }
        } else {
            if (guidIn == null || machineIdHeaderIn == null || otpHeaderIn == null) {
                throw IllegalArgumentException(
                    "StoreClient requires profile or guid, machine_id_header, and otp_header")
            }
            guid = guidIn
            machineIdHeader = machineIdHeaderIn
            otpHeader = otpHeaderIn
        }
        userAgent = if ((userAgentIn == null || userAgentIn == DEFAULT_AGENT) && profileIn != null) {
            profileIn.userAgent()
        } else {
            userAgentIn ?: DEFAULT_AGENT
        }
    }

    fun bagRequestUrl(): String {
        if (protocol == "windows" || bagUrl.contains("format=json")) return bagUrl
        val storefrontValue = profile?.storefront ?: storefront
        val locale = storefrontRegion(storefrontValue).first
        val separator = if (bagUrl.contains("?")) "&" else "?"
        return bagUrl + separator + "format=json&locale=" + locale.replace('_', '-')
    }

    fun loadBag(extraHeaders: Map<String, String>? = null): Map<*, *> {
        bag?.let { return it }
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = userAgent
        if (extraHeaders != null) headers.putAll(extraHeaders)
        val response = http.execute(bagRequestUrl(), ByteArray(0), headers, "GET")
        if (response.status != 200) throw StoreError("bag request failed (HTTP ${response.status})")
        val decoded = StoreBody.decode(response.body)
        if (decoded !is Map<*, *>) throw StoreError("bag is not a dictionary")
        var resultMap: Map<*, *> = decoded
        (resultMap["urlBag"] as? Map<*, *>)?.let { resultMap = it }
        bag = resultMap
        storefront = storefrontFromBag(resultMap)
        return resultMap
    }

    fun baseHeaders(): LinkedHashMap<String, String> {
        val locale = if (protocol == "windows") "en_US" else storefrontRegion(storefront).first
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = userAgent
        headers["Content-Type"] = "application/x-apple-plist"
        headers["Accept-Language"] = locale.replace('_', '-')
        headers["X-Apple-Store-Front"] = storefront
        if (machineIdHeader.isNotEmpty()) headers["X-Apple-AMD-M"] = machineIdHeader
        val amd = otpHeader()
        if (amd.isNotEmpty()) headers["X-Apple-AMD"] = amd
        return headers
    }

    private fun adoptProfile(newProfile: DeviceProfile) {
        profile = newProfile
        if (newProfile.guid.isNotEmpty()) guid = newProfile.guid
        machineIdHeader = newProfile.machineIdHeader()
        otpHeader = { newProfile.otpHeader(clock?.invoke()) }
        val agent = newProfile.userAgent()
        if (agent.isNotEmpty()) userAgent = agent
    }

    fun login(
        email: String,
        password: String,
        twoFactor: (() -> String)? = null,
        guidOverride: String? = null,
        platform: String? = null,
    ): StoreSession {
        if (email.isEmpty() || password.isEmpty()) {
            throw StoreError("store login requires account name and password")
        }
        val bagMap = loadBag()
        var url = bagMap["authenticateAccount"] as? String
        if (url == null || !url.startsWith("https://")) {
            throw StoreError("bag has no usable authenticateAccount URL")
        }
        val isAndroid = platform == "android" || (platform == null && protocol == "android_amp")
        val jar = CookieJar()
        var code = ""
        var retried = false
        var storefrontSwitched = false
        var redirects = 0
        var provisioned = profile != null && machineIdHeader.isNotEmpty()
        var effectiveGuidOverride = guidOverride
        while (true) {
            val profileGuid = profile?.guid ?: ""
            val effectiveGuid = effectiveGuidOverride
                ?: if (isAndroid && profileGuid.isNotEmpty()) profileGuid else guid
            val attempt = if (code.isEmpty() && !retried) "1" else "2"
            val payload = mapOf(
                "attempt" to attempt,
                "appleId" to email,
                "password" to password + code,
                "rmp" to "0",
                "createSession" to "true",
                "why" to "signIn",
                "guid" to effectiveGuid,
            )
            val body = Plist.writeXml(payload)
            val headers = baseHeaders()
            val cookieHeader = jar.headerFor(url!!)
            if (cookieHeader.isNotEmpty()) headers["Cookie"] = cookieHeader
            val sapSession = sap ?: throw StoreError("store login requires a SAP session")
            headers["X-Apple-ActionSignature"] =
                java.util.Base64.getEncoder().encodeToString(sapSession.sign(body))
            val response = http.execute(url!!, body, headers, "POST")
            jar.updateFromHeaders(url!!, responseHeaders(response))
            if (response.status == 302 || response.status == 307) {
                val location = headerValue(responseHeaders(response), "location")
                redirects++
                if (location.isEmpty() || redirects > 3) {
                    throw StoreError("invalid store authentication redirect")
                }
                url = if (location.startsWith("/")) {
                    val parsed = URI(url!!)
                    "${parsed.scheme}://${parsed.authority}$location"
                } else location
                continue
            }
            if (response.status != 200) throw StoreError("store authentication HTTP ${response.status}")
            val decoded = StoreBody.decode(response.body)
            if (decoded !is Map<*, *>) throw StoreError("store authentication response is not a dictionary")
            @Suppress("UNCHECKED_CAST")
            val result = decoded as Map<String, Any?>
            val responseHeaders = responseHeaders(response)
            if (!provisioned && provisioner != null && isSpChallenge(result, responseHeaders)) {
                val blob = headerValue(responseHeaders, AMD_DATA_HEADER).trim()
                if (blob.isEmpty()) throw StoreError("AMD provisioning challenge carried no amd-data header")
                val padded = blob + "==".take((-blob.length) % 4)
                val spimBytes = java.util.Base64.getDecoder().decode(padded)
                val newProfile = provisioner!!.invoke(spimBytes, result, response)
                adoptProfile(newProfile)
                if (newProfile.guid.isNotEmpty()) effectiveGuidOverride = newProfile.guid
                provisioned = true
                continue
            }
            @Suppress("UNCHECKED_CAST")
            val action = (result["action"] as? Map<String, Any?>) ?: emptyMap()
            val accepted = result["m-allowed"] == true &&
                (action["kind"] == "SetUserAndReset" || action.isEmpty())
            if (accepted && result.containsKey("dsPersonId") && result.containsKey("passwordToken")) {
                val bodyCookies = result["cookies"] as? Map<*, *>
                if (bodyCookies != null) {
                    for ((cname, cdata) in bodyCookies) {
                        if (cdata !is Map<*, *>) continue
                        val cvalue = cdata["value"] as? String ?: continue
                        if (cvalue.isEmpty()) continue
                        val cdomain = (cdata["domain"] as? String)
                            ?: URI(url!!).host ?: ""
                        val cpath = cdata["path"] as? String ?: "/"
                        val expires = parseCookieTime(cdata["expires"] as? String ?: "")
                        jar.cookies.removeAll { it.name == cname.toString() && it.domain == cdomain }
                        jar.cookies.add(Cookie(cname.toString(), cvalue, cdomain, cpath, expires))
                    }
                }
                var responseStorefront = headerValue(responseHeaders, "x-set-apple-store-front")
                if (responseStorefront.isEmpty()) {
                    responseStorefront = headerValue(responseHeaders, "x-apple-store-front")
                        .ifEmpty { storefront }
                }
                return StoreSession(
                    guid = effectiveGuid, userAgent = userAgent, machineId = machineIdHeader,
                    storefront = responseStorefront, cookies = jar, account = result)
            }
            val failure = result["failureType"]?.toString() ?: ""
            val errorCode = result["errorCode"]?.toString() ?: ""
            val nextStorefront = headerValue(responseHeaders, "x-set-apple-store-front").trim()
            if (!storefrontSwitched && action["kind"] == "SetUserAndReset" &&
                failure.isEmpty() && errorCode.isEmpty() &&
                nextStorefront.isNotEmpty() && nextStorefront != storefront) {
                storefront = nextStorefront
                storefrontSwitched = true
                code = ""
                continue
            }
            if (isNative2faChallenge(result)) {
                if (code.isNotEmpty()) {
                    val hint = ErrorHints.serviceErrorHint("-22947")
                    throw StoreError("store login verification code rejected (attempt=2, errorCode=-22947)" +
                        if (hint.isNotEmpty()) " — $hint" else "")
                }
                if (twoFactor == null) {
                    val hint = ErrorHints.serviceErrorHint("-22947")
                    throw StoreError("store login requires a fresh verification code (errorCode=-22947)" +
                        if (hint.isNotEmpty()) " — $hint" else "")
                }
                code = cleanCode(twoFactor.invoke())
                continue
            }
            if (failure == "-5000" && !retried && code.isEmpty()) {
                retried = true
                continue
            }
            throw StoreError(formatStoreRejection(result))
        }
    }

    fun request(
        session: StoreSession,
        urlIn: String,
        body: ByteArray = ByteArray(0),
        method: String = "GET",
        headers: Map<String, String>? = null,
        signData: ByteArray? = null,
        sign: Boolean = true,
    ): HiroHttpResponse {
        var url = urlIn
        if (!url.contains("://")) {
            val bagMap = loadBag()
            val target = bagMap[url] as? String
                ?: throw StoreError("unknown store bag endpoint: $url")
            url = target
        }
        val signature = if (sign && sap != null) {
            java.util.Base64.getEncoder().encodeToString(sap!!.sign(signData ?: body))
        } else null
        val extra = LinkedHashMap(headers ?: emptyMap())
        val hasExplicitCt = extra.keys.any { it.equals("content-type", ignoreCase = true) }
        for (name in listOf("x-token", "x-dsid", "cookie", "x-apple-actionsignature", "x-apple-amd", "x-apple-amd-m")) {
            val toRemove = extra.keys.filter { it.equals(name, ignoreCase = true) }
            for (k in toRemove) extra.remove(k)
        }
        val final = baseHeaders()
        if (method.equals("GET", ignoreCase = true) && !hasExplicitCt) final.remove("Content-Type")
        final.putAll(extra)
        final["X-Dsid"] = session.dsid
        final["X-Token"] = session.passwordToken
        final["X-Apple-Store-Front"] = session.storefront
        val cookieHeader = session.cookies.headerFor(url)
        if (cookieHeader.isNotEmpty()) final["Cookie"] = cookieHeader
        if (signature != null) final["X-Apple-ActionSignature"] = signature
        val response = http.execute(url, body, final, method)
        session.cookies.updateFromHeaders(url, responseHeaders(response))
        return response
    }

    companion object {
        const val STORE_BAG_URL = "https://init.itunes.apple.com/bag.xml?ix=6"
        const val DEFAULT_STOREFRONT = "143441"
        const val AMD_DATA_HEADER = "X-Apple-AMD-Data"
        const val AMD_ACTION_HEADER = "X-Apple-AMD-Action"
        const val DEFAULT_AGENT = "Music/6.0 Android/14 model/Pixel 8 build/1447 (dt:66)"
    }
}

fun responseHeaders(response: HiroHttpResponse): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    out.addAll(response.headers.entries.map { it.key to it.value })
    for (cookie in response.setCookies) out.add("Set-Cookie" to cookie)
    return out
}

fun headerValue(headers: List<Pair<String, String>>, name: String): String =
    headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second ?: ""

fun isSpChallenge(result: Map<*, *>, headers: List<Pair<String, String>>): Boolean {
    val message = result["customerMessage"] as? String
    if (message != null && message.startsWith("AMD-Action::SP")) return true
    return headerValue(headers, StoreClient.AMD_ACTION_HEADER).trim().uppercase() == "SP"
}

fun isNative2faChallenge(result: Map<*, *>): Boolean {
    val errorCode = result["errorCode"]?.toString() ?: ""
    val failure = result["failureType"]?.toString() ?: ""
    if (errorCode == "-22947") return true
    return failure.isEmpty() && result["customerMessage"] == "MZFinance.BadLogin.Configurator_message"
}

fun formatStoreRejection(result: Map<*, *>): String {
    val action = result["action"] as? Map<*, *> ?: emptyMap<String, Any>()
    val failure = result["failureType"]?.toString() ?: ""
    val errorCode = result["errorCode"]?.toString() ?: ""
    val status = result["status"]
    val parts = mutableListOf("failure ${failure.ifEmpty { "unknown" }}")
    if (errorCode.isNotEmpty()) parts.add("errorCode $errorCode")
    parts.add("customer ${result["customerMessage"] ?: "-"}")
    parts.add("action ${action["kind"] ?: "-"}")
    if (result["m-allowed"] == false) {
        parts.add("m-allowed false")
    } else if (action["kind"] == "SetUserAndReset") {
        val missing = listOf("m-allowed", "dsPersonId", "passwordToken").filter { result[it] == null }
        if (missing.isNotEmpty()) parts.add("missing ${missing.joinToString("/")}")
    }
    if (status != null && status.toString() !in listOf("", "0")) parts.add("status $status")
    val dialog = result["dialog"]
    if (dialog is Map<*, *>) {
        val kind = dialog["kind"] ?: dialog["type"]
        if (kind != null) parts.add("dialog $kind")
        for (key in listOf("message", "explanation", "title")) {
            val text = dialog[key] as? String
            if (!text.isNullOrBlank()) {
                parts.add("$key '${text.trim().take(200)}'")
                break
            }
        }
    } else if (dialog is String && dialog.isNotBlank()) {
        parts.add("dialog '${dialog.trim().take(200)}'")
    }
    val hint = ErrorHints.serviceErrorHint(errorCode, failure, status)
    val base = "store authentication rejected (${parts.joinToString(", ")})"
    return if (hint.isNotEmpty()) "$base — $hint" else base
}

fun cleanCode(value: String): String {
    val code = value.split(Regex("\\s+")).joinToString("")
    if (code.length != 6 || !code.all { it.isDigit() }) {
        throw StoreError("the verification code must contain six digits")
    }
    return code
}
