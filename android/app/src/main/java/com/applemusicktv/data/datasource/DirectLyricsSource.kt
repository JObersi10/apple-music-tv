package com.applemusicktv.data.datasource

import android.util.Log
import com.applemusicktv.data.network.LyricBackground
import com.applemusicktv.data.network.LyricLine
import com.applemusicktv.data.network.LyricWord
import com.applemusicktv.media.AppleDirectClient
import com.applemusicktv.data.MutPreferences
import com.applemusicktv.data.network.DirectAppleApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton
import javax.inject.Named

@Singleton
class DirectLyricsSource @Inject constructor(
    private val appleClient: AppleDirectClient,
    private val mutPrefs: MutPreferences,
    @Named("direct") private val httpClient: OkHttpClient,
    private val spicy: SpicyLyricsSource,
) {
    // Footer credits for the last-fetched songs (set by the Spicy path).
    private val credits = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    private val footerExtra = java.util.concurrent.ConcurrentHashMap<String, SpicyResult>()
    // Which source actually produced each song's lines: spicy | apple | lrclib | apple-text.
    private val sourceBySong = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun sourceFor(songId: String): String? = sourceBySong[songId]
    fun creditsFor(songId: String): List<String> = credits[songId] ?: emptyList()
    /** Origin / maker / uploader for [songId] from the Spicy fetch, or null. */
    fun footerFor(songId: String): SpicyResult? = footerExtra[songId]

    // Prefetched / previously-resolved lyrics, keyed by songId. Lets the N+1
    // prefetch warm the next song's lyrics so they appear instantly on switch.
    // Each entry carries the fetch time and expires after 24h so stale lyrics
    // (corrections, re-syncs) get re-pulled.
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<LyricLine>>>()
    private val cacheTtlMs = 24L * 60 * 60 * 1000
    private fun cached(songId: String): List<LyricLine>? {
        val (ts, lines) = cache[songId] ?: return null
        if (System.currentTimeMillis() - ts > cacheTtlMs) { cache.remove(songId); return null }
        return lines
    }
    private fun store(songId: String, lines: List<LyricLine>) { cache[songId] = System.currentTimeMillis() to lines }

    // ── On-device lyric translation ──────────────────────────────────────────────
    // No proxy: call the keyless Google endpoint DIRECTLY from the app (same one the
    // Apple Music web widget and our server use). All lines are joined with a rare
    // sentinel so one request covers the whole song, then split back out. Returns the
    // translations aligned to [lines]; empty on any failure so the UI shows originals.
    private val translateCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    suspend fun translate(lines: List<String>, to: String): List<String> = withContext(Dispatchers.IO) {
        if (lines.isEmpty()) return@withContext emptyList()
        val out = arrayOfNulls<String>(lines.size)
        val need = ArrayList<Pair<Int, String>>()
        lines.forEachIndexed { i, raw ->
            val text = raw.trim()
            if (text.isEmpty()) { out[i] = raw; return@forEachIndexed }
            val hit = translateCache["$to\n$raw"]
            if (hit != null) out[i] = hit else need.add(i to raw)
        }
        if (need.isNotEmpty()) runCatching {
            val SENT = "\n␞\n"
            val joined = need.joinToString(SENT) { it.second }
            val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=" +
                java.net.URLEncoder.encode(to, "UTF-8") + "&dt=t&q=" + java.net.URLEncoder.encode(joined, "UTF-8")
            val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                // Response: [[[translatedChunk, originalChunk, ...], ...], ...]
                val arr = JSONArray(body).getJSONArray(0)
                val sb = StringBuilder()
                for (k in 0 until arr.length()) sb.append(arr.getJSONArray(k).optString(0, ""))
                val parts = sb.toString().split("␞").map { it.trim() }
                need.forEachIndexed { k, (idx, orig) ->
                    val t = parts.getOrNull(k)?.trim().takeUnless { it.isNullOrEmpty() } ?: orig
                    out[idx] = t
                    translateCache["$to\n$orig"] = t
                }
            }
        }.onFailure { Log.w("DirectLyrics", "translate failed: ${it.message}") }
        if (translateCache.size > 4000) translateCache.clear()
        // If nothing translated (total failure), return empty so caller shows originals.
        if (out.any { it == null }) emptyList() else out.map { it!! }
    }

    suspend fun getLyrics(
        songId: String,
        storefront: String,
        title: String = "",
        artist: String = "",
        durationSec: Long = 0,
    ): List<LyricLine> = withContext(Dispatchers.IO) {
        cached(songId)?.let { return@withContext it }

        // 0. Spicy Lyrics FIRST — word-synced, aggregates Apple Music + community. Apple/lrclib below
        //    are the fallback. Needs title/artist to resolve the Spotify id.
        if (spicy.enabled() && title.isNotEmpty() && artist.isNotEmpty()) {
            val r = spicy.fetch(title, artist, "", durationSec)
            if (r != null && r.lines.isNotEmpty()) {
                credits[songId] = r.writtenBy
                footerExtra[songId] = r
                sourceBySong[songId] = "spicy"
                return@withContext r.lines.also { store(songId, it) }
            }
        }

        val bearer = appleClient.getBearer()
        val mut = mutPrefs.getMUT()
        Log.i("DirectLyrics", "getLyrics song=$songId sf=$storefront bearerLen=${bearer.length} mutLen=${mut.length} title='$title' artist='$artist'")
        if (bearer.isEmpty() || mut.isEmpty()) return@withContext emptyList()

        val headers = mapOf(
            "Authorization" to "Bearer $bearer",
            "Media-User-Token" to mut,
            "Origin" to "https://music.apple.com",
            "User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15",
        )

        // 1. Try Apple TTML (syllable-lyrics then lyrics)
        val isLibrary = songId.startsWith("i.")
        val sf = storefront.ifEmpty { "us" }

        // Apple's lyrics relationships live ONLY on the CATALOG song. A library id (i.*) 400s
        // ("No relationship found matching 'syllable-lyrics'") on both the library endpoint and
        // the catalog endpoint (the i.* id isn't a catalog id), so word-sync silently died and we
        // always fell to lrclib. Resolve i.* → catalog id first, exactly like the proxy does.
        val catalogId = if (isLibrary) resolveCatalogId(songId) else songId

        val ttmlLines = if (catalogId.isNotEmpty()) tryAppleTtml(catalogId, sf, isLibrary = false, headers) else emptyList()
        // Apple counts as a GOOD answer only when it's actually timed (word- or line-synced). If Apple
        // only has TEXT-ONLY (unsynced — every line startMs<=0), prefer lrclib, which often has a synced
        // version, and only fall back to Apple's text if lrclib has nothing.
        val appleSynced = ttmlLines.any { it.startMs > 0 }
        if (appleSynced) {
            sourceBySong[songId] = "apple"
            return@withContext ttmlLines.also { store(songId, it) }
        }

        // 2. lrclib fallback (Apple missing OR text-only)
        if (title.isNotEmpty() && artist.isNotEmpty()) {
            val lrc = tryLrclib(title, artist, durationSec)
            if (lrc.isNotEmpty()) {
                sourceBySong[songId] = if (lrc.any { it.startMs > 0 }) "lrclib" else "lrclib-plain"
                return@withContext lrc.also { store(songId, it) }
            }
        }

        // 3. last resort: Apple's text-only lines, if it had any.
        if (ttmlLines.isNotEmpty()) {
            sourceBySong[songId] = "apple"
            return@withContext ttmlLines.also { store(songId, it) }
        }

        emptyList()
    }

    /** Library song (i.*) → its catalog song id via the catalog relationship. "" if none. */
    private fun resolveCatalogId(libraryId: String): String {
        return try {
            val url = "https://amp-api-edge.music.apple.com/v1/me/library/songs/$libraryId?include=catalog"
            val resp = httpClient.newCall(Request.Builder().url(url).build()).execute()
            val body = resp.body?.string() ?: return ""
            val id = JSONObject(body).optJSONArray("data")
                ?.optJSONObject(0)?.optJSONObject("relationships")
                ?.optJSONObject("catalog")?.optJSONArray("data")
                ?.optJSONObject(0)?.optString("id") ?: ""
            Log.i("DirectLyrics", "resolveCatalogId $libraryId → '$id' (http=${resp.code})")
            id
        } catch (e: Exception) {
            Log.i("DirectLyrics", "resolveCatalogId $libraryId failed: ${e.message}")
            ""
        }
    }

    private fun tryAppleTtml(
        songId: String,
        sf: String,
        isLibrary: Boolean,
        headers: Map<String, String>,
    ): List<LyricLine> {
        val bases = buildList {
            if (isLibrary) add("https://amp-api-edge.music.apple.com/v1/me/library/songs/$songId")
            add("https://amp-api-edge.music.apple.com/v1/catalog/$sf/songs/$songId")
        }
        // Suffix-major, base-minor: exhaust the word-timed syllable-lyrics across EVERY
        // endpoint before ever settling for line-only "lyrics". A library song whose
        // library relationship only carries line lyrics used to short-circuit here and
        // never reach the catalog's syllable-lyrics — so word-by-word silently vanished.
        for (suffix in listOf("syllable-lyrics", "lyrics")) {
            for (base in bases) {
                try {
                    // NOTE: the @Named("direct") client's interceptor already attaches
                    // Authorization/Media-User-Token/Origin/User-Agent. Adding them here
                    // too produced a DUPLICATE Authorization header → Apple edge 400s.
                    val req = Request.Builder().url("$base/$suffix").build()
                    val resp = httpClient.newCall(req).execute()
                    val body = resp.body?.string() ?: continue
                    Log.i("DirectLyrics", "TTML $suffix http=${resp.code} base=${base.substringAfterLast('/')} body=${body.take(160)}")
                    val ttml = JSONObject(body).optJSONArray("data")
                        ?.optJSONObject(0)?.optJSONObject("attributes")?.optString("ttml") ?: continue
                    if (ttml.isBlank()) continue
                    val lines = parseTtml(ttml)
                    if (lines.isNotEmpty()) {
                        Log.d("DirectLyrics", "Apple $suffix: ${lines.size} lines for $songId")
                        return lines
                    }
                } catch (_: Exception) {}
            }
        }
        return emptyList()
    }

    private fun tryLrclib(title: String, artist: String, durationSec: Long): List<LyricLine> {
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8") }
        // 1. exact /api/get with duration, 2. /api/get without duration (dur mismatch 404s)
        val getUrls = buildList {
            if (durationSec > 0)
                add("https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(artist)}&duration=$durationSec")
            add("https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(artist)}")
        }
        for (url in getUrls) {
            try {
                val resp = httpClient.newCall(
                    Request.Builder().url(url).addHeader("User-Agent", "AppleMusicTV (github.com/applemusicktv)").build()
                ).execute()
                val body = resp.body?.string() ?: continue
                if (resp.code != 200) { Log.i("DirectLyrics", "lrclib get http=${resp.code}"); continue }
                val synced = JSONObject(body).optString("syncedLyrics").takeIf { it.isNotBlank() }
                Log.i("DirectLyrics", "lrclib get http=${resp.code} synced=${synced != null} title='$title'")
                if (synced != null) return parseLrc(synced)
            } catch (_: Exception) {}
        }
        // 3. fuzzy /api/search — pick first hit with synced lyrics
        try {
            val resp = httpClient.newCall(
                Request.Builder()
                    .url("https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}")
                    .addHeader("User-Agent", "AppleMusicTV (github.com/applemusicktv)").build()
            ).execute()
            val body = resp.body?.string() ?: return emptyList()
            val arr = JSONArray(body)
            for (i in 0 until arr.length()) {
                val synced = arr.optJSONObject(i)?.optString("syncedLyrics")?.takeIf { it.isNotBlank() } ?: continue
                Log.i("DirectLyrics", "lrclib search hit=$i title='$title'")
                return parseLrc(synced)
            }
        } catch (_: Exception) {}
        return emptyList()
    }

    // ── TTML parser ───────────────────────────────────────────────────────

    private data class Node(val tag: String, val attrs: String, val children: MutableList<Any> = mutableListOf())

    private fun parseTtml(ttml: String): List<LyricLine> {
        val tree = buildTree(tokenize(ttml))
        val pNodes = findAll(tree, "p")
        val lines = mutableListOf<LyricLine>()
        for (p in pNodes) {
            val begin = attr(p.attrs, "begin") ?: continue
            val startMs = parseTime(begin)
            val endMs = attr(p.attrs, "end")?.let { parseTime(it) } ?: (startMs + 5000)
            var background: LyricBackground? = null
            for (span in childSpans(p)) {
                if (isBgSpan(span.attrs)) {
                    val bgEntries = mutableListOf<WEntry>()
                    collectLeafEntries(span, bgEntries)
                    val bgWords = if (bgEntries.isNotEmpty()) mergeSyllables(bgEntries)
                                  else listOfNotNull(spanToWord(span))
                    if (bgWords.isNotEmpty()) {
                        val bgBegin = attr(span.attrs, "begin")?.let { parseTime(it) } ?: bgWords.first().startMs
                        val bgEnd = attr(span.attrs, "end")?.let { parseTime(it) } ?: bgWords.last().endMs
                        background = LyricBackground(bgBegin, bgEnd, bgWords.joinToString(" ") { it.text.trim() }, bgWords.toMutableList())
                    }
                }
            }
            // Word-timed TTML separates syllables of ONE word with adjacent <span>s and NO
            // whitespace ("fa"+"vo"+"rite"); real word breaks have a space text node between
            // spans. Collect leaf spans WITH that boundary info, then merge syllables — else
            // the line renders "fa vo rite" instead of "favorite".
            val entries = mutableListOf<WEntry>()
            collectLeafEntries(p, entries)
            val words = mergeSyllables(entries).toMutableList()
            val text = if (words.isNotEmpty()) words.joinToString(" ") { it.text.trim() } else flatText(p)
            if (text.isBlank()) continue
            lines.add(LyricLine(startMs, endMs, text, words, background))
        }
        return lines
    }

    private fun tokenize(xml: String): List<Any> {
        val tokens = mutableListOf<Any>()
        val re = Regex("""<(/?)([a-zA-Z0-9:_\-]+)([^<>]*?)(/?)\s*>|([^<]+)""")
        for (m in re.findAll(xml)) {
            val (closing, tag, attrs, selfClose, text) = m.destructured
            when {
                text.isNotEmpty() -> tokens.add(text)
                closing == "/" -> tokens.add(Triple("close", tag, ""))
                else -> tokens.add(Triple(if (selfClose == "/" || attrs.trimEnd().endsWith("/")) "self" else "open", tag, attrs))
            }
        }
        return tokens
    }

    private fun buildTree(tokens: List<Any>): Node {
        val root = Node("root", "")
        val stack = ArrayDeque<Node>().also { it.addLast(root) }
        for (t in tokens) {
            val top = stack.last()
            when (t) {
                is String -> top.children.add(t)
                is Triple<*, *, *> -> {
                    val (type, tag, attrs) = t as Triple<String, String, String>
                    when (type) {
                        "open" -> { val n = Node(tag, attrs); top.children.add(n); stack.addLast(n) }
                        "self" -> top.children.add(Node(tag, attrs))
                        "close" -> { val i = stack.indexOfLast { it.tag == tag }; if (i > 0) repeat(stack.size - i) { stack.removeLast() } }
                    }
                }
            }
        }
        return root
    }

    private fun findAll(node: Node, tag: String, out: MutableList<Node> = mutableListOf()): List<Node> {
        for (c in node.children) { if (c is Node) { if (c.tag == tag) out.add(c); findAll(c, tag, out) } }
        return out
    }

    private fun attr(attrs: String, name: String) =
        Regex("""(?:^|[\s:])$name="([^"]+)"""").find(attrs)?.groupValues?.get(1)

    private fun flatText(node: Node): String =
        node.children.joinToString("") { if (it is String) it else flatText(it as Node) }.trim()

    private fun childSpans(node: Node) =
        node.children.filterIsInstance<Node>().filter { it.tag == "span" || it.tag.endsWith(":span") }

    private data class WEntry(val word: LyricWord, val endsWord: Boolean)

    // Descend to the innermost timed spans, recording for each whether a real word break follows
    // it — i.e. whitespace sits between this span and the next span among its siblings. Background
    // (x-bg) spans are skipped; the caller handles them separately.
    private fun collectLeafEntries(node: Node, out: MutableList<WEntry>) {
        val kids = node.children
        for (i in kids.indices) {
            val c = kids[i] as? Node ?: continue
            if (!(c.tag == "span" || c.tag.endsWith(":span"))) continue
            if (isBgSpan(c.attrs)) continue
            val inner = childSpans(c).filter { !isBgSpan(it.attrs) }
            if (inner.isEmpty()) {
                val w = spanToWord(c) ?: continue
                // A word break = whitespace text node between this span and the next span.
                var endsWord = false
                var j = i + 1
                while (j < kids.size) {
                    val nx = kids[j]
                    if (nx is Node && (nx.tag == "span" || nx.tag.endsWith(":span"))) break
                    if (nx is String && nx.any { it.isWhitespace() }) { endsWord = true; break }
                    j++
                }
                out.add(WEntry(w, endsWord))
            } else {
                collectLeafEntries(c, out)
            }
        }
    }

    // Merge consecutive syllable spans (no whitespace between them) into whole words.
    private fun mergeSyllables(entries: List<WEntry>): List<LyricWord> {
        val out = mutableListOf<LyricWord>()
        var i = 0
        while (i < entries.size) {
            var cur = entries[i].word
            var ends = entries[i].endsWord
            while (!ends && i + 1 < entries.size) {
                i++
                val nx = entries[i]
                cur = LyricWord(cur.startMs, nx.word.endMs, (cur.text + nx.word.text))
                ends = nx.endsWord
            }
            out.add(cur.copy(text = cur.text.trim()))
            i++
        }
        // Safety net: if no whitespace boundaries were found at all the whole line collapses into
        // one "word" — worse than not merging, so hand back the unmerged spans.
        if (out.size == 1 && entries.size > 3) return entries.map { it.word.copy(text = it.word.text.trim()) }
        return out
    }

    private fun isBgSpan(attrs: String) =
        attrs.contains("""ttm:role="x-bg"""") || attrs.contains("""role="x-bg"""")

    private fun spanToWord(span: Node): LyricWord? {
        val begin = attr(span.attrs, "begin") ?: return null
        val text = flatText(span).trim()
        if (text.isEmpty()) return null
        val end = attr(span.attrs, "end")?.let { parseTime(it) } ?: (parseTime(begin) + 500)
        return LyricWord(parseTime(begin), end, text)
    }

    private fun parseTime(t: String): Long {
        val clean = t.trimEnd('s')
        val parts = clean.split(":").map { it.toDoubleOrNull() ?: 0.0 }
        return when (parts.size) {
            3 -> ((parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000).toLong()
            2 -> ((parts[0] * 60 + parts[1]) * 1000).toLong()
            else -> (parts[0] * 1000).toLong()
        }
    }

    // ── LRC parser ────────────────────────────────────────────────────────

    private fun parseLrc(lrc: String): List<LyricLine> {
        val tagRe = Regex("""\[(\d{1,2}):(\d{2})(?:[.:]([\d]{1,3}))?\]""")
        val out = mutableListOf<Pair<Long, String>>()
        for (raw in lrc.lines()) {
            val text = raw.replace(tagRe, "").trim()
            if (text.isEmpty()) continue
            for (m in tagRe.findAll(raw)) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                out.add((min * 60000 + sec * 1000 + frac) to text)
            }
        }
        out.sortBy { it.first }
        return out.mapIndexed { i, (startMs, text) ->
            val endMs = if (i + 1 < out.size) out[i + 1].first else startMs + 5000
            LyricLine(startMs, endMs, text, emptyList(), null)
        }
    }
}
