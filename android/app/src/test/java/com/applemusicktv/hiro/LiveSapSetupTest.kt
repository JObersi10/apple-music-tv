package com.applemusicktv.hiro

import com.applemusicktv.data.OkHttpHiroHttp
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt-in LIVE test (AMTV_LIVE_SAP=1): runs the real SAP setup exchange against Apple's
 * bag endpoints through the production OkHttp transport, no account credentials involved.
 * Guards the HTTP 415 regression (POST body Content-Type must be the caller's, once).
 */
class LiveSapSetupTest {
    @Test
    fun sapSetupAgainstRealBag() {
        assumeTrue(System.getenv("AMTV_LIVE_SAP") == "1")
        val http = OkHttpHiroHttp()
        val ua = mapOf("User-Agent" to "Music/6.0 Android/14 model/Pixel 8 build/1447 (dt:66)")
        val bagResp = http.execute(
            "https://init.itunes.apple.com/bag.xml?ix=6&format=json&locale=en-US",
            ByteArray(0), ua, "GET")
        check(bagResp.status == 200) { "bag HTTP ${bagResp.status}" }
        @Suppress("UNCHECKED_CAST")
        var bag = SapDriver.asDocument(SapDriver.decodeBody(bagResp.body))
        (bag["urlBag"] as? Map<*, *>)?.let { bag = it }
        val session = SapDriver.openSapSession(http, bag, ua, platform = "android")
        check(session.ready()) { "SAP session not ready" }
    }

    @Test
    fun realXmlBagParses() {
        // Regression for "unsupported plist element <false/>" seen on the TV during native
        // login: Apple's XML bag really contains self-closing boolean elements.
        assumeTrue(System.getenv("AMTV_LIVE_SAP") == "1")
        val http = OkHttpHiroHttp()
        val ua = mapOf("User-Agent" to "Music/6.0 Android/14 model/Pixel 8 build/1447 (dt:66)")
        val resp = http.execute(
            "https://init.itunes.apple.com/bag.xml?ix=6", ByteArray(0), ua, "GET")
        check(resp.status == 200) { "xml bag HTTP ${resp.status}" }
        val parsed = Plist.parse(resp.body)
        @Suppress("UNCHECKED_CAST")
        var doc = parsed as? Map<String, Any?>
            ?: throw AssertionError("xml bag did not parse to a dict: ${parsed?.javaClass?.name}")
        (doc["urlBag"] as? Map<*, *>)?.let {
            @Suppress("UNCHECKED_CAST")
            doc = it as Map<String, Any?>
        }
        check(doc.containsKey("sign-sap-setup")) {
            "xml bag parsed but has no sign-sap-setup key (keys=${doc.keys.take(8)}…)"
        }
    }
}
