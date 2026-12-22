package com.applemusicktv.data

import com.applemusicktv.hiro.HiroHttp
import com.applemusicktv.hiro.HiroHttpResponse
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OkHttp-backed HiroHttp for the native (Kotlin) Hiro acquire/login path.
 * Blocking calls — use from IO coroutines.
 *
 * Deliberately builds its OWN client: the shared singleton from NetworkModule carries a
 * host-rewriting interceptor that points every request at the PC proxy server (plus a MUT
 * header injector). Native login/acquire talks straight to Apple (itunes/apple.com) and
 * must NEVER go through the proxy — with the PC off, the rewritten calls all fail to connect.
 */
@Singleton
class OkHttpHiroHttp @Inject constructor() : HiroHttp {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    override fun execute(
        url: String,
        body: ByteArray,
        headers: Map<String, String>,
        method: String,
    ): HiroHttpResponse {
        val builder = Request.Builder().url(url)
        // Content-Type is carried by the RequestBody, exactly once. Callers (ports of the
        // Python httpx calls) set it explicitly where Apple requires a specific media type
        // (e.g. SAP setup / store auth: application/x-apple-plist) and set none where httpx
        // sent none. Hardcoding octet-stream here fought the header and earned HTTP 415s.
        val contentType = headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value?.toMediaTypeOrNull()
        for ((name, value) in headers) {
            if (!name.equals("Content-Type", ignoreCase = true)) builder.header(name, value)
        }
        val requestBody = if (method.equals("POST", ignoreCase = true)) {
            body.toRequestBody(contentType)
        } else null
        builder.method(method.uppercase(), requestBody)
        client.newCall(builder.build()).execute().use { response ->
            val responseBody = response.body?.bytes() ?: ByteArray(0)
            val responseHeaders = LinkedHashMap<String, String>()
            for ((name, value) in response.headers) {
                if (!name.equals("Set-Cookie", ignoreCase = true)) responseHeaders[name] = value
            }
            return HiroHttpResponse(
                status = response.code,
                body = responseBody,
                headers = responseHeaders,
                setCookies = response.headers("Set-Cookie"),
            )
        }
    }
}
