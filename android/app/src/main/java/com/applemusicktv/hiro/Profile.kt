package com.applemusicktv.hiro

import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

fun storefrontCountry(storefront: String?, fallback: String = "us"): String {
    if (storefront.isNullOrEmpty()) return fallback
    val raw = storefront.trim()
    if (raw.isEmpty()) return fallback
    if (raw.length == 2 && raw.all { it.isLetter() }) return raw.lowercase()
    val head = raw.substringBefore('-').substringBefore(',').trim()
    ProfileTables.COUNTRY_CODES[head]?.let { return it }
    if (head.length == 2 && head.all { it.isLetter() }) return head.lowercase()
    return fallback
}

fun storefrontRegion(storefront: String?, fallback: String = "us"): Pair<String, String> {
    val country = storefrontCountry(storefront, fallback)
    return ProfileTables.REGIONS[country] ?: ProfileTables.REGIONS.getValue("us")
}

fun hardwareHash(androidId: String): ByteArray =
    MessageDigest.getInstance("SHA-1").digest(("hiro:hardware:v1:$androidId").toByteArray(Charsets.UTF_8))

object Profile {
    const val GSA_LOOKUP = "https://gsa.apple.com/grandslam/GsService2/lookup"
    const val STORE_BAG_URL = "https://init.itunes.apple.com/bag.xml?ix=6"
    const val CONTROL_AGENT = "akd/1.0"
    const val CLIENT_INFO = "<MacBookPro18,3> <macOS;13.1;22C65> <com.apple.AuthKit/1 (com.apple.akd/1.0)>"
    val CLIENT_ENVIRONMENTS = mapOf(
        "mac" to Triple("akd/1.0", CLIENT_INFO, "akd"),
        "iphone" to Triple(
            "akd/1.0",
            "<iPhone15,2> <iPhone OS;17.4;21E219> <com.apple.AuthKit/1 (com.apple.akd/1.0)>",
            "akd",
        ),
        "windows" to Triple(
            "iCloud/7.4",
            "<PC> <Windows;6.2(0,0);9200> <com.apple.AuthKitWin/1 (com.apple.iCloud/1)>",
            "Setup",
        ),
        "android" to Triple(
            "AppleMusic/4.9.6",
            "<Pixel 8> <Android;14;UQ1A.240205.004> <com.apple.AuthKit/1 (com.apple.android.music/4.9.6)>",
            "Music",
        ),
    )

    fun utc(seconds: Double): String {
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("GMT")
        return fmt.format(Date((seconds * 1000).toLong()))
    }

    private fun statusOk(response: Map<*, *>) {
        val status = response["Status"] as? Map<*, *>
        if (status != null) {
            val ec = (status["ec"] as? Number)?.toInt() ?: 0
            if (ec != 0) throw IllegalArgumentException("provisioning step rejected (code $ec)")
        }
    }

    private fun randomEntropy(): ProvisioningMessages.BodyEntropy {
        val r = SecureRandom()
        fun bytes(n: Int) = ByteArray(n).also { r.nextBytes(it) }
        return ProvisioningMessages.BodyEntropy(bytes(32), bytes(20), bytes(20), bytes(12))
    }

    fun provisionStore(
        http: HiroHttp,
        identity: DeviceIdentity,
        now: Double,
        hardware: ByteArray? = null,
        entropy: ProvisioningMessages.BodyEntropy? = null,
        storefront: String = "143441-1,29",
        startUrl: String? = null,
        startHeaders: Map<String, String>? = null,
    ): DeviceProfile {
        val resolvedHardware = hardware ?: hardwareHash(identity.androidId)
        val resolvedEntropy = entropy ?: randomEntropy()
        val storeGuid = Identity.storeGuidFromAndroidId(identity.androidId)
        val deviceId = identity.deviceId.ifEmpty { Identity.deviceIdFromAndroidId(identity.androidId) }
        val storeAgent = Identity.androidUserAgent(identity.androidId)
        val (locale, tzName) = storefrontRegion(storefront)
        val localUserHash = Crypto.bytesToHex(
            MessageDigest.getInstance("SHA-256").digest(deviceId.toByteArray(Charsets.UTF_8)))
        val adiHeaders = mapOf(
            "User-Agent" to storeAgent,
            "Content-Type" to "application/x-apple-plist",
            "Accept-Language" to locale.replace('_', '-'),
        )
        val control = LinkedHashMap(mapOf(
            "User-Agent" to "AppleMusic/6.0",
            "Content-Type" to "application/x-www-form-urlencoded",
            "X-Mme-Device-Id" to deviceId,
            "X-Apple-I-MD-LU" to localUserHash,
            "X-Apple-Client-App-Name" to "Music",
            "X-Apple-I-Client-Time" to utc(now),
            "X-Apple-I-TimeZone" to tzName,
            "X-Apple-Locale" to locale,
            "X-MMe-Client-Info" to Identity.androidClientInfo(identity.androidId),
        ))
        val bagResponse = http.execute(STORE_BAG_URL, ByteArray(0), adiHeaders, "GET")
        if (bagResponse.status != 200) throw IllegalArgumentException("bag request failed (HTTP ${bagResponse.status})")
        var bag = SapDriver.asDocument(SapDriver.decodeBody(bagResponse.body))
        (bag["urlBag"] as? Map<*, *>)?.let { bag = it }
        var effectiveStartUrl = startUrl
        if (effectiveStartUrl == null) {
            val lookupResponse = http.execute(GSA_LOOKUP, ByteArray(0), control, "GET")
            if (lookupResponse.status != 200) throw IllegalArgumentException("GS lookup failed (HTTP ${lookupResponse.status})")
            val urls = SapDriver.asDocument(SapDriver.decodeBody(lookupResponse.body))["urls"] as? Map<*, *>
            effectiveStartUrl = urls?.get("midStartProvisioning") as? String
        }
        if (startHeaders != null) control.putAll(startHeaders)
        var effectiveLu = localUserHash
        for ((k, v) in control) {
            if (k.equals("x-apple-i-md-lu", ignoreCase = true)) effectiveLu = v
        }
        val finishUrl = bag["amd-finish-provisioning"] as? String
        if (effectiveStartUrl.isNullOrEmpty() || finishUrl.isNullOrEmpty()) {
            throw IllegalArgumentException("provisioning endpoints are missing")
        }
        val empty = Plist.writeXml(mapOf("Header" to emptyMap<String, Any>(), "Request" to emptyMap<String, Any>()))
        val startResponse = http.execute(effectiveStartUrl!!, empty, control, "POST")
        if (startResponse.status != 200) throw IllegalArgumentException("start provisioning failed (HTTP ${startResponse.status})")
        val started = (SapDriver.asDocument(SapDriver.decodeBody(startResponse.body))["Response"] as? Map<*, *>)
            ?: emptyMap<String, Any>()
        statusOk(started)
        val spim = SapDriver.bytesField(started, "spim")
        val random64 = ByteArray(64).also { SecureRandom().nextBytes(it) }
        val random16 = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val session = ProvisioningSession.StoreProvisioningSession(
            spim, random64, resolvedHardware, resolvedEntropy, random16, now.toLong())
        return finishStoreSession(
            http, session, finishUrl!!, adiHeaders, storeGuid, identity, storefront, deviceId, effectiveLu, storeAgent)
    }

    private fun finishStoreSession(
        http: HiroHttp,
        session: ProvisioningSession.StoreProvisioningSession,
        finishUrl: String,
        adiHeaders: Map<String, String>,
        storeGuid: String,
        identity: DeviceIdentity,
        storefront: String,
        deviceId: String,
        localUserHash: String = "",
        agent: String = "",
    ): DeviceProfile {
        val finishBody = Plist.writeXml(mapOf(
            "clientData" to java.util.Base64.getEncoder().encodeToString(session.request()),
            "guid" to storeGuid,
        ))
        val finishResponse = http.execute(finishUrl, finishBody, adiHeaders, "POST")
        if (finishResponse.status != 200) throw IllegalArgumentException("finish provisioning failed (HTTP ${finishResponse.status})")
        val finished = SapDriver.asDocument(SapDriver.decodeBody(finishResponse.body))
        val trustKey = SapDriver.bytesField(finished, "transportKey")
        val settingInfo = SapDriver.bytesField(finished, "settingInfo")
        if (trustKey.size != 16) throw IllegalArgumentException("transport key must be 16 bytes")
        val state = session.finish(settingInfo, trustKey)
        return DeviceProfile(
            androidId = identity.androidId, guid = identity.guid, state = state,
            storefront = storefront, storeGuid = storeGuid, deviceId = deviceId,
            localUserHash = localUserHash, agent = agent,
        )
    }

    private fun storeProvisionIdentityValues(identity: DeviceIdentity): Triple<ByteArray, String, String> {
        val androidId = identity.androidId
        val hardware = if (identity.hardwareHash.size == 20) identity.hardwareHash else hardwareHash(androidId)
        val storeGuid = when {
            androidId.isNotEmpty() -> Identity.storeGuidFromAndroidId(androidId)
            identity.guid.length == Identity.STORE_GUID_LEN -> identity.guid.uppercase()
            else -> Crypto.bytesToHex(MessageDigest.getInstance("SHA-1")
                .digest(("hiro:store-guid:v1:" + identity.deviceId.ifEmpty { identity.guid }).toByteArray(Charsets.UTF_8)))
                .substring(0, Identity.STORE_GUID_LEN).uppercase()
        }
        val deviceId = identity.deviceId.ifEmpty {
            if (androidId.isNotEmpty()) Identity.deviceIdFromAndroidId(androidId) else ""
        }
        if (deviceId.isEmpty()) throw IllegalArgumentException("store provisioning needs a device id or android id")
        return Triple(hardware, storeGuid, deviceId)
    }

    fun provisionStoreFromChallenge(
        http: HiroHttp,
        identity: DeviceIdentity,
        spim: ByteArray,
        now: Double,
        storefront: String = "143441-1,29",
        finishUrl: String? = null,
        hardware: ByteArray? = null,
        entropy: ProvisioningMessages.BodyEntropy? = null,
        userAgent: String? = null,
        locale: String? = null,
    ): DeviceProfile {
        val challenge = spim
        val (resolvedHardware0, storeGuid, deviceId) = storeProvisionIdentityValues(identity)
        var resolvedHardware = resolvedHardware0
        if (hardware != null) {
            if (hardware.size != 20) throw IllegalArgumentException("hardware hash must be 20 bytes")
            resolvedHardware = hardware
        }
        val resolvedEntropy = entropy ?: randomEntropy()
        val androidId = identity.androidId
        val agent = userAgent ?: if (androidId.isNotEmpty()) Identity.androidUserAgent(androidId)
            else CLIENT_ENVIRONMENTS.getValue("android").first
        val language = locale ?: storefrontRegion(storefront).first.replace('_', '-')
        val adiHeaders = mapOf(
            "User-Agent" to agent,
            "Content-Type" to "application/x-apple-plist",
            "Accept-Language" to language,
        )
        var effectiveFinishUrl = finishUrl
        if (effectiveFinishUrl == null) {
            val bagResponse = http.execute(STORE_BAG_URL, ByteArray(0), adiHeaders, "GET")
            if (bagResponse.status != 200) throw IllegalArgumentException("bag request failed (HTTP ${bagResponse.status})")
            val bag = SapDriver.asDocument(SapDriver.decodeBody(bagResponse.body))
            effectiveFinishUrl = bag["amd-finish-provisioning"] as? String
        }
        if (effectiveFinishUrl.isNullOrEmpty()) {
            throw IllegalArgumentException("store provisioning endpoint is missing")
        }
        val random64 = ByteArray(64).also { SecureRandom().nextBytes(it) }
        val random16 = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val session = ProvisioningSession.StoreProvisioningSession(
            challenge, random64, resolvedHardware, resolvedEntropy, random16, now.toLong())
        return finishStoreSession(
            http, session, effectiveFinishUrl!!, adiHeaders, storeGuid, identity, storefront, deviceId,
            localUserHash = "", agent = agent)
    }

    fun provisionWindowsDevice(
        http: HiroHttp,
        deviceId: String? = null,
        localUserHash: String? = null,
        hardware: ByteArray? = null,
        machineGuid: String? = null,
        storefront: String = "143441-1,29",
        now: Double? = null,
        startUrl: String? = null,
        finishUrl: String? = null,
        entropy: ProvisioningMessages.BodyEntropy? = null,
        startHeaders: Map<String, String>? = null,
    ): DeviceProfile {
        val nowSec = now ?: (System.currentTimeMillis() / 1000.0)
        val resolvedDeviceId = (deviceId ?: UUID.randomUUID().toString()).uppercase()
        val resolvedLu = (localUserHash ?: Crypto.bytesToHex(ByteArray(32).also { SecureRandom().nextBytes(it) })).uppercase()
        var resolvedHardware = hardware
            ?: MessageDigest.getInstance("SHA-1").digest(("hiro:win-hardware:v1:$resolvedDeviceId").toByteArray(Charsets.UTF_8))
        if (resolvedHardware.size != 20) throw IllegalArgumentException("windows hardware hash must be 20 bytes")
        val resolvedGuid = machineGuid ?: AdiWindows.windowsMachineGuid(resolvedHardware)
        val resolvedEntropy = entropy ?: randomEntropy()
        val (userAgent, clientInfo, appName) = CLIENT_ENVIRONMENTS.getValue("windows")
        val control = LinkedHashMap(mapOf(
            "User-Agent" to userAgent,
            "Content-Type" to "application/x-www-form-urlencoded",
            "X-Mme-Device-Id" to resolvedDeviceId,
            "X-Apple-I-MD-LU" to resolvedLu,
            "X-MMe-Client-Info" to clientInfo,
            "X-Apple-Client-App-Name" to appName,
            "X-Apple-I-Client-Time" to utc(nowSec),
            "X-Apple-I-TimeZone" to "UTC",
            "X-Apple-Locale" to "en_US",
        ))
        if (startHeaders != null) control.putAll(startHeaders)
        var effectiveStart = startUrl
        var effectiveFinish = finishUrl
        if (effectiveStart == null || effectiveFinish == null) {
            val lookupResponse = http.execute(GSA_LOOKUP, ByteArray(0), control, "GET")
            if (lookupResponse.status != 200) throw IllegalArgumentException("GS lookup failed (HTTP ${lookupResponse.status})")
            val urls = SapDriver.asDocument(SapDriver.decodeBody(lookupResponse.body))["urls"] as? Map<*, *>
            effectiveStart = effectiveStart ?: urls?.get("midStartProvisioning") as? String
            effectiveFinish = effectiveFinish ?: urls?.get("midFinishProvisioning") as? String
        }
        if (effectiveStart.isNullOrEmpty() || effectiveFinish.isNullOrEmpty()) {
            throw IllegalArgumentException("windows provisioning endpoints are missing")
        }
        val empty = Plist.writeXml(mapOf("Header" to emptyMap<String, Any>(), "Request" to emptyMap<String, Any>()))
        val startResponse = http.execute(effectiveStart!!, empty, control, "POST")
        if (startResponse.status != 200) throw IllegalArgumentException("windows start provisioning failed (HTTP ${startResponse.status})")
        val started = (SapDriver.asDocument(SapDriver.decodeBody(startResponse.body))["Response"] as? Map<*, *>)
            ?: emptyMap<String, Any>()
        statusOk(started)
        val spim = SapDriver.bytesField(started, "spim")
        val random64 = ByteArray(64).also { SecureRandom().nextBytes(it) }
        val random16 = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val session = ProvisioningSession.GrandSlamProvisioningSession(
            spim, random64, resolvedHardware, resolvedEntropy, random16, nowSec.toLong(),
            platform = ProvisioningSession.PLATFORM_WINDOWS)
        val finishBody = Plist.writeXml(mapOf(
            "Header" to emptyMap<String, Any>(),
            "Request" to mapOf("cpim" to java.util.Base64.getEncoder().encodeToString(session.request())),
        ))
        val finishResponse = http.execute(effectiveFinish!!, finishBody, control, "POST")
        if (finishResponse.status != 200) throw IllegalArgumentException("windows finish provisioning failed (HTTP ${finishResponse.status})")
        val finished = (SapDriver.asDocument(SapDriver.decodeBody(finishResponse.body))["Response"] as? Map<*, *>)
            ?: emptyMap<String, Any>()
        statusOk(finished)
        val trustKey = SapDriver.bytesField(finished, "tk")
        val ptm = SapDriver.bytesField(finished, "ptm")
        if (trustKey.size != 16) throw IllegalArgumentException("trust key must be 16 bytes")
        val routingInfo = finished["X-Apple-I-MD-RINFO"] as? String ?: ""
        if (routingInfo.isEmpty()) {
            throw IllegalArgumentException("windows finish provisioning missing X-Apple-I-MD-RINFO")
        }
        val state = session.finish(ptm, trustKey)
        return DeviceProfile(
            androidId = "", guid = resolvedGuid, state = state, storefront = storefront,
            storeGuid = "", deviceId = resolvedDeviceId, localUserHash = resolvedLu,
            routingInfo = routingInfo, platformName = "windows",
        )
    }
}

data class DeviceProfile(
    val androidId: String,
    val guid: String,
    val state: AdiState.StateBody,
    val storefront: String = "143441-1,29",
    val storeGuid: String = "",
    val deviceId: String = "",
    val localUserHash: String = "",
    val routingInfo: String = "",
    val platformName: String = "store",
    val agent: String = "",
) {
    fun clientEnvironment(): Triple<String, String, String> =
        Profile.CLIENT_ENVIRONMENTS[platformName] ?: Profile.CLIENT_ENVIRONMENTS.getValue("mac")

    fun userAgent(): String {
        val platform = platformName.lowercase()
        if (agent.isNotEmpty()) {
            return if (platform.isEmpty() || platform == "store" || platform == "android") {
                Identity.normalizeAndroidUserAgent(agent)
            } else agent
        }
        if (platform == "store" || platform == "android") return Identity.androidUserAgent(androidId)
        return clientEnvironment().first
    }

    val storeDeviceId: String
        get() {
            if (deviceId.length == 36) return deviceId
            if (androidId.isEmpty()) throw IllegalArgumentException("store requests need a 36-character device id")
            return Identity.deviceIdFromAndroidId(androidId)
        }

    val storeId: String
        get() {
            val value = storeGuid.ifEmpty { if (guid.length == Identity.STORE_GUID_LEN) guid else "" }
            if (value.length == Identity.STORE_GUID_LEN) return value.uppercase()
            if (androidId.isEmpty()) throw IllegalArgumentException("store requests need a 12-character store GUID")
            return Identity.storeGuidFromAndroidId(androidId)
        }

    fun deviceKey(): ByteArray = when {
        state.profile == AdiState.PROFILE_STORE ->
            AdiStore.decodeStoreDeviceKey(AdiStore.decodeStoreSecondary(state.secondary))
        state.secondary.size == 384 -> AdiDevice.decodeAndroidDeviceKey(state.secondary)
        state.secondary.size == 400 -> AdiMac.decodeMacDeviceKey(state.secondary)
        state.secondary.size == 208 -> AdiWindows.decodeWindowsDeviceKey(state.secondary)
        else -> throw IllegalArgumentException(
            "device key decoding is not implemented for a ${state.secondary.size}-byte GSA profile")
    }

    fun machineIdHeader(): String =
        java.util.Base64.getEncoder().encodeToString(state.profileData)

    fun otpHeader(seconds: Double? = null): String {
        val now = seconds ?: (System.currentTimeMillis() / 1000.0)
        val counter = AdiCore.timeCounter(now.toLong())
        val seed = state.seed()
        val key = deviceKey()
        return if (state.profile == AdiState.PROFILE_STORE) {
            AdiCore.otpHeader(AdiArithmetic.generateStoreOtp(seed, counter, key), grandslam = false, platform = 1)
        } else if (state.secondary.size == 400) {
            AdiCore.otpHeader(AdiMac.generateMacOtp(seed, counter, key), grandslam = true, platform = 1)
        } else if (state.secondary.size == 208) {
            AdiCore.otpHeader(AdiWindows.generateWindowsOtp(seed, counter, key), grandslam = true, platform = 2)
        } else {
            val payload = AdiCore.generateAndroidOtp(seed, counter, key)
            val grandslam = state.profile != AdiState.PROFILE_STORE
            val platform = if (state.secondary.size == 384) 4 else 1
            AdiCore.otpHeader(payload, grandslam = grandslam, platform = platform)
        }
    }

    fun anisetteHeaders(seconds: Double? = null): Map<String, String> {
        if (state.profile != AdiState.PROFILE_GRANDSLAM) {
            throw IllegalArgumentException("anisette_headers requires a GrandSlam ADI profile")
        }
        val now = seconds ?: (System.currentTimeMillis() / 1000.0)
        val (userAgent, clientInfo, appName) = clientEnvironment()
        val headers = LinkedHashMap(mapOf(
            "X-Apple-I-MD" to otpHeader(now),
            "X-Apple-I-MD-M" to machineIdHeader(),
            "X-Apple-I-Client-Time" to Profile.utc(now),
            "X-Apple-I-TimeZone" to "UTC",
            "X-Apple-Locale" to "en_US",
            "X-MMe-Client-Info" to clientInfo,
            "X-Apple-Client-App-Name" to appName,
            "User-Agent" to userAgent,
        ))
        if (routingInfo.isNotEmpty()) headers["X-Apple-I-MD-RINFO"] = routingInfo
        if (deviceId.isNotEmpty()) headers["X-Mme-Device-Id"] = deviceId
        if (localUserHash.isNotEmpty()) headers["X-Apple-I-MD-LU"] = localUserHash
        return headers
    }

    fun toDict(): Map<String, Any?> = mapOf(
        "android_id" to androidId,
        "device_id" to deviceId,
        "store_guid" to storeGuid,
        "guid" to guid,
        "storefront" to storefront,
        "local_user_hash" to localUserHash,
        "routing_info" to routingInfo,
        "platform_name" to platformName,
        "user_agent" to agent,
        "state" to state.toDict(),
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromDict(data: Map<String, Any?>): DeviceProfile = DeviceProfile(
            androidId = data["android_id"] as String,
            guid = data["guid"] as String,
            state = AdiState.StateBody.fromDict(data["state"] as Map<String, Any?>),
            storefront = data["storefront"] as? String ?: "143441-1,29",
            storeGuid = data["store_guid"] as? String ?: "",
            deviceId = data["device_id"] as? String ?: "",
            localUserHash = data["local_user_hash"] as? String ?: "",
            routingInfo = data["routing_info"] as? String ?: "",
            platformName = data["platform_name"] as? String ?: "store",
            agent = data["user_agent"] as? String ?: "",
        )
    }
}
