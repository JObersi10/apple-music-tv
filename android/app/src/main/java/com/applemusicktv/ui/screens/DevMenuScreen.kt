package com.applemusicktv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import com.applemusicktv.ui.components.AmClickBox
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import com.applemusicktv.util.AppLang
import com.applemusicktv.util.UpdateChecker
import com.applemusicktv.util.UpdateInfo
import com.applemusicktv.util.tr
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
    LaunchedEffect(Unit) {
        while (true) { netLogs = vm.networkLogs(); kotlinx.coroutines.delay(1000) }
    }

    // tvOS-style split view: a persistent category sidebar on the left, the selected category's
    // settings in a scrolling pane on the right. Categories are focus-to-select (moving the remote
    // onto one shows its pane), like Apple TV Settings.
    val categories = listOf(
        "Playback" to tr("Playback", "播放"),
        "Lyrics" to tr("Lyrics", "歌词"),
        "Now Playing" to tr("Now Playing", "正在播放"),
        "Audio & Sync" to tr("Audio & Sync", "音频与同步"),
        "System" to tr("System", "系统"),
        "Developer" to tr("Developer", "开发者"),
        "Logs" to tr("Logs", "日志"),
    )
    var selectedCat by rememberSaveable { mutableStateOf(0) }
    if (selectedCat > categories.lastIndex) selectedCat = categories.lastIndex

    Box(modifier.fillMaxSize().background(Color(0xFF0A0A0A))) {
      Row(Modifier.fillMaxSize()) {
        // ── Sidebar ────────────────────────────────────────────────────────
        Column(
            Modifier.width(300.dp).fillMaxHeight().background(Color(0xFF0E0E10))
                .padding(horizontal = 18.dp, vertical = 40.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(tr("Settings", "设置"), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White,
                modifier = Modifier.padding(start = 10.dp, bottom = 18.dp))
            categories.forEachIndexed { i, (_, label) ->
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
          val (cat, catTitle) = categories.getOrElse(selectedCat) { "Playback" to tr("Playback", "播放") }
          Text(catTitle, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White,
              modifier = Modifier.padding(bottom = 6.dp))

          // One shared pref, its ONE switch lives in System only. Hiding only — never disables
          // a feature or its saved value; every if (advanced) gate below still reads this pref.
          if (cat == "System") {
            Toggle(
                label = tr("Advanced", "高级设置"), on = state.advanced,
                sub = if (state.advanced) tr("Show advanced settings", "显示所有高级选项") else tr("Basic settings only — hidden options keep running", "仅显示基础设置（隐藏项仍保持生效）"),
                onToggle = { vm.setAdvanced(!state.advanced) },
            )
          }

          if (cat == "System") {
            UpdatesSection(initialUpdate)
            PhoneServerRow(state.webServerUrl, playerVm)
          }

          if (cat == "Playback") {
            SectionLabel(tr("Transitions", "切歌过渡"))
            Toggle(
                label = tr("AutoMix", "智能混音（AutoMix）"), on = pstate.autoMixEnabled,
                sub = if (pstate.autoMixEnabled) tr("Beat-matched, equal-power transitions (auto-DJ) — tempo-locks the next track when close", "节拍匹配平滑过渡（自动 DJ），节奏接近时自动对齐下一首速度")
                      else tr("Plain crossfade — no tempo matching", "普通交叉淡入淡出，不匹配节拍"),
                onToggle = { playerVm.toggleAutoMix() },
            )
            if (pstate.autoMixEnabled) {
                Stepper(
                    label = tr("AutoMix start point", "混音切入点"), value = pstate.autoMixPoint.label,
                    sub = tr("Where the beat-match begins — end of song, or mix in early (a DJ cut)", "节拍混音开始的位置（曲末或提前切入）"),
                    onDec = { if (state.advanced) playerVm.cycleAutoMixPointAll() else playerVm.cycleAutoMixPoint() },
                    onInc = { if (state.advanced) playerVm.cycleAutoMixPointAll() else playerVm.cycleAutoMixPoint() },
                )
            }
            SectionLabel(tr("Vocals & Audio", "人声与音频"))
            Toggle(
                label = tr("Apple Music Sing (Experimental)", "Apple Music 唱歌（实验性）"), on = pstate.singEnabled,
                sub = if (pstate.singEnabled) tr("Lowers centre-channel vocals (karaoke-style)", "降低中置声道人声音量（卡拉 OK 模式）") else tr("Dim lead vocals — centre-band attenuation, not true stem separation", "减弱主唱人声（中置频段衰减，非真正人声分离）"),
                onToggle = { playerVm.toggleSing() },
            )
            if (pstate.singEnabled) Toggle(
                label = tr("Sing only on vocals", "仅在演唱段落降人声"), on = pstate.singLyricGated,
                sub = if (pstate.singLyricGated) tr("Follows the synced lyrics — vocals dim only while a line is being sung, instrumentals stay full", "跟随同步歌词，仅有人声演唱时衰减，间奏保持原音量")
                      else tr("Dim vocals for the whole track (needs synced lyrics to gate by line)", "整首歌全程减弱人声（需要同步歌词才能按行触发）"),
                onToggle = { playerVm.toggleSingLyricGated() },
            )
            SectionLabel(tr("Playback", "播放"))
            var playReporting by remember { mutableStateOf(playerVm.playReportingEnabled()) }
            Toggle(
                label = tr("Report plays to Apple", "同步播放历史到 Apple"),
                on = playReporting,
                sub = if (playReporting) tr("Plays are recorded in your Apple Music listening history", "播放记录会同步至你的 Apple Music 听歌历史") else tr("Off — nothing is reported to Apple", "已关闭 — 不向 Apple 上报播放记录"),
                onToggle = { playReporting = !playReporting; playerVm.setPlayReporting(playReporting) },
            )
            Toggle(
                label = tr("Volume leveling", "音量平衡"), on = pstate.volumeLeveling,
                sub = if (pstate.volumeLeveling) tr("Even out loudness across tracks", "自动平衡不同歌曲之间的响度差异") else tr("Play each track at its own level", "按每首歌原始音量播放"),
                onToggle = { playerVm.toggleVolumeLeveling() },
            )
            Toggle(
                label = tr("Prefetch next songs", "预加载下一首"), on = pstate.prefetchEnabled,
                sub = if (pstate.prefetchEnabled) tr("Warm up the next tracks in the background (artwork, lyrics, decrypt) so they start instantly", "在后台提前准备下一首的封面、歌词与解密，切歌更快")
                      else tr("No background warm-up — each track loads when it starts", "关闭后台预加载 — 仅在开始播放时加载"),
                onToggle = { playerVm.togglePrefetch() },
            )
            SectionLabel(tr("Guest", "访客"))
            val guestEnabled by vm.guestPrefs.enabled.collectAsState()
            val guestCornerQr by vm.guestPrefs.cornerQr.collectAsState()
            Toggle(
                label = tr("Guest Queue", "访客点歌"), on = guestEnabled,
                sub = if (guestEnabled) tr("On — open \"Guest Queue\" in the Now Playing ⋯ menu to show the QR and set what guests may do", "已开启 — 在正在播放页的「⋯」菜单打开「访客点歌」显示二维码并设置权限")
                      else tr("Let phones scan a QR to search and add songs to the queue", "允许朋友用手机扫码搜索并向待播清单点歌"),
                onToggle = { vm.guestPrefs.setEnabled(!guestEnabled) },
            )
            if (guestEnabled) Toggle(
                label = tr("Guest QR on Now Playing", "播放页角落显示访客二维码"), on = guestCornerQr,
                sub = if (guestCornerQr) tr("Show a small QR in the corner while guests are allowed in", "允许访客连接时在角落显示小二维码")
                      else tr("Hidden — guests join from the ⋯ menu QR only", "已隐藏 — 仅通过「⋯」菜单打开二维码"),
                onToggle = { vm.guestPrefs.setCornerQr(!guestCornerQr) },
            )
            if (state.advanced) {
            SectionLabel(tr("Advanced Mixing", "高级混音"))
            Stepper(
                label = tr("Crossfade", "交叉淡入淡出（Crossfade）"), value = tr("%.1fs", "%.1f秒").format(state.crossfadeMs / 1000f),
                sub = tr("Overlap the end of one song into the next", "上一首结尾与下一首开头重叠过渡时长"),
                onDec = { vm.setCrossfade(state.crossfadeMs - 500) },
                onInc = { vm.setCrossfade(state.crossfadeMs + 500) },
            )
            if (pstate.autoMixEnabled) {
                Stepper(
                    label = tr("AutoMix Intensity", "AutoMix 调速幅度"), value = "±${(pstate.autoMixMaxStretch * 100).toInt()}%",
                    sub = tr("How far the next track is sped/slowed to beat-match", "匹配节拍时允许下一首歌加减速的最大幅度"),
                    onDec = { playerVm.cycleAutoMixStretch() },
                    onInc = { playerVm.cycleAutoMixStretch() },
                )
                Toggle(
                    label = tr("AutoMix Tempo-lock", "AutoMix 节拍锁定"), on = pstate.autoMixTempoLock,
                    sub = if (pstate.autoMixTempoLock) tr("Match the next track's BPM", "自动对齐下一首歌的 BPM") else tr("Equal-power fade only", "仅使用等功率淡入淡出"),
                    onToggle = { playerVm.toggleAutoMixTempoLock() },
                )
                Stepper(
                    label = tr("AutoMix Transition length", "AutoMix 过渡时长"), value = "${pstate.autoMixTransitionMs / 1000}${tr("s", "秒")}",
                    sub = tr("How long the beat-matched blend lasts", "节拍混音融合持续的时长"),
                    onDec = { playerVm.cycleAutoMixTransition(up = false) },
                    onInc = { playerVm.cycleAutoMixTransition(up = true) },
                )
            }
            SectionLabel(tr("Power", "电源与后台"))
            Toggle(
                label = tr("Background play", "后台播放"), on = pstate.backgroundPlayEnabled,
                sub = if (pstate.quitOnExit) tr("Off — Quit on exit ends the app instead", "已关闭 — 开启「退出时关闭应用」后不可用")
                      else if (pstate.backgroundPlayEnabled) tr("Keep playing when you leave the app", "切出应用后继续保持播放") else tr("Pause when the app goes to the background", "切出应用时自动暂停播放"),
                enabled = !pstate.quitOnExit,
                onToggle = { playerVm.toggleBackgroundPlay() },
            )
            Toggle(
                label = tr("Quit on exit (Low Power)", "退出时彻底关闭（省内存）"), on = pstate.quitOnExit,
                sub = if (pstate.quitOnExit) tr("End the app on exit to free memory (cold start next time)", "退出应用时直接结束进程释放内存（下次冷启动）") else tr("Keep the app resident when you leave", "退出后保持后台常驻"),
                onToggle = { playerVm.toggleQuitOnExit() },
            )
            }
          }

          if (cat == "Lyrics") {
            Stepper(
                label = tr("Lyrics size", "歌词字号"),
                value = lyricsScaleLabel(pstate.lyricsScale),
                sub = tr("Text size in the lyrics panel", "歌词面板的文字大小"),
                onDec = { playerVm.stepLyricsScale(-1) },
                onInc = { playerVm.stepLyricsScale(1) },
            )
            if (state.advanced) {
            Toggle(
                label = tr("Lyrics pronunciation", "歌词注音（罗马音/拼音）"), on = pstate.lyricsRomanize,
                sub = when {
                    pstate.jaPackDownloading -> tr("Downloading Japanese pronunciation pack (~13MB)…", "正在下载日语注音词典包（约 13MB）…")
                    pstate.lyricsRomanize -> tr("Show romaji / pinyin under non-Latin lyrics (v2 renderer)", "在非拉丁语歌词下方显示罗马音或拼音")
                    else -> tr("Off — original script only (Japanese kanji downloads a pack on first use)", "已关闭 — 仅显示原文歌词（日语注音首次开启需下载词典包）")
                },
                onToggle = { playerVm.toggleLyricsRomanize() },
            )
            SectionLabel(tr("Scrolling", "歌词滚动"))
            Toggle(
                label = tr("Smooth scrolling", "平滑滚动"), on = pstate.smoothLyricScroll,
                sub = if (pstate.smoothLyricScroll) tr("Lyrics glide between lines with a spring", "歌词行之间带弹性平滑过渡") else tr("Off — snap line to line (lighter on slow devices)", "已关闭 — 直接逐行切换（老电视更流畅）"),
                onToggle = { playerVm.setSmoothLyricScroll(!pstate.smoothLyricScroll) },
            )
            Stepper(
                label = tr("Early scroll", "提前滚动"),
                value = if (pstate.earlyScrollMs <= 0) tr("Off", "关闭") else "${pstate.earlyScrollMs} ${tr("ms", "毫秒")}",
                sub = tr("Start moving to the next line this early, so the move feels less abrupt.", "提前滚动至下一行歌词的时间，避免切行生硬"),
                onDec = { playerVm.setEarlyScrollMs(pstate.earlyScrollMs - 50) },
                onInc = { playerVm.setEarlyScrollMs(pstate.earlyScrollMs + 50) },
            )
            Toggle(
                label = tr("Seek fade-in compensation", "点歌词跳转淡入补偿"), on = pstate.seekFadeComp,
                sub = if (pstate.seekFadeComp) tr("Tapping a line jumps ~300ms before it, so the player's fade-in doesn't cut the start", "选中某行歌词时提前约 300ms 跳转，避免淡入切掉开头")
                      else tr("Off — a lyric tap seeks exactly to that line", "已关闭 — 精确跳转到该行时间点"),
                onToggle = { playerVm.setSeekFadeComp(!pstate.seekFadeComp) },
            )
            Toggle(
                label = tr("Auto-scroll unsynced lyrics", "无时间轴歌词自动滚动"), on = pstate.autoScrollUnsynced,
                sub = if (pstate.autoScrollUnsynced) tr("Lyrics without timing scroll through at the song's pace, top to bottom", "纯文本歌词按歌曲进度从上到下匀速滚动")
                      else tr("Off — scroll no-timing lyrics by hand", "已关闭 — 手动翻阅纯文本歌词"),
                onToggle = { playerVm.setAutoScrollUnsynced(!pstate.autoScrollUnsynced) },
            )
            }
            // Lyrics credits toggle removed — Spicy Lyrics requires attribution, so the footer is always on.
            Toggle(
                label = tr("Translate lyrics", "歌词翻译"), on = pstate.translateLyrics,
                sub = if (pstate.translateLyrics) tr("Showing a gloss translated into this language", "在歌词下方显示目标语言翻译")
                      else tr("Off — no translation gloss under the lyrics", "已关闭 — 不显示翻译歌词"),
                onToggle = { playerVm.toggleTranslateLyrics() },
            )
            if (state.advanced && pstate.translateLyrics) Stepper(
                label = tr("Translate language", "翻译目标语言"),
                value = com.applemusicktv.ui.viewmodel.TRANSLATE_LANGS
                    .firstOrNull { it.first == pstate.translateLang }?.second ?: pstate.translateLang,
                sub = tr("Language the gloss is translated into", "歌词翻译成的目标语言"),
                onDec = { playerVm.stepTranslateLang(-1) },
                onInc = { playerVm.stepTranslateLang(1) },
            )
            if (state.advanced && pstate.translateLyrics) Toggle(
                label = tr("   ↳ Only non-Latin lines", "   ↳ 仅翻译非拉丁语歌词"), on = pstate.translateNonLatinOnly,
                sub = if (pstate.translateNonLatinOnly) tr("Gloss only Japanese / Chinese / Korean / … lines", "仅翻译日/中/韩等非拉丁文字歌词")
                      else tr("Gloss every foreign line (skips lines already in your language)", "翻译所有外语歌词（自动跳过目标语言）"),
                onToggle = { playerVm.toggleTranslateNonLatin() },
            )
          }

          if (cat == "Now Playing") {
            Stepper(
                label = tr("Background", "背景样式"),
                value = pstate.nowPlayingBackground.label,
                sub = tr("Colour orbs, projector glow, or solid black", "动态流光、熔岩灯、投影光晕或纯黑背景（纯黑最流畅）"),
                onDec = { playerVm.stepNowPlayingBackground(-1) },
                onInc = { playerVm.stepNowPlayingBackground(1) },
            )
            if (state.advanced) Toggle(
                label = tr("Show info", "显示信息提示"), on = pstate.showNowPlayingInfo,
                sub = if (pstate.showNowPlayingInfo) tr("Display the clock and panel hints", "显示时钟与面板操作提示") else tr("Hide them for an art-only view", "隐藏提示以获得更纯粹的画面"),
                onToggle = { playerVm.toggleNowPlayingInfo() },
            )
            if (state.advanced) Toggle(
                label = tr("Media notification", "系统媒体通知"), on = pstate.mediaNotification,
                sub = if (pstate.mediaNotification) tr("Lock-screen & shade controls while playing", "播放时在系统通知/锁屏显示控制栏") else tr("No system media controls", "不显示系统媒体控制"),
                onToggle = { playerVm.toggleMediaNotification() },
            )
            // Intensity is the orb SIZE/reactivity; hidden on Black (no orbs). Remembered per mode.
            if (state.advanced && pstate.nowPlayingBackground != com.applemusicktv.ui.viewmodel.NowPlayingBackground.BLACK) Stepper(
                label = tr("Intensity", "律动强度"),
                value = intensityLabel(pstate.beatIntensity),
                sub = tr("How hard the background reacts to the beat", "背景随音乐节拍变化的幅度"),
                onDec = { playerVm.stepBeatIntensity(-1) },
                onInc = { playerVm.stepBeatIntensity(1) },
            )
            // Orb drift speed — only meaningful in Projector.
            if (state.advanced && pstate.nowPlayingBackground == com.applemusicktv.ui.viewmodel.NowPlayingBackground.PROJECTOR) Stepper(
                label = tr("Orb speed", "光晕漂移速度"),
                value = orbSpeedLabel(pstate.orbSpeed),
                sub = tr("How fast the orbs drift around", "投影光晕移动的速度"),
                onDec = { playerVm.stepOrbSpeed(-1) },
                onInc = { playerVm.stepOrbSpeed(1) },
            )
            if (state.advanced) Toggle(
                label = tr("Reduce motion", "减弱动态效果"), on = pstate.reduceMotion,
                sub = if (pstate.reduceMotion) tr("Background holds still", "背景保持静止（老电视推荐开启）") else tr("Background drifts and pulses", "背景随音乐漂移与律动"),
                onToggle = { playerVm.toggleReduceMotion() },
            )
            Toggle(
                label = tr("Low Power Mode", "低功耗流畅模式"), on = pstate.lowPowerMode,
                sub = if (pstate.lowPowerMode) tr("Simpler visuals + frees the video decoder off Now Playing (tiny blip on return)", "简化视觉特效并在离开播放页时释放视频解码器（推荐老电视开启）")
                      else tr("Full visuals + keeps video ready across tabs (seamless return)", "完整特效并在切页时保留解码器"),
                onToggle = { playerVm.toggleLowPowerMode() },
            )
            Stepper(
                label = tr("Screensaver", "屏保等待时间"),
                value = screensaverLabel(pstate.screensaverTimeoutMin),
                sub = tr("How long to wait before dimming the screen", "无操作多久后进入暗屏屏保"),
                onDec = { playerVm.stepScreensaverTimeout(-1) },
                onInc = { playerVm.stepScreensaverTimeout(1) },
            )
            if (state.advanced) Toggle(
                label = tr("Ambient screensaver", "环境光屏保"), on = pstate.screensaverKeepBackground,
                sub = if (pstate.screensaverKeepBackground) tr("Keep the moving background while dimmed", "进入屏保后保留动态背景") else tr("Fade to plain black while dimmed", "进入屏保后渐变为纯黑背景"),
                onToggle = { playerVm.toggleScreensaverKeepBackground() },
            )
          }

          if (cat == "Playback") {
            val cacheCap by playerVm.cacheCapBytes.collectAsState()
            if (state.advanced) Stepper(
                label = tr("Media cache", "媒体缓存上限"),
                value = cacheLabel(cacheCap),
                sub = tr("Cap for downloaded audio/video (album artwork is capped separately)", "已下载音视频缓存上限（专辑封面单独限制）"),
                onDec = { playerVm.stepCacheCap(-1) },
                onInc = { playerVm.stepCacheCap(1) },
            )
          }

          if (cat == "System") {
            val langOrder = listOf(AppLang.MODE_AUTO, AppLang.MODE_ZH, AppLang.MODE_EN)
            val langMode = AppLang.mode
            fun langLabel(v: String) = when (v) {
                AppLang.MODE_ZH -> "简体中文"
                AppLang.MODE_EN -> "English"
                else -> tr("Auto (CN → 中文)", "自动（国区中文）")
            }
            fun stepLang(dir: Int) {
                val i = (langOrder.indexOf(langMode).coerceAtLeast(0) + dir + langOrder.size) % langOrder.size
                AppLang.setMode(langOrder[i])
            }
            Stepper(
                label = tr("Menu language", "菜单语言"),
                value = langLabel(langMode),
                sub = tr("Auto uses Chinese for China (cn) accounts and English otherwise; switch manually anytime", "自动模式：国区账号默认中文，其他环境默认英文；可随时手动切换"),
                onDec = { stepLang(-1) },
                onInc = { stepLang(1) },
            )
            var remote by remember { mutableStateOf(playerVm.remoteOverride()) }
            val remoteOrder = listOf(
                com.applemusicktv.data.OnboardingPreferences.REMOTE_AUTO,
                com.applemusicktv.data.OnboardingPreferences.REMOTE_FIRE,
                com.applemusicktv.data.OnboardingPreferences.REMOTE_GOOGLE,
            )
            fun remoteLabel(v: String) = when (v) {
                com.applemusicktv.data.OnboardingPreferences.REMOTE_FIRE -> "Fire TV"
                com.applemusicktv.data.OnboardingPreferences.REMOTE_GOOGLE -> tr("Google TV", "Google TV / 通用")
                else -> tr("Automatic", "自动检测")
            }
            fun stepRemote(dir: Int) {
                val i = (remoteOrder.indexOf(remote).coerceAtLeast(0) + dir + remoteOrder.size) % remoteOrder.size
                remote = remoteOrder[i]; playerVm.setRemoteOverride(remote)
            }
            Stepper(
                label = tr("Remote type", "遥控器类型"),
                value = remoteLabel(remote),
                sub = tr("Google TV shows on-screen media + queue controls; Fire TV uses the Menu key", "Google TV / 通用会在屏幕显示播放与队列按钮；Fire TV 使用菜单实体键"),
                onDec = { stepRemote(-1) },
                onInc = { stepRemote(1) },
            )
            Toggle(
                label = tr("Standalone playback", "本机独立播放"), on = state.standaloneOn,
                sub = if (state.standaloneOn) tr("Decode on this device — no PC required", "直接在电视本机解码播放，无需电脑服务器") else tr("Stream through the PC server", "通过电脑代理服务器串流播放"),
                onToggle = { vm.toggleStandalone() },
            )
          }

          if (cat == "Audio & Sync") {
            // One delay drives both the beat visuals and the lyric clock. A ~200 ms display baseline is
            // built in (so this normally reads 0); Automatic adds a Bluetooth estimate on top when a BT
            // output is live. "Extra" is your own nudge on top of all that.
            Text(
                "${tr("Output: ", "当前输出：")}${pstate.avOutputLabel}",
                fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Medium,
            )
            Text(
                if (pstate.avSyncAuto && pstate.avOnBluetooth) tr("Bluetooth delay applied: +350 ms (estimated)", "已自动应用蓝牙延迟补偿：+350 毫秒（估算）")
                else tr("Standard timing", "标准同步时序"),
                fontSize = 10.sp, color = Color(0xFF999999), modifier = Modifier.padding(bottom = 4.dp),
            )
            Toggle(
                label = tr("Automatic", "自动延迟补偿"),
                on = pstate.avSyncAuto,
                sub = if (pstate.avSyncAuto) tr("Adds a Bluetooth estimate on top automatically", "连接蓝牙音箱/耳机时自动增加延迟估算")
                      else tr("Manual — only your extra below is added to the baseline", "手动模式 — 仅使用下方自定义偏移值"),
                onToggle = { playerVm.setAvSyncAuto(!pstate.avSyncAuto) },
            )
            Toggle(
                label = tr("Haptics to the music", "音乐震动反馈"), on = pstate.rumbleEnabled,
                sub = if (pstate.rumbleEnabled) tr("Controller or phone vibrates to the song, with a swell into every drop (R3 toggles too)", "手柄或手机随音乐节奏震动（手柄按 R3 也可切换）") else tr("Off — no haptics", "已关闭 — 无震动反馈"),
                onToggle = { playerVm.toggleRumble() },
            )
            if (state.advanced && pstate.rumbleEnabled) {
                Stepper(
                    label = tr("Music haptics follow", "震动跟随模式"),
                    value = if (pstate.hapticFollow == "drums") tr("The drums", "鼓点") else tr("The beat", "节拍"),
                    sub = tr("The beat: a steady pulse, firmer on each hit. The drums: kicks deep, snares crisp.", "节拍：平稳脉冲随重拍加强；鼓点：底鼓深沉、军鼓清脆"),
                    onDec = { playerVm.setHapticFollow(if (pstate.hapticFollow == "drums") "beat" else "drums") },
                    onInc = { playerVm.setHapticFollow(if (pstate.hapticFollow == "drums") "beat" else "drums") },
                )
                Stepper(
                    label = tr("Music haptics strength", "震动强度"),
                    value = "${pstate.hapticStrength} %",
                    sub = tr("How strong the vibrations are. Android's media-vibration setting can also turn them off.", "调整震动强弱（受系统媒体震动开关影响）"),
                    onDec = { playerVm.setHapticStrength(pstate.hapticStrength - 10) },
                    onInc = { playerVm.setHapticStrength(pstate.hapticStrength + 10) },
                )
                Text(tr("Try the music haptics", "测试震动效果"), fontSize = 12.sp, color = Color.White,
                    fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                Text(tr("Feel each one at the strength set above.", "按上方设定的强度感受各类震动。"), fontSize = 10.sp, color = Color(0xFF999999),
                    modifier = Modifier.padding(bottom = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionBtn(tr("Kick", "底鼓"), Color(0xFF3A3A3C), small = true) { playerVm.testHaptic("kick") }
                    ActionBtn(tr("Snare", "军鼓"), Color(0xFF3A3A3C), small = true) { playerVm.testHaptic("snare") }
                    ActionBtn(tr("Note", "音符"), Color(0xFF3A3A3C), small = true) { playerVm.testHaptic("note") }
                    ActionBtn(tr("Drop", "重低音"), Color(0xFF3A3A3C), small = true) { playerVm.testHaptic("drop") }
                }
            }
            if (state.advanced) Stepper(
                label = tr("Extra offset", "额外时间偏移"), value = "${state.lyricsOffsetMs}ms",
                sub = tr("Applies to lyrics, beat AND music-video lip-sync. Negative = earlier, positive = later", "同时作用于歌词、律动和 MV 口型同步（负值提前，正值延后）"),
                onDec = { vm.setLyricsOffset(state.lyricsOffsetMs - 10) },
                onInc = { vm.setLyricsOffset(state.lyricsOffsetMs + 10) },
            )
          }

          if (cat == "Developer") {
                SectionLabel(tr("Account", "账号状态"))
                StatusChip("Bearer Token", state.hasBearer, if (!state.hasBearer) tr("Refresh to scrape", "请点击刷新获取") else tr("Active", "正常"))
                StatusChip("Music-User-Token", state.hasMUT, state.mutSetAt?.let { "${tr("Set ", "设置于 ")}$it" } ?: if (!state.hasMUT) tr("Set via phone web server", "请通过手机网页端设置") else tr("Active", "正常"))
                StatusChip(tr("Server", "代理服务器"), state.serverOk, if (state.serverOk) tr("Reachable", "已连接") else tr("Unreachable — standalone", "未连接 — 本机独立模式"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Sign in via an in-app Apple Music browser window — captures the token, no paste.
                    ActionBtn(tr("Sign In", "登录"), Color(0xFF1A2233), small = true) { showSignIn = true }
                    ActionBtn(tr("Re-check Server", "重检服务器"), Color(0xFF1A2A1A), small = true) { vm.recheckServer(playerVm, onDone = onDataRefresh) }
                    ActionBtn(tr("Refresh", "刷新"), Color(0xFF2A2A2A), small = true) { vm.refresh(onDone = onDataRefresh) }
                    ActionBtn(tr("Replay Setup", "重新引导"), Color(0xFF2A2A1A), small = true) { playerVm.resetOnboarding() }
                    ActionBtn(tr("Clear Token", "清除 Token"), Color(0xFF3A1A1A), small = true) { vm.clearMUT() }
                    // Hard quit: stop playback + kill the process so the next launch is a true cold start.
                    ActionBtn(tr("Force Quit", "强制退出"), Color(0xFF3A1A1A), small = true) {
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

                SectionLabel(tr("Connection", "连接配置"))
                if (state.webServerUrl.isNotEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().background(Color(0xFF0D1F0D), RoundedCornerShape(10.dp)).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(tr("PHONE WEB SERVER", "手机端配网网页"), fontSize = 9.sp, color = Color(0xFF6BCB77), fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Text(state.webServerUrl, fontSize = 15.sp, color = Color.White, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                        Text(tr("Open on phone → paste Music-User-Token", "在手机或电脑浏览器打开即可粘贴 Music-User-Token"), fontSize = 11.sp, color = Color(0xFF557755))
                    }
                }
                Column(
                    Modifier.fillMaxWidth().background(Color(0xFF1A1A1A), RoundedCornerShape(10.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(tr("PC SERVER", "电脑代理服务器"), fontSize = 9.sp, color = Color(0xFF888888), fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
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
                                    cursorBrush = SolidColor(Color(0xFFFA233B)),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { vm.setPcServerIp(pcIpDraft); pcIpEditing = false; hideIme(); vm.recheckServer(playerVm, onDone = onDataRefresh) }),
                                    modifier = Modifier.fillMaxWidth().focusRequester(pcIpFocus),
                                    decorationBox = { inner ->
                                        if (pcIpDraft.isEmpty()) Text("192.168.x.x", fontSize = 13.sp, color = Color(0xFF444444), fontFamily = FontFamily.Monospace)
                                        inner()
                                    },
                                )
                            }
                            ActionBtn(tr("Done", "完成"), Color(0xFF2A2A2A), small = true) { vm.setPcServerIp(pcIpDraft); pcIpEditing = false; hideIme(); vm.recheckServer(playerVm, onDone = onDataRefresh) }
                        } else {
                            // Idle: a plain button. Focus can land here with no IME. OK opens the editor.
                            AmClickBox(
                                onClick = { pcIpEditing = true },
                                shape = RoundedCornerShape(6.dp),
                                containerColor = Color(0xFF0D0D0D), focusedColor = Color(0xFF1E1E1E),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    pcIpDraft.ifEmpty { tr("192.168.x.x — press to edit", "192.168.x.x — 按确认键编辑") },
                                    fontSize = 13.sp, color = if (pcIpDraft.isEmpty()) Color(0xFF666666) else Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                )
                            }
                        }
                        if (pcIpDraft.isNotEmpty()) ActionBtn(tr("Clear", "清除"), Color(0xFF3A1A1A), small = true) { pcIpDraft = ""; vm.setPcServerIp(""); vm.recheckServer(playerVm, onDone = onDataRefresh) }
                    }
                    if (state.pcServerIp.isNotEmpty())
                        Text("${tr("Active: ", "当前生效：")}${state.pcServerIp}:3000", fontSize = 10.sp, color = Color(0xFF6BCB77), fontFamily = FontFamily.Monospace)
                }

                SectionLabel(tr("Danger Zone", "危险操作"))
                ActionBtn(tr("Reset App", "重置应用"), Color(0xFF4A1414)) { confirmReset = true }
                Text(tr("Wipes token, pins & settings, then restarts.", "将清空 Token、置顶与所有设置并重启应用。"), fontSize = 10.sp, color = Color(0xFF775555))
                Spacer(Modifier.height(20.dp))
          }

          if (cat == "Logs") {
                // Dedicated Logs pane — the full app + network log, remote-friendly (one scroll area).
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionBtn(tr("Clear", "清空"), Color(0xFF2A2A2A), small = true) { vm.clearLogs() }
                    Text(tr("App (grey/colour) + network (blue), newest first", "应用日志（灰/彩色）+ 网络日志（蓝色），最新在前"), fontSize = 11.sp, color = Color(0xFF777777))
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(560.dp)
                        .background(Color(0xFF0D0D0D), RoundedCornerShape(8.dp)).padding(12.dp),
                    reverseLayout = true,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(netLogs.reversed()) { line ->
                        Text(line, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF6C8CD5), lineHeight = 13.sp)
                    }
                    items(state.logs.reversed()) { log ->
                        Text(log.message, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                            color = when (log.level) {
                                "ERROR" -> Color(0xFFFF6B6B); "WARN" -> Color(0xFFFFD93D)
                                "OK"    -> Color(0xFF6BCB77); else  -> Color(0xFFAAAAAA)
                            }, lineHeight = 13.sp)
                    }
                }
                SectionLabel(tr("Bug Report", "问题反馈"))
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
                Text(tr("Reset App?", "确认重置应用？"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(tr("This erases your token, pins and all settings, then closes the app.", "此操作会清除 Token、置顶内容与全部设置，并退出应用。"), fontSize = 12.sp, color = Color(0xFF999999))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionBtn(tr("Cancel", "取消"), Color(0xFF2A2A2A)) { confirmReset = false }
                    ActionBtn(tr("Reset", "重置"), Color(0xFFB22222)) {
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
                Text(tr("Phone web server", "手机端配网网页"), fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
                Text(if (enabled) tr("On — reachable on your network", "已开启 — 可在局域网访问") else tr("Off", "已关闭"), fontSize = 10.sp, color = Color(0xFF777777))
            }
            // Toggle to turn the :8080 page on/off (it's on by default).
            AmClickBox(
                onClick = { enabled = !enabled; playerVm.setWebServerEnabled(enabled) },
                shape = RoundedCornerShape(50),
                containerColor = if (enabled) Color(0xFF34C759) else Color(0xFF3A3A3C),
                focusedColor = if (enabled) Color(0xFF4AD866) else Color(0xFF5A5A5C),
            ) {
                Text(if (enabled) tr("On", "开启") else tr("Off", "关闭"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }
        }
        if (enabled && webServerUrl.isNotEmpty()) {
            Text(tr("Open on your phone to set the token and change settings:", "在手机或电脑浏览器打开以下地址设置 Token 或调整配置："), fontSize = 10.sp, color = Color(0xFF777777))
            Text(webServerUrl, fontSize = 15.sp, color = Color(0xFF6BCB77),
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
        } else if (enabled) {
            Text(tr("Connect to Wi-Fi to expose the phone page.", "连接 Wi-Fi 后即可使用手机端配网页面。"), fontSize = 10.sp, color = Color(0xFF777777))
        }
    }
}

@Composable
private fun BugReportRow(webServerUrl: String) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF161618), RoundedCornerShape(10.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(tr("Bug report / logs", "导出问题报告与日志"), fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
        if (webServerUrl.isNotEmpty()) {
            Text(tr("On your phone open:", "在手机或电脑浏览器打开："), fontSize = 10.sp, color = Color(0xFF777777))
            Text("$webServerUrl/report", fontSize = 13.sp, color = Color(0xFF6BCB77),
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
            Text(tr("Downloads a text file with app version, device, the last crash and recent logs.", "可下载包含应用版本、设备信息、最近崩溃与运行日志的文本文件。"),
                fontSize = 10.sp, color = Color(0xFF777777))
        } else {
            Text(tr("Connect to Wi-Fi to expose the report page.", "连接 Wi-Fi 后即可访问报告导出页。"), fontSize = 10.sp, color = Color(0xFF777777))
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
        checking = true; status = tr("Checking GitHub…", "正在检查 GitHub 更新…"); update = null
        scope.launch {
            val res = UpdateChecker.check(beta)
            checking = false
            res.onSuccess { info ->
                if (info == null) status = tr("You're on the latest version", "当前已是最新版本")
                else { update = info; status = null }
            }.onFailure { status = tr("Check failed — no connection?", "检查失败 — 请检查网络连接") }
        }
    }

    Column(
        Modifier.fillMaxWidth().background(Color(0xFF161618), RoundedCornerShape(10.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("App version", "应用版本"), fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium)
                Text(
                    status ?: "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE} · ${BuildConfig.GIT_SHA})",
                    fontSize = 10.sp, color = Color(0xFF777777), modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (update == null && progress < 0f) {
                ActionBtn(if (checking) tr("Checking…", "检查中…") else tr("Check for Updates", "检查更新"), Color(0xFF1C1C2E), small = true) { runCheck() }
            }
        }

        // Opt into prerelease builds. Re-checks immediately so the result reflects the channel.
        Toggle(
            label = tr("Beta updates", "测试版更新"), on = beta,
            sub = if (beta) tr("Includes prerelease builds", "接收预览测试版本") else tr("Stable releases only", "仅接收正式稳定版本"),
            onToggle = {
                beta = !beta
                com.applemusicktv.util.UpdatePreferences.setBeta(ctx, beta)
                runCheck()
            },
        )

        // An update is available → show version, notes and a download button.
        update?.let { info ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${tr("Update available: v", "发现新版本：v")}${info.version}", fontSize = 13.sp, color = Color(0xFF6BCB77), fontWeight = FontWeight.SemiBold)
                if (info.notes.isNotEmpty())
                    Text(info.notes.take(400), fontSize = 10.sp, color = Color(0xFF999999), lineHeight = 14.sp)
                // Install when the process-scope download finishes; show an error if it failed. These
                // fire no matter which Settings section was on screen when the download completed.
                LaunchedEffect(finishedApk) {
                    UpdateChecker.consumeDownloaded()?.let { installOrRequestGrant(it) }
                }
                LaunchedEffect(dlFailed) {
                    if (dlFailed) { status = tr("Download failed", "下载失败"); update = null; UpdateChecker.downloadFailed.value = false }
                }
                if (progress < 0f) {
                    val mb = if (info.sizeBytes > 0) " · %.1f MB".format(info.sizeBytes / 1024f / 1024f) else ""
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        ActionBtn("${tr("Download & Install", "下载并安装")}$mb", Color(0xFF14351F)) {
                            UpdateChecker.startDownload(ctx, info)
                        }
                    }
                } else {
                    Text("${tr("Downloading… ", "下载中… ")}${(progress * 100).toInt()}%", fontSize = 12.sp, color = Color.White)
                    Box(Modifier.fillMaxWidth().height(6.dp).background(Color(0xFF2A2A2C), RoundedCornerShape(50))) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(6.dp)
                            .background(Color(0xFFFA233B), RoundedCornerShape(50)))
                    }
                }
            }
        }
    }
}

/** Calm / Normal / Strong / Crazy for the beat-reaction multiplier. */
internal fun intensityLabel(f: Float): String = when {
    f < 0.8f -> tr("Calm", "柔和")
    f < 1.5f -> tr("Normal", "标准")
    f < 2.5f -> tr("Strong", "强烈")
    else     -> tr("Crazy", "极强")
}

internal fun orbSpeedLabel(f: Float): String = when {
    f < 0.85f -> tr("Slow", "慢速")
    f < 1.3f  -> tr("Normal", "标准")
    else      -> tr("Fast", "快速")
}

internal fun cacheLabel(bytes: Long): String = when {
    bytes <= 0L -> tr("Off", "关闭")
    // OPTIONS uses 1000*MB / 2000*MB (MB = 1024²), so label those as 1 GB / 2 GB.
    bytes >= 1000L * 1024 * 1024 -> "${bytes / (1000L * 1024 * 1024)} GB"
    else -> "${bytes / (1024 * 1024)} MB"
}

internal fun lyricsScaleLabel(f: Float): String = when {
    f < 1.1f  -> tr("Small", "小")
    f < 1.4f  -> tr("Normal", "标准")
    f < 1.8f  -> tr("Large", "大")
    else      -> tr("Huge", "特大")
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
            Text(value, fontSize = 15.sp, color = Color(0xFFFA233B), fontFamily = FontFamily.Monospace,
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
        focusedColor = Color(0xFFFA233B),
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
                    .background(if (on) Color(0xFFFA233B) else Color(0xFF3A3A3C), RoundedCornerShape(50)),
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
        Box(Modifier.width(3.dp).height(14.dp).background(Color(0xFFFA233B), RoundedCornerShape(50)))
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
        Box(Modifier.padding(horizontal = if (small) 12.dp else 18.dp), Alignment.Center) {
            Text(label, fontSize = if (small) 11.sp else 13.sp, color = Color.White, fontWeight = FontWeight.Medium)
        }
    }
}
