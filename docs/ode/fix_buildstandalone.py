import pathlib

P = pathlib.Path(__file__).resolve().parents[2] / "android/app/src/main/java/com/applemusicktv/ui/viewmodel/PlayerViewModel.kt"
lines = P.read_text().splitlines()
start = next(i for i, l in enumerate(lines) if "private suspend fun buildStandaloneSource" in l)
end = next(i for i, l in enumerate(lines) if "val drmCallback =" in l)
new = '''    private suspend fun buildStandaloneSource(song: Song): androidx.media3.exoplayer.source.MediaSource? {
        // Offline lossless/Atmos: a cleared file fetched via the proxy earlier.
        for (ext in listOf("flac", "m4a")) {
            val local = java.io.File(context.cacheDir, "lossless/${song.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}.$ext")
            if (local.exists() && local.length() > 1_000_000) {
                webServer.addLog("STANDALONE", "local lossless file ${local.name} for ${song.title}")
                return DefaultMediaSourceFactory(context).createMediaSource(buildMediaItem(song, android.net.Uri.fromFile(local).toString()))
            }
        }
        @Suppress("ConstantConditionIf")
        if (DECRYPT_IN_APP) {
            val clear = buildDecryptedStandaloneSource(song)
            if (clear != null) return clear
            val catId = resolveCatalogCopyId(song)
            if (catId != null && catId != song.id) {
                webServer.addLog("AMCENC", "decrypt failed for ${song.title} — using catalog copy $catId")
                buildDecryptedStandaloneSource(song.copy(id = catId))?.let { return it }
            }
            Log.w("AMCENC", "in-app decrypt failed, falling back to MediaDrm path")
        }
        return try {
            val bearer = appleClient.getBearer()
            val mut = mutPrefs.getMUT()
            if (bearer.isEmpty() || mut.isEmpty()) {
                Log.e("AMSA", "standalone null: bearer=${bearer.length} mut=${mut.length} (need both) song=${song.id}")
                return null
            }
            val wb = appleClient.getWebPlayback(song.id, bearer, mut)
            Log.i("AMSA", "standalone webPlayback ok song=${song.id} hlsUrl=${wb.hlsUrl.take(60)} direct=${wb.direct}")
            if (wb.direct) {
                return DefaultMediaSourceFactory(context).createMediaSource(buildMediaItem(song, wb.hlsUrl))
            }
            val playlistUri = try {
                val f = java.io.File(context.cacheDir, "standalone_${song.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}.m3u8")
                f.writeText(appleClient.rewritePlaylistForExo(wb.hlsText, wb.hlsUrl))
                android.net.Uri.fromFile(f).toString()
            } catch (e: Exception) {
                Log.w("PlayerVM", "Playlist rewrite failed, using raw URL: ${e.message}")
                wb.hlsUrl
            }
            @Suppress("ConstantConditionIf")
            if (PROBE_INIT_SEGMENT) appleClient.probeInitSegment(wb.hlsText, wb.hlsUrl, bearer, mut)
            @Suppress("ConstantConditionIf")
            if (PROBE_CDM_KEY && wb.keyUri != null) probeCdmKey(wb.adamId, wb.keyUri, bearer, mut)
'''.splitlines()
lines = lines[:start] + new + lines[end:]
P.write_text("\n".join(lines) + "\n")
print("reconstructed buildStandaloneSource head")
