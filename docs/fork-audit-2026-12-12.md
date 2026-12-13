# Fork audit — JObersi10/apple-music-tv (2026-12-12, retry)

Method: unauthenticated public GitHub API via curl. Fork list:
`GET /repos/JObersi10/apple-music-tv/forks?per_page=100` → **11 forks**.
Per-fork diff: `GET /repos/JObersi10/apple-music-tv/compare/main...<owner>:<default_branch>`.
No rate-limit hit. Baseline is upstream `main`; our working branch
`feat/radio-artist-shazam-v2` is far ahead of `main`, so anything already in the
feat branch (Spicy lyrics + v2 renderer, translation/romanization, AutoMix,
Radio+Shazam, uploaded/MV playback, motion artwork, QR guest queue, standalone
playback, play reporting, settings split-view) is marked skip/duplicate below.

## Table

| Fork | What changed | Adopt? | Why / files |
|---|---|---|---|
| passs0/Apple-Music-TV (3 commits, pushed 2026-12-10) | SF Pro font family bundled (`res/font/sf_pro_*.ttf` ×4) wired into Material3 `Typography` (`ui/theme/Theme.kt` +40/-2); release buildType with minify+shrink (debug signing, `proguard-rules.pro`); README rework | **skip fonts / maybe typography wiring** | ⚠️ **SF Pro is Apple-proprietary — not legally redistributable** in a public repo/APK. The Typography-override pattern itself is fine if we ever swap to a licensed font, but there is nothing to adopt today. The release-minify block is generic Gradle (consider independently for startup size — see startup research in muse handoff). |
| AK9810/apple-music-tv (89 commits, 117 files, pushed 2026-11-14, v1.8 vs fork-base 1.2) | Mature downstream on an older base: full EN + Simplified-Chinese i18n (`values/strings.xml` + `values-zh` ~420 lines each, `util/AppLanguage.kt` AppCompat per-app locales, `media/PageStrings.kt` localizing the :8080 web pages, `PageLang`/`UiString`); **frame-time dev overlay** (`ui/components/FrameTimeOverlay.kt`, `util/FrameTimeStats.kt`, `FrameStatsPreferences`, tests); **companion phone-app module** (`android/companion/`, WebView shell served at `:8080/companion.apk`, native `media-user-token` capture); **iOS Shortcut** token sender (`shortcut/`, signed `.shortcut` served from assets); unit tests (`CencDecryptorTest`, `FrameTimeStatsTest`, `FormBodyTest`, … + `testOptions.isReturnDefaultValues`); `resourceConfigurations += ["en","zh"]` APK shrink; `ui/theme/Motion.kt` MotionBudget constants + ADR/perf-baseline docs; `server/stream_decrypt.py` proxy-env fix (`trust_env=False`, `AM_HTTP_PROXY`/`AM_CA_BUNDLE`) + TLS-hint in `stream.ts`; MainActivity `exitApp` (back quits, no PiP/background); many screen/VM edits against pre-V2 upstream screens | **yes (selective)** | Adopt the small, conflict-free pieces: (1) `stream_decrypt.py` proxy fix + `stream.ts` cert hint — real bug class (VPN MITM breaks decrypt while browse works), tiny patch; (2) FrameTimeOverlay/FrameTimeStats — directly useful for our MTK perf guessing (gfxinfo over-reports jank here); (3) `resourceConfigurations` + `testOptions` one-liners; (4) port `CencDecryptorTest` if the decryptor API matches. **Maybe:** i18n (large; their strings map to pre-V2 screens, ours diverged — re-extraction needed), companion module (we have the separate AM MUT Extractor repo; in-tree `:8080`-served is slicker but a big add), iOS Shortcut (iOS-only niche), MotionBudget constants (skim numbers only). **Skip:** screen/VM diffs (based on old Home/Artist/NowPlaying pre-V2 — conflicts, and we already have equivalents), `exitApp` divergence (we deliberately want background playback/PiP). |
| kaosZL/zl-music-tv (18 commits, 68 files, pushed 2026-10-16) | **LX Music engine**: QuickJS hosting LX userApi scripts + Kuwo (`kw`) SDK in `assets/lx-engine/` (kwsdk.js 1728 lines), on-device engine (`data/lx/LxEngine.kt`, `LxScriptStore`, `LxMapper`, `LocalPlaylistStore`), a `MusicSource` abstraction (`data/source/MusicSource.kt`), plus a Node `zl-bridge/` server (9.2k-line bundled `server.bundle.cjs`); also adds a `QrCode.kt` util | **maybe (concept) / skip (code)** | The pluggable-source abstraction is the interesting idea; the implementation is huge, Chinese-platform scraping (Kuwo/LX user scripts) with its own legal grey zone, and an opaque pre-bundled server blob — not adoptable as-is for an Apple Music client. Their `QrCode.kt` duplicates our QR guest queue (already shipped, different implementation). Note the `MusicSource` interface shape if we ever want alternate sources. |
| elmanr1206-ship-it/apple-music-tv | 0 commits ahead of main, 0 files (identical) | skip | No changes. |
| gitzj5566/apple-music-tv | 0 ahead (identical) | skip | No changes. |
| lover520f/apple-music-tv-2026 | 0 ahead (identical) | skip | No changes. |
| cooblog/apple-music-tv | 0 ahead (identical) | skip | No changes. |
| l39881035-star/apple-music-tv | 0 ahead (identical) | skip | No changes. |
| maoshuochen/apple-music-tv | 0 ahead (identical) | skip | No changes. |
| dddddassas/apple-music-tv | 0 ahead (identical) | skip | No changes. |
| wabisabi926/apple-music-tv | 0 ahead (identical) | skip | No changes. |

## Bottom line

- Only **3 of 11 forks diverge at all**; 8 are untouched mirrors.
- The one fork worth mining is **AK9810**, and only cherry-picked pieces:
  the `stream_decrypt.py` proxy/TLS fix, the frame-time overlay, the two
  one-line Gradle win (`resourceConfigurations`, testOptions), and possibly
  its CENC unit tests. Everything screen-shaped conflicts with our V2 work.
- **passs0** is fonts-only — flagging again: SF Pro bundled in a public repo
  is not legally redistributable; their README/APK carry that risk, we should not copy it.
- **kaosZL** is a different product direction (LX/Chinese sources); note the
  `MusicSource` abstraction, adopt nothing.
- No code was modified for this audit; compare JSON left in `temp/compare-*.json`.
