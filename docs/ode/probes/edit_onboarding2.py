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

vm = ROOT / "ui/viewmodel/OnboardingViewModel.kt"
lines = read(vm).splitlines(keepends=True)
i = find_one(lines, "val hasDevice:")
lines.insert(i + 1, indent_of(lines[i]) + 'val serverBaseUrl: String = "",\n')
i = find_one(lines, "hasDevice = profilePrefs.profiles.value.any")
lines.insert(i + 1, indent_of(lines[i]) + "serverBaseUrl = serverPrefs.effectiveBaseUrl(),\n")
i = find_one(lines, "val hasDev = profilePrefs.profiles.value.any")
lines.insert(i, indent_of(lines[i]) + "runCatching { repo.refreshProfiles() }\n")
i = find_one(lines, "fun onDeviceProfileReady")
ind = indent_of(lines[i])
fn = [
    ind + "/** Re-check now after finishing the phone device sign-in page. */\n",
    ind + "fun checkDeviceNow() {\n",
    ind + "    viewModelScope.launch {\n",
    ind + "        runCatching { repo.refreshProfiles() }\n",
    ind + '        val hasDev = profilePrefs.profiles.value.any { it.type == "device" }\n',
    ind + "        _state.update { it.copy(hasDevice = hasDev) }\n",
    ind + "        if (hasDev) next()\n",
    ind + "    }\n",
    ind + "}\n",
    "\n",
]
for j, nl in enumerate(fn):
    lines.insert(i + j, nl)
write(vm, "".join(lines))
print("OK OnboardingViewModel v2")

sc = ROOT / "ui/screens/OnboardingScreen.kt"
lines = read(sc).splitlines(keepends=True)
# remove DeviceLoginForm import
i = find_one(lines, "import com.applemusicktv.ui.components.DeviceLoginForm")
del lines[i]
# remove showDeviceLogin var
i = find_one(lines, "var showDeviceLogin by remember")
del lines[i]
# remove old button + dialog block
s = find_one(lines, "Use device sign-in (Lossless/Atmos)")
ind = indent_of(lines[s])
e = None
for k in range(s + 1, len(lines)):
    if lines[k].strip() == "}" and indent_of(lines[k]) == ind:
        e = k
        break
assert e is not None
del lines[s:e + 1]
print("removed old device button block", e - s + 1, "lines")
# insert new area after the Sign-in-on-this-TV button
i = find_one(lines, 'OnbButton("Sign in on this TV instead"')
ind = indent_of(lines[i])
area = [
    ind + "Spacer(Modifier.height(18.dp))\n",
    ind + 'Text("Or sign in with device (phone page)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)\n',
    ind + "Spacer(Modifier.height(6.dp))\n",
    ind + "Text(\n",
    ind + '    "Open this address on your phone and sign in there with the spare Apple Account:\\n" +\n',
    ind + '        "${s.serverBaseUrl}device-login.html\\n" +\n',
    ind + '        "Password + 2FA happen on the phone. This enables Lossless, Hi-Res and Dolby Atmos. " +\n',
    ind + '        "The MUT sign-in above stays as your fallback.",\n',
    ind + "    fontSize = 13.sp, color = Color(0xFF888888), lineHeight = 18.sp,\n",
    ind + ")\n",
    ind + "Spacer(Modifier.height(10.dp))\n",
    ind + 'OnbButton("I\'ve signed in - continue", onClick = { vm.checkDeviceNow() })\n',
]
for j, nl in enumerate(area):
    lines.insert(i + 1 + j, nl)
write(sc, "".join(lines))
print("OK OnboardingScreen device area")
print("DONE")
