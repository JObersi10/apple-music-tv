package com.applemusicktv.hiro

import org.json.JSONObject

/**
 * AMP token exchange — port of live.py `exchange_api_token` / `exchange_media_user_token` /
 * `acquire_amp_tokens`. Turns a native store session into the media-user-token (MUT) the
 * amp-api catalog/library calls need, so a native-only sign-in is fully standalone.
 * Tokens are never logged (callers may log lengths only).
 */
object AmpTokens {
    const val CLIENT_ID = "musicAndroid"
    const val BUNDLE_ID = "com.apple.android.music"
    const val BUNDLE_VERSION = "Music/6.0 Android/14 model/Pixel 8 build/1447 (dt:66)"
    const val SF_API_TOKEN_BASE_URL = "https://sf-api-token-service.itunes.apple.com/apiToken"
    val AMP_TOKEN_URL: String = Subplayback.PLAY_HOST + "/WebObjects/MZPlay.woa/wa/createMusicToken"

    private val DEFAULT_SIGNED_HEADERS = listOf(
        "x-apple-store-front", "x-apple-client-application", "x-request-timestamp", "x-apple-amd-m", "x-dsid",
    )
    private val DEFAULT_SIGNED_FIELDS = listOf("clientId")

    data class Tokens(val apiToken: String, val mediaUserToken: String)

    fun acquireAmpTokens(
        client: StoreClient,
        session: StoreSession,
        log: (String) -> Unit = {},
    ): Tokens {
        val bag = runCatching { client.loadBag() }.getOrNull()
        val apiToken = exchangeApiToken(client, session, bag, log)
        val mut = exchangeMediaUserToken(client, session, apiToken, bag)
        log("amp tokens acquired (mut len=${mut.length})")
        return Tokens(apiToken, mut)
    }

    fun exchangeApiToken(
        client: StoreClient,
        session: StoreSession,
        bag: Map<*, *>?,
        log: (String) -> Unit = {},
    ): String {
        val base = (bag?.get("sf-api-token-service-url") as? String)?.takeIf { it.isNotEmpty() }
            ?: SF_API_TOKEN_BASE_URL
        val url = "$base?clientId=$CLIENT_ID&version=1"
        val signHeaders = linkedMapOf<String, String>()
        signHeaders["X-Apple-Store-Front"] = session.storefront
        if (client.machineIdHeader.isNotEmpty()) signHeaders["X-Apple-AMD-M"] = client.machineIdHeader
        signHeaders["X-Dsid"] = session.dsid
        val signData = buildSignedActionsPayload(bag, url, signHeaders)
        val response = client.request(
            session, url, ByteArray(0), "GET",
            mapOf("Accept" to "*/*"), signData = signData, sign = true,
        )
        if (response.status != 200) throw LiveAcquire.FpsError("apiToken HTTP ${response.status}")
        val document = decodeAmpReply(response)
        val token = document["token"] as? String
        if (token.isNullOrEmpty()) throw LiveAcquire.FpsError("apiToken returned no token")
        log("apiToken acquired (len=${token.length})")
        return token
    }

    fun exchangeMediaUserToken(
        client: StoreClient,
        session: StoreSession,
        assertion: String,
        bag: Map<*, *>?,
    ): String {
        val url = (bag?.get("createMusicToken") as? String)?.takeIf { it.isNotEmpty() } ?: AMP_TOKEN_URL
        val body = JSONObject()
            .put("guid", session.guid)
            .put("assertion", assertion)
            .put("tcc-acceptance-date", System.currentTimeMillis().toString())
            .toString().toByteArray(Charsets.UTF_8)
        val headers = mapOf(
            "Content-Type" to "application/json; charset=UTF-8",
            "X-Apple-Requesting-Bundle-Id" to BUNDLE_ID,
            "X-Apple-Requesting-Bundle-Version" to BUNDLE_VERSION,
            "Accept" to "application/json",
        )
        val response = client.request(session, url, body, "POST", headers, sign = false)
        if (response.status != 200) throw LiveAcquire.FpsError("createAmpToken HTTP ${response.status}")
        return mediaToken(decodeAmpReply(response))
    }

    /** JSON on success, plist on refusal (live.py decode_amp_reply). */
    fun decodeAmpReply(response: HiroHttpResponse): Map<*, *> {
        val decoded = try {
            StoreBody.decode(response.body)
        } catch (e: Exception) {
            throw LiveAcquire.FpsError("createAmpToken returned an unreadable body")
        }
        return decoded as? Map<*, *> ?: throw LiveAcquire.FpsError("createAmpToken returned an unexpected document")
    }

    fun mediaToken(document: Map<*, *>): String {
        (document["token"] as? String)?.takeIf { it.isNotEmpty() }?.let { return it }
        for ((k, v) in document) if (k is String && k.endsWith("_token") && v is String && v.isNotEmpty()) return v
        val failure = document["failureType"]?.toString() ?: "-"
        val customer = document["customerMessage"]?.toString() ?: "-"
        throw LiveAcquire.FpsError("createAmpToken refused (failure=$failure, message=$customer)")
    }

    /** SAP signed-actions payload: spec'd header values + query fields, concatenated (live.py). */
    fun buildSignedActionsPayload(bag: Map<*, *>?, url: String, headers: Map<String, String>): ByteArray {
        val (specHeaders, specFields) = signedActionsSpec(bag, url)
        val lower = headers.entries.associate { it.key.lowercase() to it.value }
        val query = url.substringAfter("?", "").split("&")
            .filter { it.contains("=") }
            .associate {
                it.substringBefore("=") to java.net.URLDecoder.decode(it.substringAfter("="), "UTF-8")
            }
        val parts = mutableListOf<String>()
        for (h in specHeaders) lower[h.lowercase()]?.let { parts.add(it.trim()) }
        for (f in specFields) query[f]?.let { parts.add(it) }
        return parts.joinToString("").toByteArray(Charsets.UTF_8)
    }

    private fun signedActionsSpec(bag: Map<*, *>?, url: String): Pair<List<String>, List<String>> {
        val last = url.substringBefore("?").trimEnd('/').substringAfterLast("/").ifEmpty { "apiToken" }
        val section = (((bag?.get("signed-actions") as? Map<*, *>)?.get("apiToken") as? Map<*, *>)
            ?.get(last)) as? Map<*, *>
        val hdrs = (section?.get("headers") as? List<*>)?.map { it.toString() }
        val flds = (section?.get("fields") as? List<*>)?.map { it.toString() }
        return (hdrs ?: DEFAULT_SIGNED_HEADERS) to (flds ?: DEFAULT_SIGNED_FIELDS)
    }
}
