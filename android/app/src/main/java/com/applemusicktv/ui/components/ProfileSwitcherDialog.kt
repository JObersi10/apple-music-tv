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

/** The switcher's own screens — a real multi-step flow instead of one dense scrolling dialog. */
private enum class SwitcherScreen { Selector, ChooseType, NativeInstructions, MutInstructions, ProxyInstructions }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProfileSwitcherDialog(
    onDismiss: () -> Unit,
    vm: ProfileSwitcherViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsState()
    var screen by remember { mutableStateOf(SwitcherScreen.Selector) }
    var showManual by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ProfileMirror?>(null) }
    var mutLabel by remember { mutableStateOf("") }
    var mutToken by remember { mutableStateOf("") }
    // Snapshot of profile ids right before an add-account attempt, so a newly-appeared id
    // (after refresh()) can be told apart from ones that were already there — needed because
    // addMut()/the native login flow don't hand back the new profile's id directly.
    var idsBeforeAdd by remember { mutableStateOf<Set<String>>(emptySet()) }
    androidx.activity.compose.BackHandler(enabled = screen != SwitcherScreen.Selector) {
        screen = if (screen == SwitcherScreen.ChooseType) SwitcherScreen.Selector else SwitcherScreen.ChooseType
    }

    // Auto-switch into a newly-added account once it's actually signed in — the user's own
    // spec: "when its successfully done itll reload automatically to that profile." activate()
    // already restarts the app into whichever profile it's given; these two effects are just
    // what decides WHICH new id to hand it, for the two add-account paths that don't already.
    LaunchedEffect(s.profiles.map { it.id }) {
        if (screen == SwitcherScreen.MutInstructions) {
            val newId = s.profiles.map { it.id }.firstOrNull { it !in idsBeforeAdd }
            if (newId != null) vm.activate(newId)
        }
    }
    LaunchedEffect(s.nativeSignedIn) {
        if (screen == SwitcherScreen.NativeInstructions && s.nativeSignedIn &&
            s.activeId != com.applemusicktv.data.ProfilePreferences.NATIVE_ID) {
            vm.activate(com.applemusicktv.data.ProfilePreferences.NATIVE_ID)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .background(Color(0xFF1C1C1E), RoundedCornerShape(20.dp))
                .padding(20.dp)
                .widthIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header: title + a Back button on every screen but the first.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (screen != SwitcherScreen.Selector) {
                    DialogButton("← Back", primary = false) {
                        screen = if (screen == SwitcherScreen.ChooseType) SwitcherScreen.Selector else SwitcherScreen.ChooseType
                    }
                }
                Text(
                    when (screen) {
                        SwitcherScreen.Selector -> "Account"
                        SwitcherScreen.ChooseType -> "Add account"
                        SwitcherScreen.NativeInstructions -> "Native sign-in"
                        SwitcherScreen.MutInstructions -> "MUT token"
                        SwitcherScreen.ProxyInstructions -> "Computer (PC proxy)"
                    },
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White,
                )
            }
            if (s.loading) Text("Loading profiles…", fontSize = 13.sp, color = Color(0xFFCCCCCC))
            if (s.error != null) Text(s.error!!, fontSize = 12.sp, color = Color(0xFFFF6B6B))

            when (screen) {
                SwitcherScreen.Selector -> SelectorScreen(
                    s = s, vm = vm,
                    pendingDelete = pendingDelete, onPendingDelete = { pendingDelete = it },
                    onAddAccount = { screen = SwitcherScreen.ChooseType },
                    onClose = onDismiss,
                )
                SwitcherScreen.ChooseType -> ChooseTypeScreen(
                    onPick = { picked ->
                        if (picked == SwitcherScreen.MutInstructions) idsBeforeAdd = s.profiles.map { it.id }.toSet()
                        screen = picked
                    },
                )
                SwitcherScreen.NativeInstructions -> {
                    PhoneDeviceLoginInfo(vm = vm)
                    DialogButton(if (showManual) "Hide manual sign-in" else "Type on this TV instead", false) { showManual = !showManual }
                    if (showManual) DeviceLoginForm(vm = vm)
                }
                SwitcherScreen.MutInstructions -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("For when you already have a Music-User-Token. This path plays AAC only — no Lossless/Hi-Res/Atmos.", fontSize = 12.sp, color = Color(0xFF999999))
                    Text("Scan to paste it from your phone instead of typing it here:", fontSize = 12.sp, color = Color(0xFF999999))
                    Text(s.mutAddUrl, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = FontFamily.Monospace)
                    UrlQrCode(s.mutAddUrl, sizeDp = 150)
                    DialogTextField(mutLabel, { mutLabel = it }, "Label (optional)")
                    DialogTextField(mutToken, { mutToken = it }, "Music-User-Token")
                    DialogButton("Add token", true) {
                        if (mutToken.length >= 20) {
                            idsBeforeAdd = s.profiles.map { it.id }.toSet()
                            vm.addMut(mutLabel, mutToken)
                        }
                    }
                }
                SwitcherScreen.ProxyInstructions -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Point this TV at your computer's proxy server (Settings → System → Computer IP), " +
                            "and any accounts already signed in there appear in the account list on their own — " +
                            "there's nothing to add here.",
                        fontSize = 13.sp, color = Color(0xFF999999), lineHeight = 18.sp,
                    )
                    Text(
                        "Current: ${s.serverBaseUrl.ifBlank { "not set" }}",
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            if (screen == SwitcherScreen.Selector) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogButton("Close", false) { onDismiss() }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SelectorScreen(
    s: com.applemusicktv.ui.viewmodel.ProfileSwitcherState,
    vm: ProfileSwitcherViewModel,
    pendingDelete: ProfileMirror?,
    onPendingDelete: (ProfileMirror?) -> Unit,
    onAddAccount: () -> Unit,
    onClose: () -> Unit,
) {
    val active = s.profiles.firstOrNull { it.id == s.activeId }
    Text(
        if (active != null) "Active: ${active.label} (${kindLabel(active)})"
        else "No active profile",
        fontSize = 12.sp, color = Color(0xFF999999),
    )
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
                DialogButton("Cancel", primary = false) { onPendingDelete(null) }
                DialogButton("Remove", primary = true) { vm.delete(p.id); onPendingDelete(null) }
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
                    onLongClick = { onPendingDelete(p) },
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
    DialogButton("+ Add account", primary = true) { onAddAccount() }
}

/** "Which account?" — one card per sign-in type, each leading to its own instructions screen. */
@Composable
private fun ChooseTypeScreen(onPick: (SwitcherScreen) -> Unit) {
    // Switching screens drops whatever had focus on the Selector screen ("+ Add account") out
    // of composition entirely — Compose doesn't move focus to the new content on its own, so
    // the cursor just vanished ("the cursor deselects... have to go click down"). Grab the
    // first card explicitly, same pattern SelectorScreen already uses for its own first row.
    val firstCardFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(60)
        runCatching { firstCardFocus.requestFocus() }
    }
    TypeCard(
        title = "Native sign-in (recommended)",
        description = "Signs in directly on this TV — no computer needed. The only option that " +
            "unlocks Lossless, Hi-Res and Dolby Atmos.",
        onClick = { onPick(SwitcherScreen.NativeInstructions) },
        focusRequester = firstCardFocus,
    )
    TypeCard(
        title = "MUT token",
        description = "Already have a Music-User-Token? Paste it directly. AAC only.",
        onClick = { onPick(SwitcherScreen.MutInstructions) },
    )
    TypeCard(
        title = "Computer (PC proxy)",
        description = "Point this TV at your computer's proxy server; its signed-in accounts " +
            "appear here on their own.",
        onClick = { onPick(SwitcherScreen.ProxyInstructions) },
    )
}

@Composable
private fun TypeCard(title: String, description: String, onClick: () -> Unit, focusRequester: FocusRequester? = null) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(12.dp))
            .background(if (focused) Color(0xFF2C2C2E) else Color(0xFF232325))
            .then(
                if (focused) Modifier.border(BorderStroke(2.dp, Color.White.copy(alpha = 0.6f)), RoundedCornerShape(12.dp))
                else Modifier,
            )
            .clickable { onClick() }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        Text(description, fontSize = 12.sp, color = Color(0xFF999999), lineHeight = 16.sp)
    }
}

/** Where an account actually lives — the switcher has three kinds now, say which. */
private fun kindLabel(p: com.applemusicktv.data.ProfileMirror): String = when {
    p.id == com.applemusicktv.data.ProfilePreferences.NATIVE_ID ->
        "Native sign-in · this TV" + if (p.expired) " (expired — sign in again)" else ""
    p.type == "device" -> "Synced from your computer"
    else -> "Pasted token"
}
