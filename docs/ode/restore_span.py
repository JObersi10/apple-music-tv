import pathlib, subprocess

ROOT = pathlib.Path(__file__).resolve().parents[2]
P = ROOT / "android/app/src/main/java/com/applemusicktv/ui/viewmodel/PlayerViewModel.kt"
head = subprocess.check_output(
    ["git", "-C", str(ROOT), "show",
     "HEAD:android/app/src/main/java/com/applemusicktv/ui/viewmodel/PlayerViewModel.kt"],
    text=True).splitlines()

def span(lines):
    s = next(i for i, l in enumerate(lines)
             if "Widevine media source for on-device playback" in l) - 1
    e = next(i for i, l in enumerate(lines)
             if "Path 1 milestone probe: derive" in l) - 1
    return s, e

hs, he = span(head)
seg = head[hs:he]
# Re-add the local lossless/Atmos cache check at the top of buildStandaloneSource.
fi = next(i for i, l in enumerate(seg) if "private suspend fun buildStandaloneSource" in l)
local = '''        // Offline lossless/Atmos: a cleared file fetched via the proxy earlier.
        for (ext in listOf("flac", "m4a")) {
            val local = java.io.File(context.cacheDir, "lossless/${song.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}.$ext")
            if (local.exists() && local.length() > 1_000_000) {
                webServer.addLog("STANDALONE", "local lossless file ${local.name} for ${song.title}")
                return DefaultMediaSourceFactory(context).createMediaSource(buildMediaItem(song, android.net.Uri.fromFile(local).toString()))
            }
        }'''.splitlines()
seg = seg[:fi + 1] + local + seg[fi + 1:]

cur = P.read_text().splitlines()
cs, ce = span(cur)
cur = cur[:cs] + seg + cur[ce:]
P.write_text("\n".join(cur) + "\n")
print("restored span from HEAD (+local lossless check)")
