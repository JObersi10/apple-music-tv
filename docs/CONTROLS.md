# Controls, automation & troubleshooting

Everything about *using* the app day-to-day: the remote/D-pad mapping, how to drive it from a
voice remote or a script, and what to try when something looks wrong. Architecture, build steps
and the auth flow live in [TECHNICAL.md](TECHNICAL.md) — this doc is the user-facing reference.

## Using it with the remote

| Button | What it does |
|---|---|
| ← ↑ → ↓ | Move between cards, rows and the top nav bar (Listen Now / Library / Search / Now Playing / Dev). |
| OK | Play a song/station, or open an album / playlist / artist. |
| Hold OK | Context menu — Play Next, Add to Queue, Go to Artist/Album, Create Station, Add to… (library/playlist), Love/Dislike, Get Info. Options vary a little by screen. |
| Back | Library / Search / Now Playing / Browse / Dev → **Listen Now**. From Listen Now, Back shows an exit confirmation (the app backgrounds, music keeps playing — it's never killed from here). |
| Menu (Fire TV remotes) | On Now Playing: toggle the queue/lyrics panel. Elsewhere: jump to Now Playing. Remotes with no Menu key (Google TV, Chromecast, Onn) get an extra on-screen button on Now Playing instead. |
| Play/Pause, Next, Previous, Rewind/FF | Work anywhere in the app (media-session + key routing). Rewind/FF seek ±15s. |

**In Now Playing:**

| Button | What it does |
|---|---|
| any key | Wakes the chrome (controls fade back in; they hide again after a few seconds of no input). |
| Focus the progress bar, then ← / → | Scrub ±10s per press with a ghost cursor; OK commits the seek. |
| ··· menu | Shuffle, Repeat, Love/Dislike, AutoMix, Autoplay, Sleep Timer, Sing, Get Info, Go to Artist/Album, Guest Queue, Screensaver. |

**Game controller** (Bluetooth/USB gamepad): R1/L1 = next/prev tab, Options/Start = Menu, Y/Square =
play/pause, L2/R2 = seek ±15s (not skip), Triangle = menu. Optional rumble-to-the-bass in Settings.

## Voice assistants & automation

The app accepts simple commands as Android intents — a voice remote, Tasker-style tool, or a
script can drive it the same way these are tested in development:

```bash
# start a station / playlist / song (opens the app if needed, shows the player once it starts)
adb shell am start -n com.applemusicktv/.MainActivity --es play ra.978194965    # Apple Music 1
adb shell am start -n com.applemusicktv/.MainActivity --es play pl.<playlist-id>
adb shell am start -n com.applemusicktv/.MainActivity --es play <catalog-or-library-song-id>

# or a plain music.apple.com link, via a VIEW intent
adb shell am start -a android.intent.action.VIEW -d "https://music.apple.com/us/album/...?i=<id>" com.applemusicktv/.MainActivity

# control the player
adb shell am start -n com.applemusicktv/.MainActivity --es cmd next         # next | prev | pause | play | toggle
adb shell am start -n com.applemusicktv/.MainActivity --es cmd favorite     # love the current song
adb shell am start -n com.applemusicktv/.MainActivity --es cmd unfavorite
```

IDs are whatever's in an Apple Music link: stations are `ra.…`, playlists `pl.…` (catalog) or `p.…`
(library), library songs `i.…`, everything else (albums, catalog songs) is a plain numeric id.
`handleIntent`/`parsePlayTarget` in `MainActivity.kt` is the single place that parses these —
extend it there if a new id shape needs handling.

## Troubleshooting

| Problem | Try this |
|---|---|
| "Server unreachable" banner | Harmless if you're not using the optional PC proxy — the app plays standalone, fully on-device. If you *are* running the proxy, check it's still up (`bun run --watch src/index.ts`) and the TV has the right IP in Settings → System. |
| Asked to sign in again out of nowhere | Your Music-User-Token expired or was invalidated — a notification should already explain it. Re-pair via the QR on first-run, or Settings → System → phone server, same as initial setup. |
| No sound, or playback fails right after it looked ready | Most common cause: the Apple ID has **Explicit Content Restriction** turned on (iOS Settings → Screen Time → Content & Privacy, or Mac Music → Settings → Restrictions) — Apple silently refuses playback for explicit tracks on that account. Turn it off and re-pair the token. Otherwise, confirm the subscription itself is active. |
| A song keeps skipping immediately | It may be a withdrawn/DRM-dead release on Apple's side (the app auto-skips these without retrying) — try the same title from a different album/release if one exists. |
| Music video plays at a lower resolution than expected | Expected without an active HDCP link on the display — protected HD needs it; the app automatically steps down instead of failing. |
| Something looks stale after an update | Settings → Playback → clear media cache, or Settings → System → "Recheck server" (if using the proxy). |
| Need real diagnostics | Open `http://<TV-IP>:8080/bug-report` from a phone on the same network — network log, app log and the last crash, ready to attach to an issue. |

## How it works (short version)

Unlike web-player wrappers, there's no WebView and no Apple web page involved at runtime. The
Compose UI talks to a view model (`PlayerViewModel`, Media3/ExoPlayer) that gets its media either:

```
┌────────────────────── Apple Music TV (native Kotlin/Compose) ───────────────────────┐
│  Compose UI (Jetpack Compose for TV)                                                │
│    │                                                                                 │
│    ▼                                                                                 │
│  PlayerViewModel  ──  Media3 ExoPlayer  ──  MediaSession (lock-screen / BT controls) │
│    │                                                                                 │
│    ├── STANDALONE (default): AppleDirectClient talks straight to Apple's amp-api /   │
│    │   webPlayback; Widevine (and, for lossless/Atmos profiles, native FairPlay via  │
│    │   "Hiro") licensing + decrypt happen ON-DEVICE. No computer involved.           │
│    │                                                                                 │
│    └── Optional PC proxy (Bun + Hono, `server/`): same amp-api calls, but license    │
│        acquisition + decrypt run on the computer and the app streams a plain file.  │
│                                                                                       │
│  Remote keys / intents ─► MainActivity ─► PlayerViewModel / NavigationViewModel      │
└───────────────────────────────────────────────────────────────────────────────────────┘
```

Full detail — the on-device Widevine/CENC pipeline, the FairPlay ("Hiro") path, the proxy's
routes, and the auth/token flow — is in [TECHNICAL.md](TECHNICAL.md).

## Code map

| Path | What's inside |
|---|---|
| `android/app/src/main/java/com/applemusicktv/MainActivity.kt` | Remote-key routing, intent/automation entry points (`--es play` / `--es cmd`, VIEW deep links), PiP. |
| `android/app/src/main/java/com/applemusicktv/ui/` | Compose screens (`screens/`), shared components (`components/AmComponents.kt`), view models (`viewmodel/`). |
| `android/app/src/main/java/com/applemusicktv/media/` | ExoPlayer audio processors (gain/loudness, vocal attenuation, beat/AutoMix), the FairPlay ("Hiro") provisioning stack, `PlaybackNotificationService`. |
| `android/app/src/main/java/com/applemusicktv/data/` | Preferences (SharedPreferences-backed StateFlows), repositories, the standalone (`DirectMusicDataSource`/`DirectBrowseSource`) and proxy data paths. |
| `android/app/src/main/java/com/applemusicktv/lyrics/spicy/` | The word-synced lyrics Canvas renderer (layout, animation, romanization, parsing). |
| `server/src/routes/` | The optional PC proxy's Apple-API routes (streaming, lyrics, browse, library, auth). |
| `server/*.py` | The decrypt pipelines the proxy shells out to (`stream_decrypt.py` audio, `mv_decrypt.py` music videos). |
