package com.applemusicktv.hiro

/** HLS master/media playlist parsing + variant selection — port of hiro/m3u8.py (audio scope). */
object M3u8 {
    val QUALITIES = listOf("alac", "hi-res", "atmos", "ac3", "aac", "auto")
    private val ATTR_RE = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")
    private val ALAC_GROUP_RE = Regex("""audio-alac-(?:stereo-)?([0-9]+(?:\.[0-9]+)?)-(16|20|24|32)""", RegexOption.IGNORE_CASE)
    private const val AUDIO_GROUP_PREFIX = "audio-"
    private val AUDIO_KEYWORD_TOKENS = setOf(
        "alac", "aac", "he", "he2", "heaac", "atmos", "ac3", "ec3", "eac3",
        "mp3", "opus", "flac", "lpcm", "pcm", "dolby",
        "mono", "stereo", "binaural", "downmix", "2ch", "6ch", "8ch", "5.1", "7.1")
    private val AUDIO_DEPTH_TOKENS = setOf(16.0, 20.0, 24.0, 32.0)
    private val AUDIO_KHZ_RATES = setOf(32.0, 44.0, 44.1, 48.0, 88.0, 96.0, 176.0, 192.0)
    val AUDIO_GROUP_EXAMPLES = listOf(
        "audio-alac-stereo-192000-24", "audio-HE-stereo-64", "audio-atmos-256", "audio-stereo-256")

    fun parseAlacAudioGroup(group: String?): Pair<Int, Int>? {
        if (group == null) return null
        val match = ALAC_GROUP_RE.matchEntire(group) ?: return null
        var number = match.groupValues[1].toDouble()
        if (number == 44.0) number = 44.1
        val sampleRate = if (number < 1000) kotlin.math.round(number * 1000).toInt() else number.toInt()
        if (!(8000 <= sampleRate && sampleRate <= 384000)) return null
        return sampleRate to match.groupValues[2].toInt()
    }

    fun isAudioGroupQuality(value: String?): Boolean =
        value != null && value.trim().lowercase().startsWith(AUDIO_GROUP_PREFIX)

    private fun asAudioNumber(token: String): Double? = token.toDoubleOrNull()

    private fun hasLaterDepthToken(tokens: List<String>, start: Int): Boolean =
        tokens.drop(start).any { tok -> asAudioNumber(tok)?.let { it in AUDIO_DEPTH_TOKENS } == true }

    fun validateAudioGroupName(group: String?): String {
        if (group.isNullOrBlank()) {
            throw ConfigError("empty audio group name", mapOf("group" to group, "examples" to AUDIO_GROUP_EXAMPLES))
        }
        val name = group.trim()
        val low = name.lowercase()
        if (!low.startsWith(AUDIO_GROUP_PREFIX)) {
            throw ConfigError("audio group name must start with \"audio-\"",
                mapOf("group" to name, "examples" to AUDIO_GROUP_EXAMPLES))
        }
        if (low.startsWith("audio-alac")) {
            if (parseAlacAudioGroup(name) == null) {
                throw ConfigError(
                    "invalid ALAC audio group (expected audio-alac-(stereo-)?<rate>-<16|20|24|32>)",
                    mapOf("group" to name, "examples" to AUDIO_GROUP_EXAMPLES))
            }
            return name
        }
        val body = name.substring(AUDIO_GROUP_PREFIX.length)
        val tokens = body.split("-")
        if (body.isEmpty() || tokens.any { it.isEmpty() }) {
            throw ConfigError("invalid audio group syntax",
                mapOf("group" to name, "examples" to AUDIO_GROUP_EXAMPLES))
        }
        var sawNumeric = false
        var sawRate = false
        for ((index, token) in tokens.withIndex()) {
            if (token.lowercase() in AUDIO_KEYWORD_TOKENS) continue
            val number = asAudioNumber(token) ?: throw ConfigError(
                "unknown audio group token '$token'",
                mapOf("group" to name, "token" to token, "examples" to AUDIO_GROUP_EXAMPLES))
            sawNumeric = true
            if (sawRate && number in AUDIO_DEPTH_TOKENS) continue
            if (number >= 1000) {
                if (!(number >= 8000 && number <= 384000)) throw ConfigError(
                    "audio group sample rate out of range (8 kHz-384 kHz)",
                    mapOf("group" to name, "value" to number))
                sawRate = true
                continue
            }
            if (number in AUDIO_KHZ_RATES && hasLaterDepthToken(tokens, index + 1)) {
                if (!(number * 1000 >= 8000 && number * 1000 <= 384000)) throw ConfigError(
                    "audio group sample rate out of range (8 kHz-384 kHz)",
                    mapOf("group" to name, "value" to number))
                sawRate = true
                continue
            }
            if (sawRate) throw ConfigError("audio group bit depth must be 16/20/24/32",
                mapOf("group" to name, "value" to number))
            if (!(number >= 8 && number <= 1536)) throw ConfigError(
                "audio group bitrate out of range (8-1536 kbps)",
                mapOf("group" to name, "value" to number))
        }
        if (!sawNumeric) throw ConfigError(
            "audio group name must carry a rate/bitrate/depth token",
            mapOf("group" to name, "examples" to AUDIO_GROUP_EXAMPLES))
        return name
    }

    fun validateQuality(quality: String): String {
        val q = quality.trim().lowercase()
        if (isAudioGroupQuality(q)) return validateAudioGroupName(q)
        if (q !in QUALITIES) throw PlaylistError("unknown quality", mapOf("quality" to q))
        return q
    }

    private fun attrs(line: String, tag: String): Map<String, String> {
        val body = line.substring(tag.length + 1)
        val out = LinkedHashMap<String, String>()
        for (m in ATTR_RE.findAll(body)) {
            out[m.groupValues[1].trim()] = m.groupValues[2].trim().trim('"')
        }
        return out
    }

    fun parseResolution(resolution: String?): Pair<Int, Int> {
        if (resolution.isNullOrEmpty() || !resolution.contains('x', ignoreCase = true)) return 0 to 0
        val parts = resolution.lowercase().split("x", limit = 2)
        if (parts.size == 2 && parts[0].all { it.isDigit() } && parts[1].all { it.isDigit() }) {
            return parts[0].toInt() to parts[1].toInt()
        }
        return 0 to 0
    }

    data class MediaRendition(
        val mediaType: String, val groupId: String, val name: String, val uri: String = "",
        val language: String = "", val channels: String = "", val default: Boolean = false,
        val autoselect: Boolean = false, val forced: Boolean = false,
        val characteristics: String = "", val stableId: String = "",
    ) {
        val isAudio: Boolean get() = mediaType.uppercase() == "AUDIO"
        val isSubtitles: Boolean get() = mediaType.uppercase() == "SUBTITLES"
        val isSpatialDownmix: Boolean get() {
            val tokens = groupId.lowercase().split("-").toSet()
            if ("downmix" in tokens || "binaural" in tokens) return true
            val chanParts = channels.split("/").map { it.trim().uppercase() }.toSet()
            return chanParts.intersect(setOf("DOWNMIX", "BINAURAL")).isNotEmpty()
        }
        val bitrateHint: Int get() = groupId.split("-").lastOrNull()?.toIntOrNull() ?: 0
    }

    data class Variant(
        val uri: String,
        val bandwidth: Int,
        val codecs: String,
        val audio: String,
        val resolution: String = "",
        val hdcpLevel: String = "",
        val allowedCpc: String = "",
        val videoRange: String = "",
        val averageBandwidth: Int = 0,
        val frameRate: String = "",
        val subtitles: String = "",
    ) {
        val width: Int get() = parseResolution(resolution).first
        val height: Int get() = parseResolution(resolution).second
        val isVideo: Boolean get() {
            if (height > 0) return true
            val lower = codecs.lowercase()
            return listOf("avc1", "hvc1", "hev1", "dvh1").any { it in lower }
        }
        val isAlac: Boolean get() = "alac" in codecs
        val sampleRate: Int get() {
            parseAlacAudioGroup(audio)?.let { return it.first }
            for (part in audio.split("-").reversed()) {
                val v = part.toIntOrNull()
                if (v != null && v in setOf(44100, 48000, 88200, 96000, 176400, 192000)) return v
            }
            return 0
        }
        val bitDepth: Int get() {
            parseAlacAudioGroup(audio)?.let { return it.second }
            for (part in audio.split("-").reversed()) {
                val v = part.toIntOrNull()
                if (v != null && v in setOf(16, 24, 32)) return v
            }
            return 0
        }
        val isHiRes: Boolean get() = isAlac && sampleRate > 48000
        val isAtmos: Boolean get() = "ec-3" in codecs || "atmos" in audio
        val isAc3: Boolean get() = "ac-3" in codecs && !isAtmos
        val isAac: Boolean get() = "mp4a" in codecs
        val isDownmix: Boolean get() = "downmix" in audio.lowercase().split("-")
        val isBinaural: Boolean get() = "binaural" in audio.lowercase().split("-")
        fun describe(): String = listOfNotNull(audio.ifEmpty { null } ?: codecs, bandwidth.toString(),
            resolution.ifEmpty { null }).joinToString(" | ")
    }

    data class KeyInfo(
        val method: String, val uri: String, val iv: String = "",
        val keyformat: String = "", val keyformatVersions: String = "",
    )

    data class MediaPart(val uri: String, val key: KeyInfo? = null, val offset: Int = -1, val length: Int = -1) {
        val ranged: Boolean get() = offset >= 0 && length > 0
    }

    data class MediaPlaylist(
        val segments: List<String>,
        val key: KeyInfo?,
        val mapUri: String = "",
        val mapRange: String = "",
        val parts: List<MediaPart> = emptyList(),
    )

    data class MasterPlaylist(val variants: List<Variant> = emptyList(), val media: List<MediaRendition> = emptyList()) {
        fun byQuality(quality: String, alacMax: Int = 192000): Variant? {
            if (isAudioGroupQuality(quality)) return selectAudioGroup(quality)
            if (quality !in QUALITIES) throw PlaylistError("unknown quality", mapOf("quality" to quality))
            if (quality == "auto") {
                for (candidate in listOf("hi-res", "alac", "atmos", "ac3", "aac")) {
                    byQuality(candidate, alacMax)?.let { return it }
                }
                return null
            }
            if (quality == "alac" || quality == "hi-res") {
                // FLAC renditions (proxy-transcoded masters) are lossless too and decode
                // everywhere — include them alongside ALAC for alac/hi-res requests.
                var candidates = variants.filter { (it.isAlac || "flac" in it.codecs) && it.sampleRate <= alacMax }
                if (quality == "hi-res") candidates = candidates.filter { it.isHiRes || ("flac" in it.codecs && it.sampleRate > 48000) }
                if (candidates.isEmpty()) return null
                return candidates.maxWithOrNull(compareBy({ it.sampleRate }, { it.bitDepth }, { it.bandwidth }))
            }
            if (quality == "atmos") {
                val candidates = variants.filter { it.isAtmos }
                return candidates.maxWithOrNull(compareBy { it.bandwidth })
            }
            if (quality == "ac3") {
                val candidates = variants.filter { it.isAc3 }
                return candidates.maxWithOrNull(compareBy { it.bandwidth })
            }
            val candidates = variants.filter { it.isAac }
            if (candidates.isEmpty()) return null
            val standard = candidates.filter { !isSpatialAacVariant(it) }
            return (standard.ifEmpty { candidates }).maxWithOrNull(compareBy { it.bandwidth })
        }

        fun isSpatialAacVariant(variant: Variant): Boolean {
            if (variant.isDownmix || variant.isBinaural) return true
            if (variant.audio.isNotEmpty()) {
                for (rendition in media) {
                    if (rendition.isAudio && rendition.groupId == variant.audio && rendition.isSpatialDownmix) return true
                }
            }
            return false
        }

        fun selectAudioGroup(groupId: String): Variant {
            val target = groupId.trim()
            val matches = variants.filter { it.audio == target }
            if (matches.isEmpty()) {
                val available = mutableListOf<String>()
                for (v in variants) if (v.audio.isNotEmpty() && v.audio !in available) available.add(v.audio)
                for (r in media) if (r.isAudio && r.groupId.isNotEmpty() && r.groupId !in available) available.add(r.groupId)
                throw PlaylistError("unknown audio group", mapOf("group" to target, "available" to available))
            }
            val audioOnly = matches.filter { !it.isVideo }
            return (audioOnly.ifEmpty { matches }).maxWithOrNull(compareBy({ it.bandwidth }, { it.sampleRate }))!!
        }

        fun audioRenditions(groupId: String? = null): List<MediaRendition> {
            var items = media.filter { it.isAudio && it.uri.isNotEmpty() }
            if (groupId != null) items = items.filter { it.groupId == groupId }
            return items
        }

        fun subtitleRenditions(groupId: String? = null): List<MediaRendition> {
            var items = media.filter { it.isSubtitles && it.uri.isNotEmpty() }
            if (groupId != null) items = items.filter { it.groupId == groupId }
            return items
        }
    }

    fun parseMaster(text: String): MasterPlaylist {
        val variants = mutableListOf<Variant>()
        val renditions = mutableListOf<MediaRendition>()
        var pending: Map<String, String>? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXT-X-MEDIA:")) {
                val a = attrs(line, "#EXT-X-MEDIA")
                renditions.add(MediaRendition(
                    mediaType = a["TYPE"] ?: "", groupId = a["GROUP-ID"] ?: "", name = a["NAME"] ?: "",
                    uri = a["URI"] ?: "", language = a["LANGUAGE"] ?: "", channels = a["CHANNELS"] ?: "",
                    default = (a["DEFAULT"] ?: "").uppercase() == "YES",
                    autoselect = (a["AUTOSELECT"] ?: "").uppercase() == "YES",
                    forced = (a["FORCED"] ?: "").uppercase() == "YES",
                    characteristics = a["CHARACTERISTICS"] ?: "",
                    stableId = a["STABLE-RENDITION-ID"] ?: ""))
                continue
            }
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                pending = attrs(line, "#EXT-X-STREAM-INF")
                continue
            }
            if (line.startsWith("#")) continue
            if (pending != null) {
                val p = pending
                variants.add(Variant(
                    uri = line,
                    bandwidth = p["BANDWIDTH"]?.toIntOrNull() ?: 0,
                    codecs = p["CODECS"] ?: "",
                    audio = p["AUDIO"] ?: "",
                    resolution = p["RESOLUTION"] ?: "",
                    hdcpLevel = p["HDCP-LEVEL"] ?: "",
                    allowedCpc = p["ALLOWED-CPC"] ?: "",
                    videoRange = p["VIDEO-RANGE"] ?: "",
                    averageBandwidth = p["AVERAGE-BANDWIDTH"]?.toIntOrNull() ?: 0,
                    frameRate = p["FRAME-RATE"] ?: "",
                    subtitles = p["SUBTITLES"] ?: ""))
                pending = null
            }
        }
        if (variants.isEmpty()) throw PlaylistError("master playlist has no variants")
        return MasterPlaylist(variants, renditions)
    }

    fun parseRange(value: String?): Pair<Int, Int>? {
        if (value.isNullOrEmpty()) return null
        val text = value.trim().trim('"')
        val parts = text.split("@", limit = 2)
        val length = parts[0].toIntOrNull() ?: return null
        val start = if (parts.size > 1 && parts[1].isNotEmpty()) parts[1].toIntOrNull() ?: return null else 0
        return start to length
    }

    fun parseMedia(text: String): MediaPlaylist {
        val segments = mutableListOf<String>()
        val parts = mutableListOf<MediaPart>()
        var key: KeyInfo? = null
        var keyGroupLockedFps = false
        var mapUri = ""
        var mapRange = ""
        var pendingRange: Pair<Int, Int>? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXT-X-KEY:")) {
                val a = attrs(line, "#EXT-X-KEY")
                val method = a["METHOD"] ?: "NONE"
                if (method != "NONE") {
                    val candidate = KeyInfo(
                        method = method, uri = a["URI"] ?: "", iv = a["IV"] ?: "",
                        keyformat = a["KEYFORMAT"] ?: "", keyformatVersions = a["KEYFORMATVERSIONS"] ?: "")
                    val isFps = candidate.keyformat.lowercase() == "com.apple.streamingkeydelivery" ||
                        candidate.uri.startsWith("skd://")
                    if (isFps) {
                        key = candidate
                        keyGroupLockedFps = true
                    } else if (!keyGroupLockedFps) {
                        key = candidate
                    }
                } else {
                    key = null
                    keyGroupLockedFps = false
                }
                continue
            }
            if (line.startsWith("#EXT-X-MAP:")) {
                val a = attrs(line, "#EXT-X-MAP")
                mapUri = a["URI"] ?: ""
                mapRange = a["BYTERANGE"] ?: ""
                continue
            }
            if (line.startsWith("#EXT-X-BYTERANGE:")) {
                pendingRange = parseRange(line.substringAfter(':'))
                continue
            }
            if (line.startsWith("#")) continue
            val (offset, length) = pendingRange ?: (-1 to -1)
            pendingRange = null
            segments.add(line)
            parts.add(MediaPart(uri = line, key = key, offset = offset, length = length))
            keyGroupLockedFps = false
        }
        if (segments.isEmpty()) throw PlaylistError("media playlist has no segments")
        return MediaPlaylist(segments, key, mapUri, mapRange, parts)
    }
}
