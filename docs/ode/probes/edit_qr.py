import pathlib

ROOT = pathlib.Path("/Users/jobersi10/Documents/Claude/Projects/Apple Music TV/android/app/src/main/java/com/applemusicktv")

def read(p):
    return p.read_text()

def write(p, s):
    p.write_text(s)

def indent_of(line):
    return line[:len(line) - len(line.lstrip())]

# --- ProfileSwitcherDialog: QR block + manual form back as secondary ---
p = ROOT / "ui/components/ProfileSwitcherDialog.kt"
s = read(p)
if "import androidx.compose.foundation.Canvas" not in s:
    s = s.replace("import androidx.compose.foundation.background",
        "import androidx.compose.foundation.Canvas\nimport androidx.compose.foundation.background")
if "import com.applemusicktv.util.QrCode" not in s:
    s = s.replace("import com.applemusicktv.ui.viewmodel.ProfileSwitcherViewModel",
        "import com.applemusicktv.ui.viewmodel.ProfileSwitcherViewModel\nimport com.applemusicktv.util.QrCode")

qr_block = '''
@Composable
private fun UrlQrCode(url: String, sizeDp: Int = 180) {
    val matrix = remember(url) { url.takeIf { it.isNotBlank() }?.let { QrCode.encode(it) } }
    if (matrix != null) {
        Box(
            Modifier.size(sizeDp.dp)
                .background(Color.White, RoundedCornerShape(10.dp))
                .padding(24.dp),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val n = matrix.size
                val cell = size.minDimension / n
                for (r in 0 until n) for (c in 0 until n) {
                    if (!matrix[r][c]) continue
                    drawRect(
                        color = Color.Black,
                        topLeft = androidx.compose.ui.geometry.Offset(c * cell, r * cell),
                        size = androidx.compose.ui.geometry.Size(cell + 0.5f, cell + 0.5f),
                    )
                }
            }
        }
    }
}

'''
anchor = "@Composable\nprivate fun PhoneDeviceLoginInfo("
assert s.count(anchor) == 1
s = s.replace(anchor, qr_block + anchor)

# QR inside PhoneDeviceLoginInfo, after the URL text
old_url = '            s.serverBaseUrl + "api/profiles/device-login.html",'
assert s.count(old_url) == 1
s = s.replace(old_url, old_url + '\n        UrlQrCode(s.serverBaseUrl + "api/profiles/device-login.html")')

# Manual typing form restored as a secondary option in the dialog
manual_fn = '''
/** Manual TV typing fallback for device sign-in (phone page is preferred). */
@Composable
fun DeviceLoginForm(
    vm: ProfileSwitcherViewModel = hiltViewModel(),
    onDone: () -> Unit = {},
) {
    val s by vm.state.collectAsState()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    LaunchedEffect(s.loginState) {
        if (s.loginState == "done") onDone()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DialogTextField(email, { email = it }, "Apple ID email")
        if (s.loginState != "waiting_code" && s.loginState != "starting") {
            DialogTextField(password, { password = it }, "Password", password = true)
        }
        when (s.loginState) {
            "starting" -> Text("Signing in...", fontSize = 13.sp, color = Color(0xFFCCCCCC))
            "waiting_code" -> {
                Text("Enter the 6-digit code from your Apple devices:", fontSize = 13.sp, color = Color.White)
                DialogTextField(code, { code = it }, "123456")
                DialogButton("Submit code", true) { vm.submitCode(code) }
            }
            "failed" -> {
                Text("Sign-in failed. Stop and check the account in a browser before retrying.", fontSize = 12.sp, color = Color(0xFFFF6B6B))
                DialogButton("Try again", false) { vm.clearLogin() }
            }
            "done" -> Text("Signed in.", fontSize = 13.sp, color = Color(0xFF6BCB77))
            else -> DialogButton("Sign in", true) {
                if (email.isNotBlank() && password.isNotEmpty()) {
                    vm.startDeviceLogin(email, password)
                }
            }
        }
        if (s.loginOutput.isNotBlank()) {
            Text(s.loginOutput.takeLast(500), fontSize = 10.sp, color = Color(0xFF777777), fontFamily = FontFamily.Monospace, maxLines = 6)
        }
    }
}

'''
anchor2 = "@Composable\nfun ProfileSwitcherDialog("
assert s.count(anchor2) == 1
s = s.replace(anchor2, manual_fn + anchor2)

# Toggle manual form under the phone info in the dialog body
old = "                PhoneDeviceLoginInfo(vm = vm)"
assert s.count(old) == 1
new = ("                PhoneDeviceLoginInfo(vm = vm)\n"
       "                DialogButton(if (showManual) \"Hide manual sign-in\" else \"Type on this TV instead\", false) { showManual = !showManual }\n"
       "                if (showManual) DeviceLoginForm(vm = vm)")
s = s.replace(old, new)
old2 = '    var mode by remember { mutableStateOf("device") }'
assert s.count(old2) == 1
s = s.replace(old2, old2 + '\n    var showManual by remember { mutableStateOf(false) }')
write(p, s)
print("OK ProfileSwitcherDialog QR+manual")

# --- Onboarding: QR under the device-login URL text ---
p = ROOT / "ui/screens/OnboardingScreen.kt"
lines = read(p).splitlines(keepends=True)
idx = [i for i, l in enumerate(lines) if "device-login.html" in l and "Text(" not in l]
assert idx, "device url line not found"
# the URL is inside the Text(...) block; find the closing of that Text call:
# insert after the line containing the fontSize line following the url line
i = idx[0]
ins = None
for k in range(i, min(i + 6, len(lines))):
    if "fontSize = 13.sp" in lines[k]:
        ins = k + 2  # after the closing paren line of Text(...)
        break
assert ins is not None, "text block end not found"
ind = indent_of(lines[i])
qr_lines = [
    ind + "Spacer(Modifier.height(12.dp))\n",
    ind + "val deviceUrl = s.serverBaseUrl + \"api/profiles/device-login.html\"\n",
    ind + "val deviceMatrix = remember(deviceUrl) { deviceUrl.takeIf { it.isNotBlank() }?.let { com.applemusicktv.util.QrCode.encode(it) } }\n",
    ind + "if (deviceMatrix != null) {\n",
    ind + "    Box(\n",
    ind + "        Modifier.size(180.dp).background(Color.White, RoundedCornerShape(10.dp)).padding(24.dp),\n",
    ind + "    ) {\n",
    ind + "        Canvas(Modifier.fillMaxSize()) {\n",
    ind + "            val n = deviceMatrix.size\n",
    ind + "            val cell = size.minDimension / n\n",
    ind + "            for (r in 0 until n) for (c in 0 until n) {\n",
    ind + "                if (!deviceMatrix[r][c]) continue\n",
    ind + "                drawRect(\n",
    ind + "                    color = Color.Black,\n",
    ind + "                    topLeft = androidx.compose.ui.geometry.Offset(c * cell, r * cell),\n",
    ind + "                    size = androidx.compose.ui.geometry.Size(cell + 0.5f, cell + 0.5f),\n",
    ind + "                )\n",
    ind + "            }\n",
    ind + "        }\n",
    ind + "    }\n",
    ind + "}\n",
]
for j, nl in enumerate(qr_lines):
    lines.insert(ins + j, nl)
write(p, "".join(lines))
print("OK Onboarding QR")
print("DONE (no build run)")
