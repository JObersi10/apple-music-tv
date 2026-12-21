<div align="center">

![Apple Music TV](images/banner.svg)

# Apple Music TV

**A native, open-source Apple Music client for Android TV, Google TV, and Fire TV** — NVIDIA Shield, Chromecast with Google TV, and the Fire TV Stick included. Standalone, on-device playback; bring your own subscription.

[![Download APK](https://img.shields.io/badge/Download-APK-FA233B?style=for-the-badge&logo=android&logoColor=white)](https://github.com/JObersi10/apple-music-tv/releases/download/dev/app-debug.apk)
[![Releases](https://img.shields.io/badge/All-Releases-333?style=for-the-badge&logo=github&logoColor=white)](https://github.com/JObersi10/apple-music-tv/releases)

![status](https://img.shields.io/badge/status-active-brightgreen) ![platform](https://img.shields.io/badge/platform-Fire%20TV%20%7C%20Android%20TV%20%7C%20Google%20TV-blue) ![license](https://img.shields.io/badge/license-GPL--3.0-blue)

<br>

<img src="images/nowplaying.gif" alt="Now Playing demo" width="640">

</div>

> Bring your own Apple Music subscription. Streams are decrypted locally for personal playback only. Not affiliated with Apple. No analytics, no tracking, no backend of our own — see **[Privacy](PRIVACY.md)** for every service the app talks to and why.

---

## Features

- **Listen Now, Browse, Library, Search** — Apple's real editorial shelves, laid out for a remote.
- **Now Playing** with a live, beat-reactive album-colour background, **motion album art**, and **word-by-word synced lyrics** — plus **translation** and **pronunciation** (romaji / pinyin, downloadable kanji pack) in your language.
- **Apple Music Sing** — attenuate the lead vocal so you can sing along, with an adjustable amount (and an optional "only while a line is sung" mode).
- **AutoMix** — beat-matched, tempo-locked crossfades between tracks, like a DJ set.
- **Radio tab** — Apple Music radio shelves plus a keyless internet-radio directory, with **Shazam** song ID for whatever's playing.
- **Artist pages, playlists, albums** — full catalog navigation with an immersive artist hero.
- **Music videos** and **radio / stations** — all playable.
- **Uploaded & iTunes-Match songs** from your own library play too.
- **Guest queue** — friends scan a QR with their phone to add or reorder songs, with TV-side permission levels.
- **Game controller support** — map tabs, transport and the menu to a gamepad, with optional **rumble to the bass**. Also installs and works on **phones / tablets** (touch).
- **Background playback**, Picture-in-Picture, and an ambient **screensaver**.
- **In-app updates** — checks GitHub Releases and updates itself (stable or beta channel).
- **Runs standalone on the TV** — a pure-Kotlin Widevine pipeline decrypts each song on-device, no computer required. An optional PC proxy server is also supported, with **automatic rediscovery** (mDNS) when its address changes.

---

## Screenshots

<div align="center">

**Now Playing — live album-colour background + word-synced lyrics**

[![Now Playing](images/now-playing.png)](images/now-playing.png)

</div>

| Listen Now | Browse |
|:---:|:---:|
| [![Listen Now](images/listen-now.png)](images/listen-now.png) | [![Browse](images/browse.png)](images/browse.png) |
| **Library** | **Search** |
| [![Library](images/library.png)](images/library.png) | [![Search](images/search.png)](images/search.png) |
| **Music Video** | **Categories** |
| [![Music Video](images/music-video.png)](images/music-video.png) | [![Categories](images/category.png)](images/category.png) |

---

## Installation

1. **Install the APK** — pick whichever is easiest:

   - **Downloader app (easiest on Fire TV).** Install [Downloader](https://www.amazon.com/dp/B07TXNBP5F) from the Amazon Appstore, open it, and type the code **[`1421892`](http://aftv.news/1421892)** to download and install the latest build.
   - **ADB sideload.** Grab the [latest build](https://github.com/JObersi10/apple-music-tv/releases/download/dev/app-debug.apk) (or any from [Releases](https://github.com/JObersi10/apple-music-tv/releases)) and:
     ```bash
     adb connect <TV_IP>
     adb install -r app-debug.apk
     ```
2. **Sign in to Apple Music** — on first launch the TV shows a QR code. Scan it with your phone. Your phone may warn that the site is **unsafe / not private** — that's expected (the TV serves the page over a self-signed HTTPS certificate on your local network); tap **Continue / Proceed anyway** to open it. Then either:
   - **Sign in with your Apple ID** through the on-screen flow — your phone relays the typing to the TV, which never sees your password, or
   - **Paste a Music-User-Token** directly.

   No token extraction needed. If you'd still rather not type on the TV, the companion app **[AM MUT Extractor](https://github.com/JObersi10/am-mut-extractor)** signs you in on your phone and hands back a token to paste. [More on tokens →](docs/TECHNICAL.md#getting-your-music-user-token)

Standalone mode needs no server. The optional PC proxy path is described in the [technical guide](docs/TECHNICAL.md#optional-pc-proxy-server).

---

## Development

Built with Jetpack Compose for TV, Media3 (ExoPlayer), Hilt, Retrofit/Moshi and Coil. The optional proxy server is a Bun + Hono app wrapping Apple Music's web APIs.

Architecture, the on-device Widevine/CENC pipeline, the auth flow, CI, and build notes live in **[docs/TECHNICAL.md](docs/TECHNICAL.md)**. Remote-control mapping, voice-remote/intent automation, and troubleshooting are in **[docs/CONTROLS.md](docs/CONTROLS.md)**. Deeper dives: [Apple Music API notes](docs/apple-music-api.md) · [MUT flow](docs/mut-flow.md) · [Projector mode](docs/PROJECTOR_MODE_NOTES.md).

See [CONTRIBUTING.md](CONTRIBUTING.md) to build it, [PRIVACY.md](PRIVACY.md) for exactly which services the app calls and why, [SECURITY.md](SECURITY.md) for token handling, and [ROADMAP.md](ROADMAP.md) for what's planned.

---

## Star History

<a href="https://www.star-history.com/?repos=jobersi10%2Fapple-music-tv&type=date&legend=top-left">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=jobersi10/apple-music-tv&type=date&theme=dark&legend=top-left" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=jobersi10/apple-music-tv&type=date&legend=top-left" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=jobersi10/apple-music-tv&type=date&legend=top-left" />
 </picture>
</a>

## Credits

The Apple Music decryption workflow was adapted from [gamdl](https://github.com/glomatico/gamdl) (MIT) and relies on [pywidevine](https://github.com/devine-dl/pywidevine) (GPL-3.0).

**Lyrics** are provided by [Spicy Lyrics](https://spicylyrics.org) via its API. The **Spotify-search → Spicy lyrics** lookup and the **"Lyrics Renderer v2"** Canvas renderer (spring physics, gradient wipe, romanization, and the "lavalamp" dynamic background) are adapted from [spicy-player](https://github.com/TheX24/spicy-player) (AGPL-3.0) — whose own lyrics renderer derives from [Spicy Lyrics](https://github.com/Spikerko/spicy-lyrics). Those ported files remain under the AGPL-3.0; GPL-3.0 §13 permits combining them with this project.

Full attribution for every third-party component is in **[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)**.

## License

Licensed under **[GPL-3.0](LICENSE)**. Third-party components retain their own licenses (see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)).

## Disclaimer

For personal and educational use. Apple Music, its content, and its trademarks belong to Apple. This project is not affiliated with, or endorsed by, Apple.
