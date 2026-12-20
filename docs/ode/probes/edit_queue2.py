import pathlib

ROOT = pathlib.Path("/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/android/app/src/main/java/com/applemusicktv")
SRV = pathlib.Path("/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/server/src")

def read(p):
    return p.read_text()

def write(p, s):
    p.write_text(s)

def rep(p, old, new, count=1):
    s = read(p)
    assert s.count(old) == count, (str(p), old[:60], s.count(old))
    write(p, s.replace(old, new))
    print("OK", p.name, old[:44].replace(chr(10), " "))

def indent_of(line):
    return line[:len(line) - len(line.lstrip())]

def insert_after(p, needle, new_lines, count=1):
    lines = read(p).splitlines(keepends=True)
    idx = [i for i, l in enumerate(lines) if needle in l]
    assert len(idx) == count, (str(p), needle, idx)
    i = idx[0]
    ind = indent_of(lines[i])
    for j, nl in enumerate(new_lines):
        lines.insert(i + 1 + j, ind + nl)
    write(p, "".join(lines))
    print("INS", p.name, needle[:40])

# ---- Server: activate returns MUT for local sync ----
p = SRV / "routes/profiles.ts"
rep(p, "  activateProfile, deleteProfile, getActiveProfile,",
    "  activateProfile, deleteProfile, getActiveProfile, getProfile,")
rep(p, """profiles.post("/:id/activate", (c) => {
  const ok = activateProfile(c.req.param("id"));
  if (!ok) return c.json({ error: "not_found" }, 404);
  return c.json({ ok: true });
});""",
"""profiles.post("/:id/activate", (c) => {
  const id = c.req.param("id");
  const ok = activateProfile(id);
  if (!ok) return c.json({ error: "not_found" }, 404);
  const p = getProfile(id);
  // Hand the MUT back to the TV client (same LAN trust as the rest
  // of this API) so it can sync its local catalog token on switch.
  return c.json({ ok: true, mut: p?.type === "mut" ? p.mut : undefined });
});""")

# ---- Repository: activate syncs local MUT ----
p = ROOT / "data/repository/MusicRepository.kt"
rep(p, """    suspend fun activateProfile(id: String) {
        api.activateProfile(id)
        refreshProfiles()
    }""",
"""    suspend fun activateProfile(id: String) {
        val r = api.activateProfile(id)
        val mut = (r["mut"] as? String)?.takeIf { it.isNotBlank() }
        if (mut != null) mutPrefs.setMUT(mut)
        refreshProfiles()
    }""")

# ---- ProfileSwitcherViewModel: restart on activate + silent refresh ----
p = ROOT / "ui/viewmodel/ProfileSwitcherViewModel.kt"
rep(p, "import javax.inject.Inject",
    "import javax.inject.Inject\nimport android.content.Context\nimport android.content.Intent\nimport dagger.hilt.android.qualifiers.ApplicationContext")
rep(p, "    private val serverPrefs: ServerPreferences,",
    "    private val serverPrefs: ServerPreferences,\n    @ApplicationContext private val appCtx: Context,")
rep(p, "    fun refresh() {",
    "    fun refresh(silent: Boolean = false) {")
rep(p, "        _state.update { it.copy(loading = true, error = null) }",
    "        if (!silent) _state.update { it.copy(loading = true, error = null) }")
rep(p, """    fun activate(id: String) {
        viewModelScope.launch {
            runCatching { repo.activateProfile(id) }
            refresh()
        }
    }""",
"""    fun activate(id: String) {
        viewModelScope.launch {
            val ok = runCatching { repo.activateProfile(id) }.isSuccess
            if (ok) restartApp() else refresh()
        }
    }

    /** Profile switches restart the app clean into the persisted profile. */
    private fun restartApp() {
        val intent = appCtx.packageManager.getLaunchIntentForPackage(appCtx.packageName)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) }
        if (intent != null) {
            appCtx.startActivity(intent)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }""")

# ---- Dialog: silent poll + reserved status height (no jump) ----
p = ROOT / "ui/components/ProfileSwitcherDialog.kt"
rep(p, "            vm.refresh()\n            kotlinx.coroutines.delay(3000)",
    "            vm.refresh(silent = true)\n            kotlinx.coroutines.delay(3000)")
rep(p, """        if (s.profiles.any { it.type == "device" }) {
            Text("Device profile connected.", fontSize = 13.sp, color = Color(0xFF6BCB77))
        } else {
            Text("Waiting for phone sign-in...", fontSize = 12.sp, color = Color(0xFF888888))
        }""",
"""        Box(Modifier.fillMaxWidth().height(20.dp)) {
            if (s.profiles.any { it.type == "device" }) {
                Text("Device profile connected.", fontSize = 13.sp, color = Color(0xFF6BCB77))
            } else {
                Text("Waiting for phone sign-in...", fontSize = 12.sp, color = Color(0xFF888888))
            }
        }""")

# ---- PlayerViewModel: refresh profiles at start + standalone local file + download on FMT ----
p = ROOT / "ui/viewmodel/PlayerViewModel.kt"
lines = read(p).splitlines(keepends=True)
idx = [i for i, l in enumerate(lines) if "private var lastErrorKey" in l]
assert len(idx) == 1
lines.insert(idx[0], "    init { viewModelScope.launch { runCatching { repo.refreshProfiles() } } }\n\n")
write(p, "".join(lines))
print("OK PlayerVM init refresh")
insert_after(p, "_state.update { it.copy(servedCodec = served) }", [
    "if (served.isNotEmpty()) {",
    '    val ext = if (f?.sampleMimeType == "audio/eac3" || f?.sampleMimeType == "audio/eac3-joc") "m4a" else "flac"',
    "    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {",
    "        runCatching {",
    '            val dir = java.io.File(context.cacheDir, "lossless").apply { mkdirs() }',
    '            val out = java.io.File(dir, "${song.replace(Regex("[^A-Za-z0-9._-]"), "_")}.$ext")',
    "            if (!out.exists() || out.length() < 1_000_000) {",
    "                val conn = (java.net.URL(repo.streamUrl(song)).openConnection() as java.net.HttpURLConnection).apply {",
    "                    connectTimeout = 15000",
    "                    readTimeout = 300000",
    "                    val tok = mutPrefs.getMUT()",
    '                    if (tok.isNotEmpty()) setRequestProperty("X-Music-User-Token", tok)',
    "                }",
    "                conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }",
    "            }",
    "        }",
    "    }",
    "}",
])
insert_after(p, "private suspend fun buildStandaloneSource(song: Song)", [
    "// Offline lossless/Atmos: a cleared file fetched via the proxy earlier.",
    'for (ext in listOf("flac", "m4a")) {',
    '    val local = java.io.File(context.cacheDir, "lossless/${song.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}.$ext")',
    "    if (local.exists() && local.length() > 1_000_000) {",
    '        webServer.addLog("STANDALONE", "local lossless file ${local.name} for ${song.title}")',
    "        return DefaultMediaSourceFactory(context).createMediaSource(buildMediaItem(song, android.net.Uri.fromFile(local).toString()))",
    "    }",
    "}",
])

# ---- DevMenuViewModel: profile kind + accent ----
p = ROOT / "ui/viewmodel/DevMenuViewModel.kt"
rep(p, "import com.applemusicktv.data.AudioQualityPreferences",
    "import com.applemusicktv.data.AudioQualityPreferences\nimport com.applemusicktv.data.AccentStore\nimport com.applemusicktv.data.ProfilePreferences")
insert_after(p, "val atmosOn:", ['val activeProfileKind: String = "mut",', 'val accentLabel: String = "Apple Red",'])
rep(p, "    private val qualityPrefs: AudioQualityPreferences,",
    "    private val qualityPrefs: AudioQualityPreferences,\n    private val profilePrefs: ProfilePreferences,")
insert_after(p, "atmosOn        = qualityPrefs.isAtmos(),", [
    "activeProfileKind = profilePrefs.activeType.value,",
    "accentLabel = AccentStore.currentOption().label,",
])
rep(p, """    init {
        refresh()""",
"""    init {
        AccentStore.init(context)
        _state.update { it.copy(accentLabel = AccentStore.currentOption().label) }
        refresh()""")
rep(p, '        log("INFO", "Refreshing status...")',
    '        runCatching { repo.refreshProfiles() }\n        log("INFO", "Refreshing status...")')
rep(p, "mutSetAt = s.mutSetAt, standaloneMode = false)",
    "mutSetAt = s.mutSetAt, standaloneMode = false, activeProfileKind = profilePrefs.activeType.value)")
rep(p, 'log("OK", "Dolby Atmos ${if (on) "ON" else "OFF"} — needs device profile + next song")\n    }',
    'log("OK", "Dolby Atmos ${if (on) "ON" else "OFF"} — needs device profile + next song")\n    }\n\n    fun cycleAccent(dir: Int) {\n        val opts = AccentStore.options\n        val idx = opts.indexOfFirst { it.label == _state.value.accentLabel }\n        val next = opts[(idx + dir).coerceIn(0, opts.lastIndex)]\n        AccentStore.setOption(context, next)\n        _state.update { it.copy(accentLabel = next.label) }\n        log("OK", "Accent: ${next.label}")\n    }')

# ---- DevMenuScreen: grey quality toggles under MUT + accent stepper ----
p = ROOT / "ui/screens/DevMenuScreen.kt"
rep(p, "onToggle = { vm.toggleLossless() },",
    'onToggle = { vm.toggleLossless() }, enabled = state.activeProfileKind == "device",')
rep(p, "onToggle = { vm.toggleHiRes() },",
    'onToggle = { vm.toggleHiRes() }, enabled = state.activeProfileKind == "device",')
rep(p, "onToggle = { vm.toggleAtmos() },",
    'onToggle = { vm.toggleAtmos() }, enabled = state.activeProfileKind == "device",')
lines = read(p).splitlines(keepends=True)
idx = [i for i, l in enumerate(lines) if 'Text("Quality needs a device profile active' in l]
assert len(idx) == 1, idx
ind = indent_of(lines[idx[0]])
stepper = [
    ind + 'Stepper(\n',
    ind + '    label = "Accent color", value = state.accentLabel,\n',
    ind + '    sub = "Toggles, Now Playing and the nav-bar animation",\n',
    ind + '    onDec = { vm.cycleAccent(-1) }, onInc = { vm.cycleAccent(1) },\n',
    ind + ')\n',
]
for j, nl in enumerate(stepper):
    lines.insert(idx[0] + j, nl)
write(p, "".join(lines))
print("OK DevMenuScreen audio")

# Toggle accent color
p = ROOT / "ui/screens/DevMenuScreen.kt"
s = read(p)
assert s.count(".background(if (on) Color(0xFFFA233B) else Color(0xFF3A3A3C), RoundedCornerShape(50))") == 1
s = s.replace(".background(if (on) Color(0xFFFA233B) else Color(0xFF3A3A3C), RoundedCornerShape(50))",
    ".background(if (on) com.applemusicktv.data.AccentStore.currentColor() else Color(0xFF3A3A3C), RoundedCornerShape(50))")
write(p, s)
print("OK Toggle accent")

# EqBars accent
p = ROOT / "ui/components/TopNavBar.kt"
s = read(p)
assert s.count(".background(Color(0xFFFA233B))") == 1
s = s.replace(".background(Color(0xFFFA233B))", ".background(com.applemusicktv.data.AccentStore.currentColor())")
write(p, s)
print("OK EqBars accent")

# NowPlayingBar accent (progress + primary button)
p = ROOT / "ui/components/NowPlayingBar.kt"
s = read(p)
n = s.count("Color(0xFFFA233B)")
assert n == 2, n
s = s.replace("Color(0xFFFA233B)", "com.applemusicktv.data.AccentStore.currentColor()")
write(p, s)
print("OK NowPlayingBar accent x2")

# NowPlayingScreen sing pill + progress accent
p = ROOT / "ui/screens/NowPlayingScreen.kt"
s = read(p)
old1 = ".background(if (editing) Color(0xFFFF5C6E) else if (highlighted) Color(0xFFFF5269) else Color(0xFFFA233B))"
assert s.count(old1) == 1
s = s.replace(old1, ".background(if (editing) Color(0xFFFF5C6E) else if (highlighted) Color(0xFFFF5269) else com.applemusicktv.data.AccentStore.currentColor())")
old2 = ".fillMaxWidth(progress).fillMaxHeight().background(Color(0xFFFA233B))"
assert s.count(old2) == 1
s = s.replace(old2, ".fillMaxWidth(progress).fillMaxHeight().background(com.applemusicktv.data.AccentStore.currentColor())")
write(p, s)
print("OK NowPlayingScreen accent")

# AppShell: init accent store
p = ROOT / "ui/AppShell.kt"
lines = read(p).splitlines(keepends=True)
idx = [i for i, l in enumerate(lines) if "var showProfiles by remember" in l]
assert len(idx) == 1, idx
ind = indent_of(lines[idx[0]])
lines.insert(idx[0], ind + "val accentCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext\n")
lines.insert(idx[0] + 1, ind + "remember { com.applemusicktv.data.AccentStore.init(accentCtx) }\n")
write(p, "".join(lines))
print("OK AppShell accent init")
print("DONE (no build run)")
