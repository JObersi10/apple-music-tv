package com.applemusicktv.hiro

import java.util.Base64
import java.util.Date

/**
 * Minimal Apple plist codec: XML parse/write + binary (bplist00) parse.
 * Values map to Kotlin: Map<String,Any?> / List<Any?> / String / ByteArray /
 * Long / Double / Boolean / Date.
 */
object Plist {

    fun parse(data: ByteArray): Any? {
        val head = data.copyOf(minOf(8, data.size))
        if (head.size == 8 && String(head, Charsets.US_ASCII) == "bplist00") return parseBinary(data)
        return parseXml(String(data, Charsets.UTF_8))
    }

    fun parseXml(text: String): Any? {
        var pos = 0
        fun skipMisc() {
            while (pos < text.length) {
                when {
                    text.startsWith("<?", pos) -> {
                        val end = text.indexOf("?>", pos); pos = if (end < 0) text.length else end + 2
                    }
                    text.startsWith("<!--", pos) -> {
                        val end = text.indexOf("-->", pos); pos = if (end < 0) text.length else end + 3
                    }
                    text.startsWith("<!", pos) -> {
                        val end = text.indexOf(">", pos); pos = if (end < 0) text.length else end + 1
                    }
                    text[pos].isWhitespace() -> pos++
                    else -> return
                }
            }
        }
        fun readTag(): Pair<String, Boolean> {
            var i = pos + 1
            // Element name ends at whitespace, '/' (self-close), or '>'. Stopping only at
            // '>'/space read "<false/>" as element "false/" -> "unsupported plist element".
            while (i < text.length && !text[i].isWhitespace() && text[i] != '>' && text[i] != '/') i++
            val name = text.substring(pos + 1, i)
            var selfClose = false
            while (i < text.length && text[i] != '>') {
                if (text[i] == '/') {
                    var j = i + 1
                    while (j < text.length && text[j].isWhitespace()) j++
                    if (j < text.length && text[j] == '>') selfClose = true
                }
                i++
            }
            pos = i + 1
            return name to selfClose
        }
        fun readTextUntilClose(): String {
            val end = text.indexOf('<', pos)
            val raw = if (end < 0) text.substring(pos) else text.substring(pos, end)
            pos = if (end < 0) text.length else end
            val closeEnd = text.indexOf('>', pos)
            pos = if (closeEnd < 0) text.length else closeEnd + 1
            return unescapeXml(raw)
        }
        fun parseValue(): Any? {
            skipMisc()
            require(pos < text.length && text[pos] == '<') { "expected plist element at $pos" }
            val (name, selfClose) = readTag()
            return when (name) {
                "plist" -> parseValue()
                "dict" -> {
                    val map = LinkedHashMap<String, Any?>()
                    if (!selfClose) {
                        while (true) {
                            skipMisc()
                            if (text.startsWith("</", pos)) { readTag(); break }
                            val (kname, kself) = readTag()
                            require(kname == "key") { "expected <key>, got <$kname>" }
                            val key = if (kself) "" else readTextUntilClose()
                            map[key] = parseValue()
                        }
                    }
                    map
                }
                "array" -> {
                    val list = mutableListOf<Any?>()
                    if (!selfClose) {
                        while (true) {
                            skipMisc()
                            if (text.startsWith("</", pos)) { readTag(); break }
                            list.add(parseValue())
                        }
                    }
                    list
                }
                "string" -> if (selfClose) "" else readTextUntilClose()
                "data" -> {
                    if (selfClose) ByteArray(0)
                    else Base64.getDecoder().decode(readTextUntilClose().filter { !it.isWhitespace() })
                }
                "integer" -> {
                    val t = if (selfClose) "0" else readTextUntilClose().trim()
                    try { t.toLong() } catch (e: NumberFormatException) {
                        java.math.BigInteger(t).longValueExact()
                    }
                }
                "real" -> (if (selfClose) "0" else readTextUntilClose().trim()).toDouble()
                "true" -> { if (!selfClose) readTextUntilClose(); true }
                "false" -> { if (!selfClose) readTextUntilClose(); false }
                "date" -> {
                    val t = if (selfClose) "" else readTextUntilClose().trim()
                    parseIsoDate(t)
                }
                else -> throw IllegalArgumentException("unsupported plist element <$name>")
            }
        }
        return parseValue()
    }

    private fun parseIsoDate(s: String): Date {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
        fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return fmt.parse(s) ?: Date(0)
    }

    private fun unescapeXml(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun writeXml(value: Any?): ByteArray {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n")
        sb.append("<plist version=\"1.0\">\n")
        writeValue(sb, value, 0)
        sb.append("</plist>\n")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun writeValue(sb: StringBuilder, value: Any?, indent: Int) {
        val pad = "\t".repeat(indent)
        when (value) {
            is Map<*, *> -> {
                sb.append(pad).append("<dict>\n")
                for ((k, v) in value) {
                    sb.append(pad).append("\t<key>").append(escapeXml(k.toString())).append("</key>\n")
                    writeValue(sb, v, indent + 1)
                }
                sb.append(pad).append("</dict>\n")
            }
            is List<*> -> {
                sb.append(pad).append("<array>\n")
                for (v in value) writeValue(sb, v, indent + 1)
                sb.append(pad).append("</array>\n")
            }
            is ByteArray -> {
                sb.append(pad).append("<data>\n")
                val b64 = Base64.getEncoder().encodeToString(value)
                var i = 0
                while (i < b64.length) {
                    sb.append(pad).append("\t").append(b64, i, minOf(i + 76, b64.length)).append("\n")
                    i += 76
                }
                sb.append(pad).append("</data>\n")
            }
            is String -> sb.append(pad).append("<string>").append(escapeXml(value)).append("</string>\n")
            is Boolean -> sb.append(pad).append(if (value) "<true/>\n" else "<false/>\n")
            is Int, is Long, is Short, is Byte ->
                sb.append(pad).append("<integer>").append(value.toString()).append("</integer>\n")
            is Float, is Double -> sb.append(pad).append("<real>").append(value.toString()).append("</real>\n")
            is Date -> {
                val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
                sb.append(pad).append("<date>").append(fmt.format(value)).append("</date>\n")
            }
            null -> sb.append(pad).append("<string></string>\n")
            else -> sb.append(pad).append("<string>").append(escapeXml(value.toString())).append("</string>\n")
        }
    }

    fun parseBinary(data: ByteArray): Any? {
        require(data.size >= 40 && String(data, 0, 8, Charsets.US_ASCII) == "bplist00") {
            "invalid binary plist"
        }
        fun beLong(off: Int, len: Int): Long {
            var v = 0L
            for (i in 0 until len) v = (v shl 8) or (data[off + i].toLong() and 0xFF)
            return v
        }
        val trailer = data.size - 32
        val offsetIntSize = data[trailer + 6].toInt() and 0xFF
        val refSize = data[trailer + 7].toInt() and 0xFF
        val numObjects = beLong(trailer + 8, 8)
        val topObject = beLong(trailer + 16, 8).toInt()
        val offsetTableStart = beLong(trailer + 24, 8).toInt()
        val offsets = IntArray(numObjects.toInt()) { beLong(offsetTableStart + it * offsetIntSize, offsetIntSize).toInt() }

        fun readObject(ref: Int): Any? {
            var pos = offsets[ref]
            val marker = data[pos++].toInt() and 0xFF
            val type = marker shr 4
            val info = marker and 0x0F
            fun length(): Int {
                if (info != 0x0F) return info
                val intMarker = data[pos++].toInt() and 0xFF
                require(intMarker shr 4 == 0x1) { "invalid length int marker" }
                val n = 1 shl (intMarker and 0x0F)
                var v = 0
                repeat(n) { v = (v shl 8) or (data[pos++].toInt() and 0xFF) }
                return v
            }
            return when (type) {
                0x0 -> when (info) {
                    0x8 -> false
                    0x9 -> true
                    else -> null
                }
                0x1 -> {
                    val n = 1 shl info
                    var v = 0L
                    repeat(n) { v = (v shl 8) or (data[pos++].toLong() and 0xFF) }
                    v
                }
                0x2 -> {
                    val n = 1 shl info
                    var bits = 0L
                    repeat(n) { bits = (bits shl 8) or (data[pos++].toLong() and 0xFF) }
                    java.lang.Double.longBitsToDouble(bits)
                }
                0x3 -> {
                    var bits = 0L
                    repeat(8) { bits = (bits shl 8) or (data[pos++].toLong() and 0xFF) }
                    val secs = java.lang.Double.longBitsToDouble(bits)
                    Date((secs * 1000).toLong() + 978307200000L)
                }
                0x4 -> {
                    val len = length()
                    data.copyOfRange(pos, pos + len)
                }
                0x5 -> {
                    val len = length()
                    String(data, pos, len, Charsets.US_ASCII)
                }
                0x6 -> {
                    val len = length()
                    String(data, pos, len * 2, Charsets.UTF_16BE)
                }
                0x8 -> {
                    val n = info + 1
                    var v = 0
                    repeat(n) { v = (v shl 8) or (data[pos++].toInt() and 0xFF) }
                    v
                }
                0xA, 0xC -> {
                    val len = length()
                    (0 until len).map { r ->
                        var v = 0
                        repeat(refSize) { v = (v shl 8) or (data[pos + it].toInt() and 0xFF) }
                        pos += refSize
                        readObject(v)
                    }
                }
                0xD -> {
                    val len = length()
                    val keyRefs = IntArray(len)
                    val valRefs = IntArray(len)
                    for (i in 0 until len) {
                        var v = 0
                        repeat(refSize) { v = (v shl 8) or (data[pos].toInt() and 0xFF); pos++ }
                        keyRefs[i] = v
                    }
                    for (i in 0 until len) {
                        var v = 0
                        repeat(refSize) { v = (v shl 8) or (data[pos].toInt() and 0xFF); pos++ }
                        valRefs[i] = v
                    }
                    val map = LinkedHashMap<String, Any?>()
                    for (i in 0 until len) {
                        map[readObject(keyRefs[i]).toString()] = readObject(valRefs[i])
                    }
                    map
                }
                else -> throw IllegalArgumentException("unsupported bplist type $type")
            }
        }
        return readObject(topObject)
    }
}
