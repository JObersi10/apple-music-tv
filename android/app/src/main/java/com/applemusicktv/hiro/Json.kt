package com.applemusicktv.hiro

/** Minimal JSON parser (objects/arrays/strings/numbers/bools/null) for Apple API replies. */
object JsonLite {
    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skipWs()
        val v = p.value()
        p.skipWs()
        return v
    }

    private class Parser(val s: String) {
        var i = 0
        fun skipWs() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            skipWs()
            if (i >= s.length) throw IllegalArgumentException("unexpected end of JSON")
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> number()
            }
        }
        fun expect(lit: String) {
            require(s.startsWith(lit, i)) { "invalid JSON literal at $i" }
            i += lit.length
        }
        fun obj(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            i++
            skipWs()
            if (i < s.length && s[i] == '}') { i++; return out }
            while (true) {
                skipWs()
                val key = str()
                skipWs()
                require(i < s.length && s[i] == ':') { "expected ':' at $i" }
                i++
                out[key] = value()
                skipWs()
                require(i < s.length) { "unterminated object" }
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return out }
                throw IllegalArgumentException("expected ',' or '}' at $i")
            }
        }
        fun arr(): List<Any?> {
            val out = mutableListOf<Any?>()
            i++
            skipWs()
            if (i < s.length && s[i] == ']') { i++; return out }
            while (true) {
                out.add(value())
                skipWs()
                require(i < s.length) { "unterminated array" }
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return out }
                throw IllegalArgumentException("expected ',' or ']' at $i")
            }
        }
        fun str(): String {
            require(s[i] == '"') { "expected string at $i" }
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        require(i < s.length) { "bad escape" }
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                require(i + 4 <= s.length) { "bad \\u escape" }
                                val hex = s.substring(i, i + 4); i += 4
                                var cp = hex.toInt(16)
                                if (cp in 0xD800..0xDBFF && i + 6 <= s.length && s[i] == '\\' && s[i + 1] == 'u') {
                                    val lo = s.substring(i + 2, i + 6).toInt(16)
                                    if (lo in 0xDC00..0xDFFF) {
                                        i += 6
                                        cp = 0x10000 + ((cp - 0xD800) shl 10) + (lo - 0xDC00)
                                    }
                                }
                                sb.appendCodePoint(cp)
                            }
                            else -> throw IllegalArgumentException("bad escape \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("unterminated string")
        }
        fun number(): Any {
            val start = i
            if (i < s.length && s[i] == '-') i++
            while (i < s.length && s[i].isDigit()) i++
            var floating = false
            if (i < s.length && s[i] == '.') { floating = true; i++; while (i < s.length && s[i].isDigit()) i++ }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                floating = true; i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                while (i < s.length && s[i].isDigit()) i++
            }
            val text = s.substring(start, i)
            require(text.isNotEmpty() && text != "-") { "invalid number at $start" }
            return if (floating) text.toDouble() else text.toLongOrNull() ?: text.toDouble()
        }
    }
}
