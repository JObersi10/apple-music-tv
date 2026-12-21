package com.applemusicktv.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Text
import com.applemusicktv.ui.viewmodel.ProfileSwitcherViewModel
import com.applemusicktv.data.ProfileMirror
import com.applemusicktv.util.QrCode

private fun pillBg(active: Boolean) =
    if (active) com.applemusicktv.data.AccentStore.currentColor() else Color(0xFF2C2C2E)
private fun pillFg(active: Boolean) = if (active) Color.White else Color(0xFFCCCCCC)

@Composable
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
            cursorBrush = SolidColor(com.applemusicktv.data.AccentStore.currentColor()),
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

@Composable
private fun DialogButton(
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by androidx.compose.animation.core.animateFloatAsState(
        if (focused) 1.05f else 1f, label = "profileBtnScale",
    )
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(50))
            .background(if (focused && !primary) Color(0xFF3A3A3C) else pillBg(primary))
            .then(
                if (focused) Modifier.border(
                    androidx.compose.foundation.BorderStroke(2.dp, Color.White.copy(alpha = 0.7f)),
                    RoundedCornerShape(50),
                ) else Modifier,
            )
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 7.dp),
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = pillFg(primary))
    }
}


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

@Composable
private fun PhoneDeviceLoginInfo(vm: ProfileSwitcherViewModel) {
    val s by vm.state.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            vm.refresh(silent = true)
            kotlinx.coroutines.delay(3000)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Glyph.KEY_ICLOUD, size = 18.dp, color = Color.White)
            Text("Native sign-in", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
        Text(
            "Open this address on your phone (same Wi-Fi) and sign in there natively. " +
                "Password + 2FA happen on the phone - nothing to type on this TV, no PC needed. " +
                "MUT profiles above are unchanged.",
            fontSize = 12.sp, color = Color(0xFF999999),
        )
        Text(
            s.tvSigninUrl,
            fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White,
            fontFamily = FontFamily.Monospace,
        )
        UrlQrCode(s.tvSigninUrl)
        Box(Modifier.fillMaxWidth().height(20.dp)) {
            if (s.nativeSignedIn || s.profiles.any { it.type == "device" }) {
                Text("Native/device session connected.", fontSize = 13.sp, color = Color(0xFF6BCB77))
            } else {
                Text("Waiting for phone native sign-in...", fontSize = 12.sp, color = Color(0xFF888888))
            }
        }
    }
}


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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProfileSwitcherDialog(
    onDismiss: () -> Unit,
    vm: ProfileSwitcherViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsState()
    var mode by remember { mutableStateOf("device") }
    var showManual by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ProfileMirror?>(null) }
    var mutLabel by remember { mutableStateOf("") }
    var mutToken by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .background(Color(0xFF1C1C1E), RoundedCornerShape(20.dp))
                .padding(20.dp)
                .widthIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Account", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
            val active = s.profiles.firstOrNull { it.id == s.activeId }
            Text(
                if (active != null) "Active: ${active.label} (${kindLabel(active)})"
                else "No active profile",
                fontSize = 12.sp, color = Color(0xFF999999),
            )
            if (s.loading) Text("Loading profiles…", fontSize = 13.sp, color = Color(0xFFCCCCCC))
            if (s.error != null) Text(s.error!!, fontSize = 12.sp, color = Color(0xFFFF6B6B))
            // Long-press an account → confirm removal (native deletion also clears the
            // on-device sign-in, so a fresh login re-provisions a clean pair).
            pendingDelete?.let { p ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF2C2C2E)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Remove ${p.label}?", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Text(
                        if (p.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID)
                            "This TV's native sign-in will be cleared. Sign in again from the phone page to set it up fresh."
                        else
                            "This profile will be removed from this TV (and from the PC server for synced profiles).",
                        fontSize = 12.sp, color = Color(0xFFAAAAAA),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DialogButton("Cancel", primary = false) { pendingDelete = null }
                        DialogButton("Remove", primary = true) { vm.delete(p.id); pendingDelete = null }
                    }
                }
            }
            // Native runs on this TV; the rest sync from the PC proxy. A server device
            // profile for the native account's email is the same account — hide the dupe.
            val visibleProfiles = s.profiles
                .filterNot { p ->
                    // Hide the PC-proxy duplicate ONLY while the local native row for the
                    // same account is present — never hide both (account would vanish).
                    s.profiles.any { it.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID } &&
                    p.type == "device" &&
                        p.id != com.applemusicktv.data.ProfilePreferences.NATIVE_ID &&
                        s.nativeEmail.isNotBlank() && p.email.equals(s.nativeEmail, ignoreCase = true)
                }
                .sortedBy { if (it.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID) 0 else 1 }
            if (visibleProfiles.any { it.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID } &&
                visibleProfiles.size > 1) {
                Text("Native sign-in = this TV, no computer needed. Other profiles are synced from your computer.",
                    fontSize = 11.sp, color = Color(0xFF777777))
            }
            val firstRowFocus = remember { FocusRequester() }
            LaunchedEffect(visibleProfiles.map { it.id }) {
                if (visibleProfiles.isNotEmpty()) {
                    kotlinx.coroutines.delay(60)
                    runCatching { firstRowFocus.requestFocus() }
                }
            }
            visibleProfiles.forEachIndexed { idx, p ->
                val isActive = p.id == s.activeId
                var rowFocused by remember(p.id) { mutableStateOf(false) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (idx == 0) Modifier.focusRequester(firstRowFocus) else Modifier)
                        .onFocusChanged { rowFocused = it.isFocused }
                        .clip(RoundedCornerShape(10.dp))
                        .background(pillBg(isActive))
                        .then(
                            if (rowFocused) Modifier.border(
                                BorderStroke(2.dp, Color.White.copy(alpha = if (isActive) 0.9f else 0.6f)),
                                RoundedCornerShape(10.dp),
                            ) else Modifier,
                        )
                        .combinedClickable(
                            onClick = { vm.activate(p.id) },
                            onLongClick = { pendingDelete = p },
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val kindGlyph = when {
                        p.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID || p.type == "device" -> Glyph.KEY_ICLOUD
                        else -> Glyph.PERSON
                    }
                    Box(
                        Modifier.size(32.dp).clip(RoundedCornerShape(50))
                            .background(if (isActive) Color(0x26000000) else Color(0x1FFFFFFF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(kindGlyph, size = 17.dp, color = pillFg(isActive))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(p.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = pillFg(isActive))
                        Text(
                            buildString {
                                append(kindLabel(p))
                                if (!p.email.isNullOrBlank()) append(" · ").append(p.email)
                                if (!p.storefront.isNullOrBlank()) append(" · ").append(p.storefront)
                            },
                            fontSize = 11.sp, color = pillFg(isActive).copy(alpha = 0.7f),
                        )
                    }
                    if (isActive) Icon(Glyph.CHECK, size = 16.dp, color = pillFg(true))
                }
            }
            Text("Hold OK on an account to remove it.", fontSize = 11.sp, color = Color(0xFF777777))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2A2A2A)).padding(top = 4.dp))
            Text("Add account", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogButton("Native sign-in (recommended)", mode == "device") { mode = "device" }
                DialogButton("Paste a token", mode == "mut") { mode = "mut" }
            }
            if (mode == "mut") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("For when you already have a Music-User-Token. This path plays AAC only — no Lossless/Hi-Res/Atmos.", fontSize = 12.sp, color = Color(0xFF999999))
                    DialogTextField(mutLabel, { mutLabel = it }, "Label (optional)")
                    DialogTextField(mutToken, { mutToken = it }, "Music-User-Token")
                    DialogButton("Add token", true) {
                        if (mutToken.length >= 20) vm.addMut(mutLabel, mutToken)
                    }
                }
            } else {
                PhoneDeviceLoginInfo(vm = vm)
                DialogButton(if (showManual) "Hide manual sign-in" else "Type on this TV instead", false) { showManual = !showManual }
                if (showManual) DeviceLoginForm(vm = vm)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogButton("Close", false) { onDismiss() }
            }
        }
    }
}

/** Where an account actually lives — the switcher has three kinds now, say which. */
private fun kindLabel(p: com.applemusicktv.data.ProfileMirror): String = when {
    p.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID ->
        "Native sign-in · this TV" + if (p.expired) " (expired — sign in again)" else ""
    p.type == "device" -> "Synced from your computer"
    else -> "Pasted token"
}
