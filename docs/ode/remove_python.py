import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]

def edit(rel, fn):
    p = ROOT / rel
    s = p.read_text()
    s2 = fn(s)
    assert s2 != s, rel
    p.write_text(s2)
    print("edited", rel)

def root_gradle(s):
    return "\n".join(l for l in s.splitlines() if "com.chaquo.python" not in l) + "\n"

def app_gradle(s):
    lines = s.splitlines()
    out = []
    skip = False
    for l in lines:
        if l.startswith("chaquopy {"):
            skip = True
        if skip:
            if l.strip() == "}" and "pip" not in l and "defaultConfig" not in l and "install" not in l:
                # crude: chaquopy block is last in file; stop skipping at its final close (EOF)
                pass
            continue
        if 'id("com.chaquo.python")' in l:
            continue
        l = l.replace("minSdk = 24 // Chaquopy 17 floor (was 23; drops Android 6.0 only)", "minSdk = 23")
        l = l.replace('listOf("arm64-v8a", "x86_64")', 'listOf("arm64-v8a", "armeabi-v7a")')
        out.append(l)
    return "\n".join(out) + "\n"

def player_vm(s):
    s = s.replace("    private val hiroBridge: com.applemusicktv.data.HiroBridge,\n", "")
    old_use = """    private fun useStandalone() =
        !serverPrefs.serverReachable ||
        (standalonePrefs.rawEnabled() && (!standalonePrefs.qualityOverrideActive() || hiroBridge.hasSession()))"""
    s = s.replace(old_use, "    private fun useStandalone() = standalonePrefs.isEnabled() || !serverPrefs.serverReachable")
    i = s.index("        val hq = standalonePrefs.requestedQuality()")
    j = s.index("        @Suppress(\"ConstantConditionIf\")", i)
    s = s[:i] + s[j:]
    return s

def dev_vm(s):
    s = s.replace("    private val hiroBridge: com.applemusicktv.data.HiroBridge,\n", "")
    i = s.index("    fun provisionHiro()")
    j = s.index("\n    fun ", i + 10)
    s = s[:i] + s[j + 1:]
    return s

def dev_screen(s):
    return "\n".join(l for l in s.splitlines() if "provisionHiro" not in l) + "\n"

edit("android/build.gradle.kts", root_gradle)
edit("android/app/build.gradle.kts", app_gradle)
edit("android/app/src/main/java/com/applemusicktv/ui/viewmodel/PlayerViewModel.kt", player_vm)
edit("android/app/src/main/java/com/applemusicktv/ui/viewmodel/DevMenuViewModel.kt", dev_vm)
edit("android/app/src/main/java/com/applemusicktv/ui/screens/DevMenuScreen.kt", dev_screen)
print("DONE")
