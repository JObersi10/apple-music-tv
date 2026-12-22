package com.applemusicktv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import com.applemusicktv.ui.components.AmClickBox
import com.applemusicktv.ui.components.AmDropdownRow
import com.applemusicktv.ui.components.AmDropdownDialog
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.*
import com.applemusicktv.BuildConfig
import com.applemusicktv.ui.viewmodel.DevMenuViewModel
import com.applemusicktv.ui.viewmodel.PlayerViewModel
import com.applemusicktv.util.UpdateChecker
import com.applemusicktv.util.UpdateInfo
import kotlinx.coroutines.launch

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun DevMenuScreen(
    playerVm: PlayerViewModel,
    onDataRefresh: () -> Unit = {},
    initialUpdate: UpdateInfo? = null,
    modifier: Modifier = Modifier,
) {
    val vm: DevMenuViewModel = hiltViewModel()
    val state by vm.state.collectAsState()
    val pstate by playerVm.state.collectAsState()
    var pcIpDraft by remember(state.pcServerIp) { mutableStateOf(state.pcServerIp) }
    var confirmReset by remember { mutableStateOf(false) }
    var showSignIn by remember { mutableStateOf(false) }
    // Phone page (:8080) asked for the sign-in to open on the TV — honor it here too.
    LaunchedEffect(state.openSignIn) {
        if (state.openSignIn) { showSignIn = true; vm.consumeSignInRequest() }
    }
    // PC IP is a press-to-edit button, not a live field: a focused BasicTextField pops the
    // Fire TV IME by itself the moment D-pad focus lands on it.
    var pcIpEditing by remember { mutableStateOf(false) }
    val pcIpFocus = remember { FocusRequester() }
    val ctx = LocalContext.current
    val rootView = androidx.compose.ui.platform.LocalView.current
    fun hideIme() = runCatching {
        ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(rootView.windowToken, 0)
    }

    // Live network activity — polled from the shared NetworkLog buffer while Settings is open.
    var netLogs by remember { mutableStateOf(emptyList<String>()) }
    var appLogLines by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) {
        while (true) {
            netLogs = vm.networkLogs()
            appLogLines = vm.appLogs()
            kotlinx.coroutines.delay(1000)
        }
    }

    // tvOS-style split view: a persistent category sidebar on the left, the selected category's
    // settings in a scrolling pane on the right. Categories are focus-to-select (moving the remote
    // onto one shows its pane), like Apple TV Settings.
    val categories = listOf("Playback", "Lyrics", "Now Playing", "Audio", "System", "Developer", "Logs")
    var selectedCat by rememberSaveable { mutableStateOf(0) }
    if (selectedCat > categories.lastIndex) selectedCat = categories.lastIndex
    // The sign-in dialog only exists inside the Developer category branch — jump there
    // when a phone QR/sign-in request arrives, or the consumed request evaporates.
    LaunchedEffect(state.openSignIn) {
        if (state.openSignIn) selectedCat = categories.indexOf("Developer")
    }

    Box(modifier.fillMaxSize().background(Color(0xFF0A0A0A))) {
      Row(Modifier.fillMaxSize()) {
        // ── Sidebar ────────────────────────────────────────────────────────
        Column(
            Modifier.width(300.dp).fillMaxHeight().background(Color(0xFF0E0E10))
                .padding(horizontal = 18.dp, vertical = 40.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Settings", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White,
                modifier = Modifier.padding(start = 10.dp, bottom = 18.dp))
            categories.forEachIndexed { i, label ->
                SidebarItem(label, selected = selectedCat == i) { selectedCat = i }
            }
        }

        // ── Content pane ────────────────────────────────────────────────────
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight()
                .padding(horizontal = 40.dp, vertical = 40.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          val cat = categories.getOrElse(selectedCat) { "Playback" }
          Text(cat, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White,
              modifier = Modifier.padding(bottom = 6.dp))

          // One shared pref, its ONE switch lives in System only. Hiding only — never disables
          // a feature or its saved value; every if (advanced) gate below still reads this pref.
          if (cat == "System") {
            Toggle(
                label = "Advanced", on = state.advanced,
                sub = if (state.advanced) "Show advanced settings" else "Basic settings only — hidden options keep running",
                onToggle = { vm.setAdvanced(!state.advanced) },
            )
          }

          if (cat == "System") {
            UpdatesSection(initialUpdate)
            PhoneServerRow(state.webServerUrl, playerVm)
          }

          if (cat == "Playback") {
            SectionLabel("Transitions")
            Toggle(
                label = "AutoMix", on = pstate.autoMixEnabled,
                sub = if (pstate.autoMixEnabled) "Beat-matched, equal-power transitions (auto-DJ) — tempo-locks the next track when close"
                      else "Plain crossfade — no tempo matching",
                onToggle = { playerVm.toggleAutoMix() },
            )
            if (pstate.autoMixEnabled) {
                Stepper(
                    label = "AutoMix start point", value = pstate.autoMixPoint.label,
                    sub = "Where the beat-match begins — end of song, or mix in early (a DJ cut)",
                    onDec = { if (state.advanced) playerVm.cycleAutoMixPointAll() else playerVm.cycleAutoMixPoint() },
                    onInc = { if (state.advanced) playerVm.cycleAutoMixPointAll() else playerVm.cycleAutoMixPoint() },
                )
            }
            Stepper(
                label = "Crossfade", value = "%.1fs".format(state.crossfadeMs / 1000f),
                sub = "Overlap the end of one song into the next (used when AutoMix is off)",
                onDec = { vm.setCrossfade(state.crossfadeMs - 500) },
                onInc = { vm.setCrossfade(state.crossfadeMs + 500) },
            )
            if (state.advanced && pstate.autoMixEnabled) {
                Stepper(
                    label = "AutoMix Intensity", value = "±${(pstate.autoMixMaxStretch * 100).toInt()}%",
                    sub = "How far the next track is sped/slowed to beat-match",
                    onDec = { playerVm.cycleAutoMixStretch() },
                    onInc = { playerVm.cycleAutoMixStretch() },
                )
                Toggle(
                    label = "AutoMix Tempo-lock", on = pstate.autoMixTempoLock,
                    sub = if (pstate.autoMixTempoLock) "Match the next track's BPM" else "Equal-power fade only",
                    onToggle = { playerVm.toggleAutoMixTempoLock() },
                )
                Stepper(
                    label = "AutoMix Transition length", value = "${pstate.autoMixTransitionMs / 1000}s",
                    sub = "How long the beat-matched blend lasts",
                    onDec = { playerVm.cycleAutoMixTransition(up = false) },
                    onInc = { playerVm.cycleAutoMixTransition(up = true) },
                )
            }
            SectionLabel("Startup")
            Toggle(
                label = "Prefetch next songs", on = pstate.prefetchEnabled,
                sub = if (pstate.prefetchEnabled) "Warm up the next tracks in the background (artwork, lyrics, decrypt) so they start instantly"
                      else "No background warm-up — each track loads when it starts",
                onToggle = { playerVm.togglePrefetch() },
            )
            var playReporting by remember { mutableStateOf(playerVm.playReportingEnabled()) }
            Toggle(
                label = "Report plays to Apple",
                on = playReporting,
                sub = if (playReporting) "Plays are recorded in your Apple Music listening history" else "Off — nothing is reported to Apple",
                onToggle = { playReporting = !playReporting; playerVm.setPlayReporting(playReporting) },
            )
            SectionLabel("Guest")
            val guestEnabled by vm.guestPrefs.enabled.collectAsState()
            val guestCornerQr by vm.guestPrefs.cornerQr.collectAsState()
            Toggle(
                label = "Guest Queue", on = guestEnabled,
                sub = if (guestEnabled) "On — open \"Guest Queue\" in the Now Playing ⋯ menu to show the QR and set what guests may do"
                      else "Let phones scan a QR to search and add songs to the queue",
                onToggle = { vm.guestPrefs.setEnabled(!guestEnabled) },
            )
            if (guestEnabled) Toggle(
                label = "Guest QR on Now Playing", on = guestCornerQr,
                sub = if (guestCornerQr) "Show a small QR in the corner while guests are allowed in"
                      else "Hidden — guests join from the ⋯ menu QR only",
                onToggle = { vm.guestPrefs.setCornerQr(!guestCornerQr) },
            )
            if (state.advanced) {
            SectionLabel("Power")
            Toggle(
                label = "Background play", on = pstate.backgroundPlayEnabled,
                sub = if (pstate.quitOnExit) "Off — Quit on exit ends the app instead"
                      else if (pstate.backgroundPlayEnabled) "Keep playing when you leave the app" else "Pause when the app goes to the background",
                enabled = !pstate.quitOnExit,
                onToggle = { playerVm.toggleBackgroundPlay() },
            )
            Toggle(
                label = "Quit on exit (Low Power)", on = pstate.quitOnExit,
                sub = if (pstate.quitOnExit) "End the app on exit to free memory (cold start next time)" else "Keep the app resident when you leave",
                onToggle = { playerVm.toggleQuitOnExit() },
            )
            }
          }

          if (cat == "Lyrics") {
            Stepper(
                label = "Lyrics size",
                value = lyricsScaleLabel(pstate.lyricsScale),
                sub = "Text size in the lyrics panel",
                onDec = { playerVm.stepLyricsScale(-1) },
                onInc = { playerVm.stepLyricsScale(1) },
            )
            if (state.advanced) {
            Toggle(
                label = "Lyrics pronunciation", on = pstate.lyricsRomanize,
                sub = when {
                    pstate.jaPackDownloading -> "Downloading Japanese pronunciation pack (~13MB)…"
                    pstate.lyricsRomanize -> "Show romaji / pinyin under non-Latin lyrics (v2 renderer)"
                    else -> "Off — original script only (Japanese kanji downloads a pack on first use)"
                },
                onToggle = { playerVm.toggleLyricsRomanize() },
            )
            SectionLabel("Scrolling")
            Toggle(
                label = "Smooth scrolling", on = pstate.smoothLyricScroll,
                sub = if (pstate.smoothLyricScroll) "Lyrics glide between lines with a spring" else "Off — snap line to line (lighter on slow devices)",
                onToggle = { playerVm.setSmoothLyricScroll(!pstate.smoothLyricScroll) },
            )
            Stepper(
                label = "Early scroll",
                value = if (pstate.earlyScrollMs <= 0) "Off" else "${pstate.earlyScrollMs} ms",
                sub = "Start moving to the next line this early, so the move feels less abrupt.",
                onDec = { playerVm.setEarlyScrollMs(pstate.earlyScrollMs - 50) },
                onInc = { playerVm.setEarlyScrollMs(pstate.earlyScrollMs + 50) },
            )
            Toggle(
                label = "Seek fade-in compensation", on = pstate.seekFadeComp,
                sub = if (pstate.seekFadeComp) "Tapping a line jumps ~300ms before it, so the player's fade-in doesn't cut the start"
                      else "Off — a lyric tap seeks exactly to that line",
                onToggle = { playerVm.setSeekFadeComp(!pstate.seekFadeComp) },
            )
            Toggle(
                label = "Auto-scroll unsynced lyrics", on = pstate.autoScrollUnsynced,
                sub = if (pstate.autoScrollUnsynced) "Lyrics without timing scroll through at the song's pace, top to bottom"
                      else "Off — scroll no-timing lyrics by hand",
                onToggle = { playerVm.setAutoScrollUnsynced(!pstate.autoScrollUnsynced) },
            )
            }
            // Lyrics credits toggle removed — Spicy Lyrics requires attribution, so the footer is always on.
            Toggle(
                label = "Translate lyrics", on = pstate.translateLyrics,
                sub = if (pstate.translateLyrics) "Showing a gloss translated into this language"
                      else "Off — no translation gloss under the lyrics",
                onToggle = { playerVm.toggleTranslateLyrics() },
            )
            if (state.advanced && pstate.translateLyrics) Stepper(
                label = "Translate language",
                value = com.applemusicktv.ui.viewmodel.TRANSLATE_LANGS
                    .firstOrNull { it.first == pstate.translateLang }?.second ?: pstate.translateLang,
                sub = "Language the gloss is translated into",
                onDec = { playerVm.stepTranslateLang(-1) },
                onInc = { playerVm.stepTranslateLang(1) },
            )
            if (state.advanced && pstate.translateLyrics) Toggle(
                label = "   ↳ Only non-Latin lines", on = pstate.translateNonLatinOnly,
                sub = if (pstate.translateNonLatinOnly) "Gloss only Japanese / Chinese / Korean / … lines"
                      else "Gloss every foreign line (skips lines already in your language)",
                onToggle = { playerVm.toggleTranslateNonLatin() },
            )
          }

          if (cat == "Now Playing") {
            Stepper(
                label = "Background",
                value = pstate.nowPlayingBackground.label,
                sub = "Colour orbs, projector glow, or solid black",
                onDec = { playerVm.stepNowPlayingBackground(-1) },
                onInc = { playerVm.stepNowPlayingBackground(1) },
            )
            if (state.advanced) Toggle(
                label = "Show info", on = pstate.showNowPlayingInfo,
                sub = if (pstate.showNowPlayingInfo) "Display the clock and panel hints" else "Hide them for an art-only view",
                onToggle = { playerVm.toggleNowPlayingInfo() },
            )
            if (state.advanced) Toggle(
                label = "Media notification", on = pstate.mediaNotification,
                sub = if (pstate.mediaNotification) "Lock-screen & shade controls while playing" else "No system media controls",
                onToggle = { playerVm.toggleMediaNotification() },
            )
            // Intensity is the orb SIZE/reactivity; hidden on Black (no orbs). Remembered per mode.
            if (state.advanced && pstate.nowPlayingBackground.label != "Black") Stepper(
                label = "Intensity",
                value = intensityLabel(pstate.beatIntensity),
                sub = "How hard the background reacts to the beat",
                onDec = { playerVm.stepBeatIntensity(-1) },
                onInc = { playerVm.stepBeatIntensity(1) },
            )
            // Orb drift speed — only meaningful in Projector.
            if (state.advanced && pstate.nowPlayingBackground.label == "Projector") Stepper(
                label = "Orb speed",
                value = orbSpeedLabel(pstate.orbSpeed),
                sub = "How fast the orbs drift around",
                onDec = { playerVm.stepOrbSpeed(-1) },
                onInc = { playerVm.stepOrbSpeed(1) },
            )
            if (state.advanced) Toggle(
                label = "Reduce motion", on = pstate.reduceMotion,
                sub = if (pstate.reduceMotion) "Background holds still" else "Background drifts and pulses",
                onToggle = { playerVm.toggleReduceMotion() },
            )
            Toggle(
                label = "Low Power Mode", on = pstate.lowPowerMode,
                sub = if (pstate.lowPowerMode) "Simpler visuals + frees the video decoder off Now Playing (tiny blip on return)"
                      else "Full visuals + keeps video ready across tabs (seamless return)",
                onToggle = { playerVm.toggleLowPowerMode() },
            )
            Stepper(
                label = "Screensaver",
                value = screensaverLabel(pstate.screensaverTimeoutMin),
                sub = "How long to wait before dimming the screen",
                onDec = { playerVm.stepScreensaverTimeout(-1) },
                onInc = { playerVm.stepScreensaverTimeout(1) },
            )
            if (state.advanced) Toggle(
                label = "Ambient screensaver", on = pstate.screensaverKeepBackground,
                sub = if (pstate.screensaverKeepBackground) "Keep the moving background while dimmed" else "Fade to plain black while dimmed",
                onToggle = { playerVm.toggleScreensaverKeepBackground() },
            )
          }

          if (cat == "Playback") {
            val cacheCap by playerVm.cacheCapBytes.collectAsState()
            if (state.advanced) Stepper(
                label = "Media cache",
                value = cacheLabel(cacheCap),
                sub = "Cap for downloaded audio/video (album artwork is capped separately)",
                onDec = { playerVm.stepCacheCap(-1) },
                onInc = { playerVm.stepCacheCap(1) },
            )
            val motionQ by playerVm.motionQuality.collectAsState()
            Stepper(
                label = "Motion artwork quality",
                value = "${motionQ}p",
                sub = "Resolution for animated covers — higher looks sharper, costs more to decode",
                onDec = { playerVm.stepMotionQuality(-1) },
                onInc = { playerVm.stepMotionQuality(1) },
            )
          }

          if (cat == "System") {
            var remote by remember { mutableStateOf(playerVm.remoteOverride()) }
            val remoteOrder = listOf(
                com.applemusicktv.data.OnboardingPreferences.REMOTE_AUTO,
                com.applemusicktv.data.OnboardingPreferences.REMOTE_FIRE,
                com.applemusicktv.data.OnboardingPreferences.REMOTE_GOOGLE,
            )
            fun remoteLabel(v: String) = when (v) {
                com.applemusicktv.data.OnboardingPreferences.REMOTE_FIRE -> "Fire TV"
                com.applemusicktv.data.OnboardingPreferences.REMOTE_GOOGLE -> "Google TV"
                else -> "Automatic"
            }
            fun stepRemote(dir: Int) {
                val i = (remoteOrder.indexOf(remote).coerceAtLeast(0) + dir + remoteOrder.size) % remoteOrder.size
                remote = remoteOrder[i]; playerVm.setRemoteOverride(remote)
            }
            Stepper(
                label = "Remote type",
                value = remoteLabel(remote),
                sub = "Google TV shows on-screen media + queue controls; Fire TV uses the Menu key",
                onDec = { stepRemote(-1) },
                onInc = { stepRemote(1) },
            )
            Toggle(
                label = "PC proxy server", on = !state.standaloneOn,
                sub = when {
                    state.standaloneOverridden ->
                        "Off — Lossless/Atmos acquire on-device first (fallback: MUT AAC). Turn on to stream through the PC server"
                    !state.standaloneOn -> "Stream playback through the PC server (slower cold start)"
                    else -> "Off — play on this device, no PC needed (AAC; lossless from the on-device cache)"
                },
                onToggle = { vm.toggleStandalone() },
            )
            // Lets a translator preview a new values-<lang>/strings.xml without hunting through
            // Fire TV / Android TV's own (often buried) system language settings. A dropdown (not a
            // Stepper) — a named-option picker reads better as a list than as inc/dec, and it's the
            // first user of the shared AmDropdownRow/AmDropdownDialog (see AmComponents.kt) so any
            // future closed-set setting (a theme picker, say) can reuse the same picker instead of a
            // bespoke dialog. Note: this only retints strings already wired to stringResource() — the
            // exit-confirmation dialog today — the rest of the app's text isn't migrated off hardcoded
            // English yet (mechanical follow-up per docs/CONTRIBUTING-i18n.md).
            var langCode by remember { mutableStateOf(vm.languageOverride()) }
            var showLangPicker by remember { mutableStateOf(false) }
            val languages = com.applemusicktv.data.LanguagePreferences.AVAILABLE
            AmDropdownRow(
                label = "Language",
                value = languages.firstOrNull { it.first == langCode }?.second ?: "Automatic (System)",
                sub = "App interface only — see docs/CONTRIBUTING-i18n.md to add one",
                onClick = { showLangPicker = true },
            )
            if (showLangPicker) {
                AmDropdownDialog(
                    title = "Language",
                    options = languages,
                    selected = langCode,
                    onPick = { picked ->
                        langCode = picked
                        vm.setLanguageOverride(picked)
                        (ctx as? android.app.Activity)?.recreate()
                    },
                    onDismiss = { showLangPicker = false },
                )
            }
          }

          if (cat == "Audio") {
            SectionLabel("Sound")
            Toggle(
                label = "Apple Music Sing (Experimental)", on = pstate.singEnabled,
                sub = if (pstate.singEnabled) "Lowers centre-channel vocals (karaoke-style)" else "Dim lead vocals — centre-band attenuation, not true stem separation",
                onToggle = { playerVm.toggleSing() },
            )
            if (pstate.singEnabled) Toggle(
                label = "Sing only on vocals", on = pstate.singLyricGated,
                sub = if (pstate.singLyricGated) "Follows the synced lyrics — vocals dim only while a line is being sung, instrumentals stay full"
                      else "Dim vocals for the whole track (needs synced lyrics to gate by line)",
                onToggle = { playerVm.toggleSingLyricGated() },
            )
            Toggle(
                label = "Volume leveling", on = pstate.volumeLeveling,
                sub = if (pstate.volumeLeveling) "Even out loudness across tracks" else "Play each track at its own level",
                onToggle = { playerVm.toggleVolumeLeveling() },
            )
            SectionLabel("Sync, Haptics & Timing")
            // One delay drives both the beat visuals and the lyric clock. A ~200 ms display baseline is
            // built in (so this normally reads 0); Automatic adds a Bluetooth estimate on top when a BT
            // output is live. "Extra" is your own nudge on top of all that.
            Text(
                "Output: ${pstate.avOutputLabel}",
                fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Medium,
            )
            Text(
                if (pstate.avSyncAuto && pstate.avOnBluetooth) "Bluetooth delay applied: +350 ms (estimated)"
                else "Standard timing",
                fontSize = 10.sp, color = Color(0xFF999999), modifier = Modifier.padding(bottom = 4.dp),
            )
            Toggle(
                label = "Automatic",
                on = pstate.avSyncAuto,
                sub = if (pstate.avSyncAuto) "Adds a Bluetooth estimate on top automatically"
                      else "Manual — only your extra below is added to the baseline",
                onToggle = { playerVm.setAvSyncAuto(!pstate.avSyncAuto) },
            )
            Toggle(
                label = "Haptics to the music", on = pstate.rumbleEnabled,
                sub = if (pstate.rumbleEnabled) "Controller or phone vibrates to the song, with a swell into every drop (R3 toggles too)" else "Off — no haptics",
                onToggle = { playerVm.toggleRumble() },
            )
            if (state.advanced && pstate.rumbleEnabled) {
                Stepper(
                    label = "Music haptics follow",
                    value = if (pstate.hapticFollow == "drums") "The drums" else "The beat",
                    sub = "The beat: a steady pulse, firmer on each hit. The drums: kicks deep, snares crisp.",
                    onDec = { playerVm.setHapticFollow(if (pstate.hapticFollow == "drums") "beat" else "drums") },
                    onInc = { playerVm.setHapticFollow(if (pstate.hapticFollow == "drums") "beat" else "drums") },
                )
                Stepper(
                    label = "Music haptics strength",
                    value = "${pstate.hapticStrength} %",
                    sub = "How strong the vibrations are. Android's media-vibration setting can also turn them off.",
                    onDec = { playerVm.setHapticStrength(pstate.hapticStrength - 10) },
                    onInc = { playerVm.setHapticStrength(pstate.hapticStrength + 10) },
                )
                Text("Try the music haptics", fontSize = 12.sp, color = Color.White,
                    fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                Text("Feel each one at the strength set above.", fontSize = 10.sp, color = Color(0xFF999999),
                    modifier = Modifier.padding(bottom = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionBtn("Kick",  Color(0xFF3A3A3C), small = true) { playerVm.testHaptic("kick") }
                    ActionBtn("Snare", Color(0xFF3A3A3C), small = true) { playerVm.testHaptic("snare") }
                    ActionBtn("Note",  Color(0xFF3A3A3C), small = true) { playerVm.testHaptic("note") }
                    ActionBtn("Drop",  Color(0xFF3A3A3C), small = true) { playerVm.testHaptic("drop") }
                }
            }
            if (state.advanced) Stepper(
                label = "Extra offset", value = "${state.lyricsOffsetMs}ms",
                sub = "Applies to lyrics, beat AND music-video lip-sync. Negative = earlier, positive = later",
                onDec = { vm.setLyricsOffset(state.lyricsOffsetMs - 10) },
                onInc = { vm.setLyricsOffset(state.lyricsOffsetMs + 10) },
            )
          }

          if (cat == "Developer") {
                SectionLabel("Account")
                StatusChip("Bearer token", state.hasBearer, if (!state.hasBearer) "Refresh to scrape" else "Active")
                StatusChip("Music-User-Token", state.hasMUT, state.mutSetAt?.let { "Set $it" } ?: if (!state.hasMUT) "Set via phone web server" else "Active")
                // "Unreachable" only when the proxy is actually intended (PC configured +
                // standalone off). Proxy-off is the normal standalone mode, shown neutrally.
                val proxyIntended = !state.standaloneOn && state.pcServerIp.isNotBlank()
                StatusChip(
                    "Server",
                    state.serverOk || !proxyIntended,
                    when {
                        state.serverOk -> "Reachable"
                        proxyIntended -> "Unreachable — standalone"
                        else -> "Standalone (proxy off)"
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Sign in via an in-app Apple Music browser window — captures the token, no paste.
                    ActionBtn("Sign In", Color(0xFF1A2233), small = true) { showSignIn = true }
                    ActionBtn("Re-check Server", Color(0xFF1A2A1A), small = true) { vm.recheckServer(playerVm, onDone = onDataRefresh) }
                    ActionBtn("Refresh", Color(0xFF2A2A2A), small = true) { vm.refresh(onDone = onDataRefresh) }
                    ActionBtn("Replay Setup", Color(0xFF2A2A1A), small = true) { playerVm.resetOnboarding() }
                    ActionBtn("Clear Token", Color(0xFF3A1A1A), small = true) { vm.clearMUT() }
                    // Hard quit: stop playback + kill the process so the next launch is a true cold start.
                    ActionBtn("Force Quit", Color(0xFF3A1A1A), small = true) {
                        playerVm.stopPlayback()
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
                }
                // In-app Apple Music sign-in: full-screen WebView that captures the media-user-token.
                if (showSignIn) {
                    androidx.compose.ui.window.Dialog(
                        onDismissRequest = { showSignIn = false },
                        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
                    ) {
                        AppleSignInScreen(
                            onToken = { token -> vm.setMUT(token); showSignIn = false; onDataRefresh() },
                            onClose = { showSignIn = false },
                            webServer = vm.signInWebServer,
                            fetchDevToken = { vm.developerToken() },
                        )
                    }
                }

                SectionLabel("Connection")
                if (state.webServerUrl.isNotEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().background(Color(0xFF0D1F0D), RoundedCornerShape(10.dp)).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("PHONE WEB SERVER", fontSize = 9.sp, color = Color(0xFF6BCB77), fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Text(state.webServerUrl, fontSize = 15.sp, color = Color.White, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                        Text("Open on phone → paste Music-User-Token", fontSize = 11.sp, color = Color(0xFF557755))
                    }
                }
                Column(
                    Modifier.fillMaxWidth().background(Color(0xFF1A1A1A), RoundedCornerShape(10.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("PC SERVER", fontSize = 9.sp, color = Color(0xFF888888), fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (pcIpEditing) {
                            // Editing: OK opened this, so the field may hold focus + IME. Done/Back closes.
                            LaunchedEffect(Unit) { runCatching { pcIpFocus.requestFocus() } }
                            androidx.activity.compose.BackHandler(enabled = true) { pcIpEditing = false; hideIme() }
                            Box(
                                Modifier.weight(1f).background(Color(0xFF0D0D0D), RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                BasicTextField(
                                    value = pcIpDraft, onValueChange = { pcIpDraft = it }, singleLine = true,
                                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                                    cursorBrush = SolidColor(com.applemusicktv.data.AccentStore.currentColor()),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { vm.setPcServerIp(pcIpDraft); pcIpEditing = false; hideIme(); vm.recheckServer(playerVm, onDone = onDataRefresh) }),
                                    modifier = Modifier.fillMaxWidth().focusRequester(pcIpFocus),
                                    decorationBox = { inner ->
                                        if (pcIpDraft.isEmpty()) Text("192.168.x.x", fontSize = 13.sp, color = Color(0xFF444444), fontFamily = FontFamily.Monospace)
                                        inner()
                                    },
                                )
                            }
                            ActionBtn("Done", Color(0xFF2A2A2A), small = true) { vm.setPcServerIp(pcIpDraft); pcIpEditing = false; hideIme(); vm.recheckServer(playerVm, onDone = onDataRefresh) }
                        } else {
                            // Idle: a plain button. Focus can land here with no IME. OK opens the editor.
                            AmClickBox(
                                onClick = { pcIpEditing = true },
                                shape = RoundedCornerShape(6.dp),
                                containerColor = Color(0xFF0D0D0D), focusedColor = Color(0xFF1E1E1E),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    pcIpDraft.ifEmpty { "192.168.x.x — press to edit" },
                                    fontSize = 13.sp, color = if (pcIpDraft.isEmpty()) Color(0xFF666666) else Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                )
                            }
                        }
                        if (pcIpDraft.isNotEmpty()) ActionBtn("Clear", Color(0xFF3A1A1A), small = true) { pcIpDraft = ""; vm.setPcServerIp(""); vm.recheckServer(playerVm, onDone = onDataRefresh) }
                    }
                    if (state.pcServerIp.isNotEmpty())
                        Text("Active: ${state.pcServerIp}:3000", fontSize = 10.sp, color = Color(0xFF6BCB77), fontFamily = FontFamily.Monospace)
                }

                SectionLabel("Danger Zone")
                ActionBtn("Reset App", Color(0xFF4A1414)) { confirmReset = true }
                Text("Wipes token, pins & settings, then restarts.", fontSize = 10.sp, color = Color(0xFF775555))
                Spacer(Modifier.height(20.dp))
          }

          if (cat == "Audio") {
            SectionLabel("Quality")
            Toggle(
                label = "Lossless (ALAC)", on = state.losslessOn,
                sub = if (state.losslessOn) "Acquire ALAC on-device with the native session (fallback: MUT AAC)" else "Off — standard AAC streaming",
                onToggle = { vm.toggleLossless() }, enabled = state.activeProfileKind == "device" || state.nativeHiroSignedIn,
            )
            Toggle(
                label = "Hi-Res lossless", on = state.hiResOn,
                sub = if (state.hiResOn) "Prefer hi-res ALAC renditions when the track offers them" else "Off — cap at CD-quality ALAC",
                onToggle = { vm.toggleHiRes() }, enabled = state.activeProfileKind == "device" || state.nativeHiroSignedIn,
            )
            Toggle(
                label = "Dolby Atmos", on = state.atmosOn,
                sub = if (state.atmosOn) "Prefer Atmos renditions, acquired on-device (fallback: lossless/AAC)" else "Off — no Atmos renditions requested",
                onToggle = { vm.toggleAtmos() }, enabled = state.activeProfileKind == "device" || state.nativeHiroSignedIn,
            )
            Toggle(
                label = "Load highest quality first", on = state.loadBestFirstOn,
                sub = if (state.loadBestFirstOn) "On — track start waits until the lossless file is ready (up to 60s)" else "Off — wait 5s for lossless at track start, else AAC",
                onToggle = { vm.toggleLoadBestFirst() }, enabled = state.activeProfileKind == "device" || state.nativeHiroSignedIn,
            )
            Toggle(
                label = "Atmos passthrough", on = state.atmosPassthroughOn,
                sub = if (state.atmosPassthroughOn) "On — bitstream to AVR (beat/tempo processing off; applies on restart)" else "Off — decode Atmos to PCM through the beat/tempo chain",
                onToggle = { vm.toggleAtmosPassthrough() }, enabled = state.activeProfileKind == "device" || state.nativeHiroSignedIn,
            )
            Toggle(
                label = "Loudness Cap", on = pstate.loudnessCap,
                sub = if (pstate.loudnessCap) "Anything below your highest available tier (Atmos, or Lossless when Atmos is off) is trimmed toward its loudness target, so a format fallback never jumps louder"
                      else "Off — a fallback to a lower tier can play noticeably louder",
                onToggle = { playerVm.toggleLoudnessCap() },
            )
            Stepper(
                label = "Accent color", value = state.accentLabel,
                sub = "Toggles, Now Playing and the nav-bar animation",
                onDec = { vm.cycleAccent(-1) }, onInc = { vm.cycleAccent(1) },
            )
            SectionLabel("Native lossless (on-device)")
            // Sign-in itself lives on the phone user page only — nothing is typed on the TV.
            val nativeUrl = state.webServerUrl.trimEnd('/') + "/signin#native"
            when {
                state.nativeHiroBusy -> Text(
                    "Signing in on this TV… if Apple sends a code, it appears on the phone page.",
                    fontSize = 12.sp, color = Color(0xFFAAAAAA))
                state.nativeHiroSignedIn -> Text(
                    state.nativeHiroStatus.ifEmpty {
                        if (state.nativeHiroEmail.isNotEmpty())
                            "Signed in natively as ${state.nativeHiroEmail}. Lossless/Atmos acquire here; fallback is MUT AAC."
                        else
                            "Signed in natively on this TV. Lossless/Atmos acquire here; fallback is MUT AAC."
                    },
                    fontSize = 12.sp, color = com.applemusicktv.data.AccentStore.currentColor())
                state.nativeHiroNeedsCode -> Text(
                    "Apple sent a code to your trusted devices — enter it on the phone page and tap Sign in again there:\n$nativeUrl",
                    fontSize = 12.sp, color = Color(0xFFAAAAAA))
                else -> Text(
                    "Sign in from your phone (email, password + 2FA all happen there):\n$nativeUrl\n" +
                        "Then lossless/Atmos acquire on this TV with no PC. Fallback is MUT AAC.",
                    fontSize = 12.sp, color = Color(0xFF777777))
            }
            if (!state.nativeHiroBusy && !state.nativeHiroSignedIn && !state.nativeHiroNeedsCode &&
                state.nativeHiroStatus.isNotEmpty()) {
                Text(state.nativeHiroStatus, fontSize = 12.sp, color = Color(0xFFFF6B6B))
            }
            Text("Quality tiers need a native session or a device profile active. " +
                "MUT-only profiles and quality-off always use the classic AAC path.",
                fontSize = 12.sp, color = Color(0xFF777777))
          }
          if (cat == "Logs") {
                // Dedicated Logs pane — the full app + network log, remote-friendly (one scroll area).
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Clear only wipes DevMenu's own tiny action log — the real app log lives in
                    // InAppWebServer's ring buffer (same one :8080/logs serves) and has no clear
                    // call, so the button is relabeled to say what it actually does.
                    ActionBtn("Clear DevMenu log", Color(0xFF2A2A2A), small = true) { vm.clearLogs() }
                    Text("App (colour by level) + network (blue), newest first", fontSize = 11.sp, color = Color(0xFF777777))
                }
                // Three SEPARATE item() blocks (net, then app, then legacy), each individually
                // reversed(), inside one reverseLayout LazyColumn — that only looks "newest first"
                // WITHIN each block; across blocks it's net-newest, then app-newest, oldest-last,
                // not one true timeline. With reverseLayout=true the whole thing also opened
                // scrolled to the BOTTOM (not matching the "newest first" caption), and since the
                // Text rows carry no focusable modifier, a D-pad press couldn't scroll this list at
                // all — focus just escaped to whatever WAS focusable above it, which read as
                // "pressing a direction sends me back to the top". Fixed: merge all three sources
                // into one list truly sorted by their own "[HH:MM:SS" timestamp prefix (newest
                // first), natural (non-reversed) layout so newest sits at the top as the caption
                // says, and an explicit focusable + key handler so Up/Down actually scroll this pane
                // instead of leaking focus elsewhere.
                fun tsKey(line: String): String {
                    val end = line.indexOf(']')
                    return if (line.startsWith("[") && end > 1) line.substring(1, end).take(8) else ""
                }
                data class LogRow(val text: String, val color: Color, val ts: String)
                val mergedLogs = remember(netLogs, appLogLines, state.logs) {
                    val net = netLogs.map { LogRow(it, Color(0xFF6C8CD5), tsKey(it)) }
                    val app = appLogLines.map { line ->
                        val color = when {
                            "[ERROR]" in line -> Color(0xFFFF6B6B)
                            "[WARN]"  in line -> Color(0xFFFFD93D)
                            "[OK]"    in line -> Color(0xFF6BCB77)
                            else -> Color(0xFFAAAAAA)
                        }
                        LogRow(line, color, tsKey(line))
                    }
                    val legacy = state.logs.map { log ->
                        LogRow(log.message, when (log.level) {
                            "ERROR" -> Color(0xFFFF6B6B); "WARN" -> Color(0xFFFFD93D)
                            "OK"    -> Color(0xFF6BCB77); else  -> Color(0xFFAAAAAA)
                        }, tsKey(log.message))
                    }
                    (net + app + legacy).sortedByDescending { it.ts }
                }
                val logListState = rememberLazyListState()
                val logScrollScope = rememberCoroutineScope()
                val logFocus = remember { FocusRequester() }
                LaunchedEffect(cat) {
                    repeat(20) {
                        if (runCatching { logFocus.requestFocus() }.isSuccess) return@LaunchedEffect
                        kotlinx.coroutines.delay(16)
                    }
                }
                LazyColumn(
                    state = logListState,
                    modifier = Modifier.fillMaxWidth().height(560.dp)
                        .background(Color(0xFF0D0D0D), RoundedCornerShape(8.dp)).padding(12.dp)
                        .focusRequester(logFocus).focusable()
                        .onKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) false
                            else when (event.key) {
                                Key.DirectionDown -> { logScrollScope.launch { logListState.animateScrollBy(220f) }; true }
                                Key.DirectionUp -> { logScrollScope.launch { logListState.animateScrollBy(-220f) }; true }
                                else -> false
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(mergedLogs) { row ->
                        Text(row.text, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = row.color, lineHeight = 13.sp)
                    }
                }
                SectionLabel("Bug Report")
                BugReportRow(state.webServerUrl)
                Spacer(Modifier.height(20.dp))
          }
        }
      }
    }

    if (confirmReset) {
        Box(Modifier.fillMaxSize().background(Color(0xCC000000)), contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(360.dp).background(Color(0xFF1C1C1E), RoundedCornerShape(14.dp)).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Reset App?", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text("This erases your token, pins and all settings, then closes the app.", fontSize = 12.sp, color = Color(0xFF999999))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionBtn("Cancel", Color(0xFF2A2A2A)) { confirmReset = false }
                    ActionBtn("Reset", Color(0xFFB22222)) {
                        val am = ctx.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                        am.clearApplicationUserData()
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneServerRow(webServerUrl: String, playerVm: PlayerViewModel) {
    var enabled by remember { mutableStateOf(playerVm.webServerEnabled()) }
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF161618), RoundedCornerShape(10.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Phone web server", fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
                Text(if (enabled) "On — reachable on your network" else "Off", fontSize = 10.sp, color = Color(0xFF777777))
            }
            // Toggle to turn the :8080 page on/off (it's on by default).
            AmClickBox(
                onClick = { enabled = !enabled; playerVm.setWebServerEnabled(enabled) },
                shape = RoundedCornerShape(50),
                containerColor = if (enabled) Color(0xFF34C759) else Color(0xFF3A3A3C),
                focusedColor = if (enabled) Color(0xFF4AD866) else Color(0xFF5A5A5C),
            ) {
                Text(if (enabled) "On" else "Off", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }
        }
        if (enabled && webServerUrl.isNotEmpty()) {
            Text("Open on your phone to set the token and change settings:", fontSize = 10.sp, color = Color(0xFF777777))
            Text(webServerUrl, fontSize = 15.sp, color = Color(0xFF6BCB77),
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
        } else if (enabled) {
            Text("Connect to Wi-Fi to expose the phone page.", fontSize = 10.sp, color = Color(0xFF777777))
        }
    }
}

@Composable
private fun BugReportRow(webServerUrl: String) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF161618), RoundedCornerShape(10.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Bug report / logs", fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
        if (webServerUrl.isNotEmpty()) {
            Text("On your phone open:", fontSize = 10.sp, color = Color(0xFF777777))
            Text("$webServerUrl/report", fontSize = 13.sp, color = Color(0xFF6BCB77),
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
            Text("Downloads a text file with app version, device, the last crash and recent logs.",
                fontSize = 10.sp, color = Color(0xFF777777))
        } else {
            Text("Connect to Wi-Fi to expose the report page.", fontSize = 10.sp, color = Color(0xFF777777))
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun UpdatesSection(initialUpdate: UpdateInfo? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var update by remember { mutableStateOf(initialUpdate) }
    // Download state lives in UpdateChecker (process scope) so navigating to another Settings
    // section no longer cancels the download — the UI just re-observes these flows on return.
    val progress by UpdateChecker.downloadProgress.collectAsState()
    val finishedApk by UpdateChecker.downloadedApk.collectAsState()
    val dlFailed by UpdateChecker.downloadFailed.collectAsState()
    var beta by remember { mutableStateOf(com.applemusicktv.util.UpdatePreferences.betaEnabled(ctx)) }

    // Fire OS often RECREATES MainActivity when the unknown-sources settings screen returns, which
    // wipes all Compose state (the old in-memory parked file was lost, forcing a re-check + re-download).
    // Survive that: the downloaded APK already lives at cacheDir/updates/update.apk, and a persisted
    // flag records that an install is waiting on the grant. On resume we re-fire from disk, so
    // recreation costs nothing.
    fun prefs() = ctx.getSharedPreferences("update_state", android.content.Context.MODE_PRIVATE)
    fun cachedApk() = java.io.File(java.io.File(ctx.cacheDir, "updates"), "update.apk")
    fun hasGrant() = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
        ctx.packageManager.canRequestPackageInstalls()

    fun installOrRequestGrant(apk: java.io.File) {
        if (hasGrant()) {
            prefs().edit().putBoolean("pending_install", false).apply()
            UpdateChecker.install(ctx, apk); return
        }
        // Park across a possible recreation: remember we owe an install, keep the APK on disk.
        prefs().edit().putBoolean("pending_install", true).apply()
        status = "Allow installs from this app, then come back"
        val pkgUri = android.net.Uri.parse("package:${ctx.packageName}")
        // The per-app screen isn't always present on Fire OS; fall back to the generic intent rather
        // than throwing ActivityNotFoundException at someone who was only trying to update.
        val intent = android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri)
        runCatching { ctx.startActivity(intent) }.onFailure {
            runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)) }
        }
    }

    // On resume (including after a full recreation), if an install is owed, the grant is now held, and
    // the downloaded APK is still cached → install it. No re-check, no re-download.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME &&
                prefs().getBoolean("pending_install", false) && hasGrant()) {
                val apk = cachedApk()
                if (apk.exists() && apk.length() > 0) {
                    prefs().edit().putBoolean("pending_install", false).apply()
                    status = null
                    UpdateChecker.install(ctx, apk)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun runCheck() {
        if (checking) return
        checking = true; status = "Checking GitHub…"; update = null
        scope.launch {
            val res = UpdateChecker.check(beta)
            checking = false
            res.onSuccess { info ->
                if (info == null) status = "You're on the latest version"
                else { update = info; status = null }
            }.onFailure { status = "Check failed — no connection?" }
        }
    }

    Column(
        Modifier.fillMaxWidth().background(Color(0xFF161618), RoundedCornerShape(10.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("App version", fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
                Text(
                    status ?: "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE} · ${BuildConfig.GIT_SHA})",
                    fontSize = 10.sp, color = Color(0xFF777777), modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (update == null && progress < 0f) {
                ActionBtn(if (checking) "Checking…" else "Check for Updates", Color(0xFF1C1C2E), small = true) { runCheck() }
            }
        }

        // Opt into prerelease builds. Re-checks immediately so the result reflects the channel.
        Toggle(
            label = "Beta updates", on = beta,
            sub = if (beta) "Includes prerelease builds" else "Stable releases only",
            onToggle = {
                beta = !beta
                com.applemusicktv.util.UpdatePreferences.setBeta(ctx, beta)
                runCheck()
            },
        )

        // An update is available → show version, notes and a download button.
        update?.let { info ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Update available: v${info.version}", fontSize = 13.sp, color = Color(0xFF6BCB77), fontWeight = FontWeight.SemiBold)
                if (info.notes.isNotEmpty())
                    Text(info.notes.take(400), fontSize = 10.sp, color = Color(0xFF999999), lineHeight = 14.sp)
                // Install when the process-scope download finishes; show an error if it failed. These
                // fire no matter which Settings section was on screen when the download completed.
                LaunchedEffect(finishedApk) {
                    UpdateChecker.consumeDownloaded()?.let { installOrRequestGrant(it) }
                }
                LaunchedEffect(dlFailed) {
                    if (dlFailed) { status = "Download failed"; update = null; UpdateChecker.downloadFailed.value = false }
                }
                if (progress < 0f) {
                    val mb = if (info.sizeBytes > 0) " · %.1f MB".format(info.sizeBytes / 1024f / 1024f) else ""
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        ActionBtn("Download & Install$mb", Color(0xFF14351F)) {
                            UpdateChecker.startDownload(ctx, info)
                        }
                    }
                } else {
                    Text("Downloading… ${(progress * 100).toInt()}%", fontSize = 12.sp, color = Color.White)
                    Box(Modifier.fillMaxWidth().height(6.dp).background(Color(0xFF2A2A2C), RoundedCornerShape(50))) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(6.dp)
                            .background(com.applemusicktv.data.AccentStore.currentColor(), RoundedCornerShape(50)))
                    }
                }
            }
        }
    }
}

/** Calm / Normal / Strong / Crazy for the beat-reaction multiplier. */
internal fun intensityLabel(f: Float): String = when {
    f < 0.8f -> "Calm"
    f < 1.5f -> "Normal"
    f < 2.5f -> "Strong"
    else     -> "Crazy"
}

internal fun orbSpeedLabel(f: Float): String = when {
    f < 0.85f -> "Slow"
    f < 1.3f  -> "Normal"
    else      -> "Fast"
}

internal fun cacheLabel(bytes: Long): String = when {
    bytes == Long.MAX_VALUE -> "Unlimited"
    bytes <= 0L -> "Off"
    // OPTIONS uses 1000*MB / 2000*MB (MB = 1024²), so label those as 1 GB / 2 GB.
    bytes >= 1000L * 1024 * 1024 -> "${bytes / (1000L * 1024 * 1024)} GB"
    else -> "${bytes / (1024 * 1024)} MB"
}

internal fun lyricsScaleLabel(f: Float): String = when {
    f < 1.1f  -> "Small"
    f < 1.4f  -> "Normal"
    f < 1.8f  -> "Large"
    else      -> "Huge"
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Stepper(label: String, value: String, sub: String, onDec: () -> Unit, onInc: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF161618), RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
            Text(sub, fontSize = 10.sp, color = Color(0xFF777777), modifier = Modifier.padding(top = 2.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StepBtn("−", onDec)
            Text(value, fontSize = 15.sp, color = com.applemusicktv.data.AccentStore.currentColor(), fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.widthIn(min = 70.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            StepBtn("+", onInc)
        }
    }
}

@Composable
private fun StepBtn(sym: String, onClick: () -> Unit) {
    AmClickBox(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        containerColor = Color(0xFF2A2A2C),
        focusedColor = com.applemusicktv.data.AccentStore.currentColor(),
        focusedScale = 1.12f,
        modifier = Modifier.size(38.dp),
    ) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text(sym, fontSize = 20.sp, color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Toggle(label: String, on: Boolean, sub: String, enabled: Boolean = true, onToggle: () -> Unit) {
    val dim = if (enabled) 1f else 0.4f
    AmClickBox(
        onClick = { if (enabled) onToggle() },
        shape = RoundedCornerShape(10.dp),
        containerColor = Color(0xFF161618),
        focusedColor = Color(0xFF232325),
        focusedScale = 1.02f,
        modifier = Modifier.fillMaxWidth().alpha(dim),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
                Text(sub, fontSize = 10.sp, color = Color(0xFF777777), modifier = Modifier.padding(top = 2.dp))
            }
            Box(
                Modifier.width(56.dp).height(30.dp)
                    .background(if (on) com.applemusicktv.data.AccentStore.currentColor() else Color(0xFF3A3A3C), RoundedCornerShape(50)),
                contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Box(Modifier.padding(3.dp).size(24.dp).background(Color.White, RoundedCornerShape(50)))
            }
        }
    }
}

/** tvOS-style sidebar category row. Focus-to-select: moving the remote onto it selects it. Selected =
 *  bright white floating card (black text); focused-but-not-selected lifts to a translucent card. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SidebarItem(label: String, selected: Boolean, muted: Boolean = false, selectOnFocus: Boolean = true, onSelect: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // Category rows select on focus (tvOS behaviour). An ACTION row (e.g. the Developer reveal) must
    // NOT — focusing it would fire its action; it only acts on an explicit OK/click.
    LaunchedEffect(focused) { if (focused && !selected && selectOnFocus) onSelect() }
    val bg = when { selected -> Color.White; focused -> Color(0xFF2A2A2E); else -> Color.Transparent }
    val fg = when { selected -> Color.Black; muted -> Color(0xFF888888); else -> Color(0xFFDDDDDD) }
    // Foundation clickable → touch tap selects; stays focusable so D-pad focus (and select-on-focus) work.
    Box(
        Modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable { onSelect() },
    ) {
        Text(label, fontSize = 15.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg, modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp))
    }
}

@Composable
private fun SectionLabel(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(3.dp).height(14.dp).background(com.applemusicktv.data.AccentStore.currentColor(), RoundedCornerShape(50)))
        Text(text.uppercase(), fontSize = 11.sp, color = Color(0xFF9A9A9A),
            fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
    }
}

@Composable
private fun StatusChip(label: String, ok: Boolean, sub: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(8.dp).background(if (ok) Color(0xFF6BCB77) else Color(0xFFFF6B6B), RoundedCornerShape(50)))
        Column {
            Text(label, fontSize = 13.sp, color = Color(0xFFCCCCCC))
            if (sub != null) Text(sub, fontSize = 10.sp, color = Color(0xFF777777))
        }
    }
}

@Composable
private fun ActionBtn(label: String, color: Color, small: Boolean = false, onClick: () -> Unit) {
    AmClickBox(
        onClick = onClick, shape = RoundedCornerShape(6.dp),
        containerColor = color, focusedColor = color.copy(alpha = 0.7f),
        focusedScale = 1.05f,
        modifier = Modifier.height(if (small) 32.dp else 40.dp),
    ) {
        // AmClickBox is a plain Box with no contentAlignment (defaults TopStart) — this inner Box's
        // own Alignment.Center did nothing without room to center WITHIN, so the label sat pinned to
        // the top instead of vertically centered. fillMaxHeight (not fillMaxSize) fixes that without
        // also grabbing all available WIDTH — that previously starved Row siblings placed next to this
        // button (e.g. the "App version" label) down to near-zero width.
        Box(Modifier.fillMaxHeight().padding(horizontal = if (small) 12.dp else 18.dp), Alignment.Center) {
            Text(label, fontSize = if (small) 11.sp else 13.sp, color = Color.White, fontWeight = FontWeight.Medium)
        }
    }
}
