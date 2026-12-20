import pathlib

ROOT = pathlib.Path("/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/android/app/src/main/java/com/applemusicktv")

def read(p):
    return p.read_text()

def write(p, s):
    p.write_text(s)

def rep(p, old, new, count=1):
    s = read(p)
    assert s.count(old) == count, (str(p), old[:60], s.count(old))
    write(p, s.replace(old, new))
    print("OK", p.name, old[:40].replace(chr(10), " "))

def insert_after_line_containing(p, needle, new_lines):
    lines = read(p).splitlines(keepends=True)
    idx = [i for i, l in enumerate(lines) if needle in l]
    assert len(idx) == 1, (str(p), needle, idx)
    i = idx[0]
    for j, nl in enumerate(new_lines):
        lines.insert(i + 1 + j, nl)
    write(p, "".join(lines))
    print("INS", p.name, needle[:40])

# TopNavBar: param + account button after tabs loop
p = ROOT / "ui/components/TopNavBar.kt"
rep(p, "    forceVisible: Boolean = false,\n    modifier: Modifier = Modifier,",
    "    forceVisible: Boolean = false,\n    onAccountClick: (() -> Unit)? = null,\n    modifier: Modifier = Modifier,")
lines = read(p).splitlines(keepends=True)
eq = [i for i, l in enumerate(lines) if "EqBars(beatAnalyzer)" in l]
assert len(eq) == 1
i = eq[0]
indent = lines[i][:len(lines[i]) - len(lines[i].lstrip())]
btn = [
    indent + "if (onAccountClick != null) {\n",
    indent + "    Box(\n",
    indent + "        Modifier.clip(RoundedCornerShape(50))\n",
    indent + "            .clickable { onAccountClick() }\n",
    indent + "            .padding(horizontal = 16.dp, vertical = 7.dp),\n",
    indent + ") {\n",
    indent + "        Icon(Glyph.PERSON, size = 18.dp, color = Color(0xFFCCCCCC))\n",
    indent + "    }\n",
    indent + "}\n",
]
# EqBars line is inside if(tab==NowPlaying); its block closes 3 lines later:
# if-close, Box-content-close, forEach-close. Insert after forEach-close (i+3).
for j, nl in enumerate(btn):
    lines.insert(i + 4 + j, nl)
write(p, "".join(lines))
print("OK TopNavBar account button")

# AppShell: state + TopNavBar param + dialog host
p = ROOT / "ui/AppShell.kt"
rep(p, "    var selectedTab   by remember { mutableStateOf(TopNavTab.ListenNow) }",
    "    var selectedTab   by remember { mutableStateOf(TopNavTab.ListenNow) }\n    var showProfiles by remember { mutableStateOf(false) }\n    if (showProfiles) com.applemusicktv.ui.components.ProfileSwitcherDialog(onDismiss = { showProfiles = false })")
rep(p, "                forceVisible = navRevealed,",
    "                forceVisible = navRevealed,\n                onAccountClick = { showProfiles = true },")

# DevMenuScreen: category, Audio Quality pane, account dialog host
p = ROOT / "ui/screens/DevMenuScreen.kt"
rep(p, 'listOf("Playback", "Lyrics", "Now Playing", "Audio & Sync", "System", "Developer", "Logs")',
    'listOf("Playback", "Lyrics", "Now Playing", "Audio & Sync", "System", "Developer", "Logs", "Audio Quality")')
insert_after_line_containing(p, "var showSignIn by remember", [
    "            var showProfiles by remember { mutableStateOf(false) }\n",
    "            if (showProfiles) com.applemusicktv.ui.components.ProfileSwitcherDialog(onDismiss = { showProfiles = false })\n",
])
rep(p, 'ActionBtn("Sign In", Color(0xFF1A2233), small = true) { showSignIn = true }',
    'ActionBtn("Switch / Add Account", Color(0xFF1A2233), small = true) { showProfiles = true }\n                    ActionBtn("Sign In", Color(0xFF1A2233), small = true) { showSignIn = true }')
audio_pane = [
    '          if (cat == "Audio Quality") {\n',
    '            SectionLabel("Audio Quality")\n',
    '            Toggle(\n',
    '                label = "Lossless (ALAC)", on = state.losslessOn,\n',
    '                sub = if (state.losslessOn) "Server streams ALAC when available (device profile required)" else "Off — standard AAC streaming",\n',
    '                onToggle = { vm.toggleLossless() },\n',
    '            )\n',
    '            Toggle(\n',
    '                label = "Hi-Res lossless", on = state.hiResOn,\n',
    '                sub = if (state.hiResOn) "Prefer 192 kHz / 24-bit ALAC when the track offers it" else "Off — cap at CD-quality ALAC",\n',
    '                onToggle = { vm.toggleHiRes() },\n',
    '            )\n',
    '            Toggle(\n',
    '                label = "Dolby Atmos", on = state.atmosOn,\n',
    '                sub = if (state.atmosOn) "Prefer Atmos (EC-3) renditions; falls back to lossless/AAC" else "Off — no Atmos renditions requested",\n',
    '                onToggle = { vm.toggleAtmos() },\n',
    '            )\n',
    '            Text("Quality needs a device profile active (account switcher, top bar) and the PC server. " +\n',
    '                "MUT profiles and quality-off always use the classic AAC path.",\n',
    '                fontSize = 12.sp, color = Color(0xFF777777))\n',
    '          }\n',
]
# Insert BEFORE the Logs block (not inside it)
lines = read(p).splitlines(keepends=True)
logs_idx = [i for i, l in enumerate(lines) if 'if (cat == "Logs")' in l]
assert len(logs_idx) == 1, logs_idx
for j, nl in enumerate(audio_pane):
    lines.insert(logs_idx[0] + j, nl)
write(p, "".join(lines))
print("OK Audio Quality pane before Logs")

# NowPlayingScreen badge after LIVE badge block
p = ROOT / "ui/screens/NowPlayingScreen.kt"
lines = read(p).splitlines(keepends=True)
live = [i for i, l in enumerate(lines) if 'Text("LIVE"' in l]
assert len(live) == 1, live
i = live[0]
indent = lines[i][:len(lines[i]) - len(lines[i].lstrip())]
badge = [
    indent + "if (state.servedCodec.isNotEmpty()) {\n",
    indent + "    Text(state.servedCodec.uppercase(), color = Color.White, fontSize = 11.sp,\n",
    indent + "        fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp,\n",
    indent + "        modifier = Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(4.dp))\n",
    indent + "            .background(Color(0xFF2C2C2E)).padding(horizontal = 9.dp, vertical = 3.dp))\n",
    indent + "}\n",
]
# LIVE block: Text line, then closing brace of Row, then closing brace of if.
for j, nl in enumerate(badge):
    lines.insert(i + 3 + j, nl)
write(p, "".join(lines))
print("OK NowPlaying badge")
print("ALL EDITS DONE")
