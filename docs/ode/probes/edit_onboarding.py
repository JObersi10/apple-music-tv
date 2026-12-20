import pathlib

ROOT = pathlib.Path("/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/android/app/src/main/java/com/applemusicktv")

def read(p):
    return p.read_text()

def write(p, s):
    p.write_text(s)

def find_one(lines, needle):
    idx = [i for i, l in enumerate(lines) if needle in l]
    assert len(idx) == 1, (needle, idx)
    return idx[0]

def indent_of(line):
    return line[:len(line) - len(line.lstrip())]

def insert_after(p, needle, new_lines):
    lines = read(p).splitlines(keepends=True)
    i = find_one(lines, needle)
    ind = indent_of(lines[i])
    for j, nl in enumerate(new_lines):
        lines.insert(i + 1 + j, ind + nl)
    write(p, "".join(lines))
    print("OK", p.name, needle[:40])

vm = ROOT / "ui/viewmodel/OnboardingViewModel.kt"
insert_after(vm, "import com.applemusicktv.data.MutPreferences",
    ["import com.applemusicktv.data.ProfilePreferences\n"])
insert_after(vm, "private val mutPrefs: MutPreferences,",
    ["private val profilePrefs: ProfilePreferences,\n"])
insert_after(vm, "val hasMut:",
    ["val hasDevice:    Boolean      = false,\n"])
insert_after(vm, "hasMut = mutPrefs.hasMUT(),",
    ['hasDevice = profilePrefs.profiles.value.any { it.type == "device" },\n'])
insert_after(vm, "var sawTokenOnEntry: Boolean? = null",
    ["var sawDeviceOnEntry: Boolean? = null\n"])
insert_after(vm, "if (has != _state.value.hasMut)",
    [
        'val hasDev = profilePrefs.profiles.value.any { it.type == "device" }\n',
        "if (hasDev != _state.value.hasDevice) _state.update { it.copy(hasDevice = hasDev) }\n",
        "if (sawDeviceOnEntry == null) sawDeviceOnEntry = hasDev\n",
        "if (hasDev && sawDeviceOnEntry == false) { next(); return@launch }\n",
    ])
lines = read(vm).splitlines(keepends=True)
i = find_one(lines, "fun signInWithToken")
ind = indent_of(lines[i])
newfn = [
    ind + "/** Device profile appeared (device sign-in) - advance like a landed token. */\n",
    ind + "fun onDeviceProfileReady() { _state.update { it.copy(hasDevice = true) }; next() }\n",
    "\n",
]
for j, nl in enumerate(newfn):
    lines.insert(i + j, nl)
write(vm, "".join(lines))
print("OK OnboardingViewModel")

sc = ROOT / "ui/screens/OnboardingScreen.kt"
insert_after(sc, "import com.applemusicktv.ui.viewmodel.OnboardingViewModel",
    ["import com.applemusicktv.ui.components.DeviceLoginForm\n"])
insert_after(sc, "var showSignInWarn by remember",
    ["var showDeviceLogin by remember { mutableStateOf(false) }\n"])
insert_after(sc, 'OnbButton("Sign in on this TV instead"',
    [
        'OnbButton("Use device sign-in (Lossless/Atmos)", onClick = { showDeviceLogin = true })\n',
        "if (showDeviceLogin) {\n",
        "    androidx.compose.ui.window.Dialog(onDismissRequest = { showDeviceLogin = false }) {\n",
        "        DeviceLoginForm(onDone = { showDeviceLogin = false; vm.onDeviceProfileReady() })\n",
        "    }\n",
        "}\n",
    ])
print("ALL ONBOARDING EDITS DONE")
