import pathlib

p = pathlib.Path("/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/android/app/src/main/java/com/applemusicktv/ui/viewmodel/PlayerViewModel.kt")
lines = p.read_text().splitlines(keepends=True)
idx = [i for i, l in enumerate(lines) if "if (served.isNotEmpty())" in l]
assert len(idx) == 1, idx
i = idx[0]
bad = lines[i]
assert "webServer.addLog(" in bad, "mega line does not contain addLog tail"
tail = bad[bad.index("webServer.addLog("):]
ind = "                "
block = [
    ind + "if (served.isNotEmpty()) {\n",
    ind + '    val ext = if (f?.sampleMimeType == "audio/eac3" || f?.sampleMimeType == "audio/eac3-joc") "m4a" else "flac"\n',
    ind + "    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {\n",
    ind + "        runCatching {\n",
    ind + '            val dir = java.io.File(context.cacheDir, "lossless").apply { mkdirs() }\n',
    ind + '            val out = java.io.File(dir, "${song.replace(Regex("[^A-Za-z0-9._-]"), "_")}.$ext")\n',
    ind + "            if (!out.exists() || out.length() < 1_000_000) {\n",
    ind + "                val conn = (java.net.URL(repo.streamUrl(song)).openConnection() as java.net.HttpURLConnection).apply {\n",
    ind + "                    connectTimeout = 15000\n",
    ind + "                    readTimeout = 300000\n",
    ind + "                    val tok = mutPrefs.getMUT()\n",
    ind + '                    if (tok.isNotEmpty()) setRequestProperty("X-Music-User-Token", tok)\n',
    ind + "                }\n",
    ind + "                conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }\n",
    ind + "            }\n",
    ind + "        }\n",
    ind + "    }\n",
    ind + "}\n",
    ind + tail,
]
lines[i:i + 1] = block
p.write_text("".join(lines))
print("fixed FMT block at line", i + 1)
