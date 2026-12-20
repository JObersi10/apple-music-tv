package com.applemusicktv.hiro

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlistTest {
    private fun parse(xml: String): Any? = Plist.parse(xml.toByteArray(Charsets.UTF_8))

    @Test
    fun selfClosingBooleans() {
        // Regression: readTag swallowed '/' into the name -> "unsupported plist element <false/>"
        // (hit live in the native-login bag parse).
        val v = parse("""<plist version="1.0"><dict><key>a</key><false/><key>b</key><true/></dict></plist>""")
        assertEquals(mapOf("a" to false, "b" to true), v)
    }

    @Test
    fun selfClosingWithSpace() {
        val v = parse("""<plist version="1.0"><array><false /><string /></array></plist>""")
        assertEquals(listOf(false, ""), v)
    }

    @Test
    fun selfClosingScalarsAndContainers() {
        val v = parse(
            """<plist version="1.0"><dict>""" +
                """<key>s</key><string/><key>i</key><integer/>""" +
                """<key>d</key><data/><key>arr</key><array/>""" +
                """<key>dict</key><dict/></dict></plist>""")
        @Suppress("UNCHECKED_CAST")
        val m = v as Map<String, Any?>
        assertEquals("", m["s"])
        assertEquals(0L, m["i"])
        assertArrayEquals(ByteArray(0), m["d"] as ByteArray)
        assertEquals(emptyList<Any?>(), m["arr"])
        assertEquals(emptyMap<String, Any?>(), m["dict"])
    }

    @Test
    fun bagLikeDocument() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0"><dict>
            <key>sign-sap-setup</key><string>https://example.invalid/setup</string>
            <key>some-flag</key><false/>
            <key>count</key><integer>42</integer>
            </dict></plist>"""
        @Suppress("UNCHECKED_CAST")
        val m = parse(xml) as Map<String, Any?>
        assertEquals("https://example.invalid/setup", m["sign-sap-setup"])
        assertEquals(false, m["some-flag"])
        assertEquals(42L, m["count"])
        assertTrue(m["sign-sap-setup"] is String)
    }

    @Test
    fun roundTripBooleans() {
        val xml = Plist.writeXml(mapOf("a" to false, "b" to true)).decodeToString()
        assertTrue(xml.contains("<false/>"))
        assertEquals(mapOf("a" to false, "b" to true), parse(xml))
    }
}
