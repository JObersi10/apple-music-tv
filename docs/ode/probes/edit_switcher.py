import pathlib, re

ROOT = pathlib.Path("/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/android/app/src/main/java/com/applemusicktv")

# --- ProfileSwitcherDialog: replace DialogTextField + DeviceLoginForm ---
p = ROOT / "ui/components/ProfileSwitcherDialog.kt"
s = p.read_text()

new_field = '''@Composable
private fun DialogTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    password: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf(false) }
    val focusReq = remember { FocusRequester() }
    androidx.activity.compose.BackHandler(enabled = editing) { editing = false }
    LaunchedEffect(editing) {
        if (editing) {
            kotlinx.coroutines.delay(80)
            runCatching { focusReq.requestFocus() }
        }
    }
    Box(
        modifier
            .background(Color(0xFF0D0D0D), RoundedCornerShape(6.dp))
            .clickable(enabled = !editing) { editing = true }
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = editing,
            singleLine = true,
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = TextStyle(color = Color.White, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(Color(0xFFFA233B)),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { editing = false }),
            modifier = Modifier.fillMaxWidth().focusRequester(focusReq),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(if (editing) hint else "$hint - press OK to type", fontSize = 13.sp, color = Color(0xFF555555))
                }
                inner()
            },
        )
    }
}

'''
start = s.index("private fun DialogTextField(")
start = s.rindex("@Composable", 0, start)
end = s.index("@Composable\nprivate fun DialogButton(")
s = s[:start] + new_field + s[end:]

phone_info = '''@Composable
private fun PhoneDeviceLoginInfo(vm: ProfileSwitcherViewModel) {
    val s by vm.state.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            vm.refresh()
            kotlinx.coroutines.delay(3000)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Open this address on your phone (same Wi-Fi) and sign in there. " +
                "Password + 2FA happen on the phone - nothing to type on this TV.",
            fontSize = 12.sp, color = Color(0xFF999999),
        )
        Text(
            s.serverBaseUrl + "api/profiles/device-login.html",
            fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White,
            fontFamily = FontFamily.Monospace,
        )
        if (s.profiles.any { it.type == "device" }) {
            Text("Device profile connected.", fontSize = 13.sp, color = Color(0xFF6BCB77))
        } else {
            Text("Waiting for phone sign-in...", fontSize = 12.sp, color = Color(0xFF888888))
        }
    }
}

'''
start = s.index("/** Email/password + 2FA form driving the server-side device login job. */")
end = s.index("@Composable\nfun ProfileSwitcherDialog(")
s = s[:start] + phone_info + s[end:]
assert s.count("DeviceLoginForm(vm = vm)") == 1
s = s.replace("DeviceLoginForm(vm = vm)", "PhoneDeviceLoginInfo(vm = vm)")
p.write_text(s)
print("OK ProfileSwitcherDialog")

# --- ProfileSwitcherViewModel: serverBaseUrl state ---
p = ROOT / "ui/viewmodel/ProfileSwitcherViewModel.kt"
s = p.read_text()
assert s.count("import com.applemusicktv.data.ProfilePreferences") == 1
s = s.replace("import com.applemusicktv.data.ProfilePreferences",
    "import com.applemusicktv.data.ProfilePreferences\nimport com.applemusicktv.data.ServerPreferences")
assert s.count("    val loginState: String = \"\",") == 1
s = s.replace("    val loginState: String = \"\",",
    "    val serverBaseUrl: String = \"http://127.0.0.1:3000/\",\n    val loginState: String = \"\",")
assert s.count("    private val profilePrefs: ProfilePreferences,") == 1
s = s.replace("    private val profilePrefs: ProfilePreferences,",
    "    private val profilePrefs: ProfilePreferences,\n    private val serverPrefs: ServerPreferences,")
assert s.count("            activeId = profilePrefs.activeId.value,") == 1
s = s.replace("            activeId = profilePrefs.activeId.value,",
    "            activeId = profilePrefs.activeId.value,\n            serverBaseUrl = serverPrefs.effectiveBaseUrl(),")
p.write_text(s)
print("OK ProfileSwitcherViewModel")

# --- DevMenuScreen: remove Switch/Add Account button + dialog host ---
p = ROOT / "ui/screens/DevMenuScreen.kt"
lines = p.read_text().splitlines(keepends=True)
out = []
for l in lines:
    if 'ActionBtn("Switch / Add Account"' in l:
        continue
    if "var showProfiles by remember" in l:
        continue
    if "if (showProfiles) com.applemusicktv.ui.components.ProfileSwitcherDialog" in l:
        continue
    out.append(l)
p.write_text("".join(out))
print("OK DevMenuScreen cleanup")
print("DONE")
