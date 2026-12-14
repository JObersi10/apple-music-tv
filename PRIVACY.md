# Privacy

Apple Music TV is open source and has **no backend of its own, no analytics, no
telemetry, no ads, and no tracking**. Nothing is ever sent to the developer. You sign in
with your own Apple Music subscription and the app talks to Apple directly — the same way
the official app does. This page lists **every** external service the app can contact,
why, and what's sent, so you can verify it yourself (it's all in the source).

## TL;DR

- **No developer server exists.** There is no account to create with us and no data we
  receive. The optional proxy server runs on **your own computer**, not ours.
- **Your Apple token stays on your devices.** It's stored locally on the TV (and, if you
  run the proxy, on your own machine). It is never sent to the developer or any third party.
- **Your Apple ID password is never seen by the app.** Sign-in happens on Apple's own page;
  the phone relay types into Apple's form, or you paste a token you generated yourself.
- **Most third-party calls are opt-in or feature-triggered** (translation, lyrics lookup,
  radio, song-ID, updates). Turn the feature off and the call doesn't happen.

## Everything the app can contact

### Apple (the core — your own subscription, same hosts as the official app)

| Host | Why | What's sent |
|---|---|---|
| `amp-api-edge.music.apple.com`, `amp-api.music.apple.com` | Catalog, library, search, home, stations, recommendations, ratings, stream asset URLs | Apple developer token + your Music-User-Token |
| `play.itunes.apple.com` (+ `mvod.itunes.apple.com` segments) | Stream playback + Widevine license (the `ctrp` streams) | Your token; the track being played |
| `*.mzstatic.com` | Album artwork and motion art | Nothing personal (image requests) |
| `music.apple.com`, `js-cdn.music.apple.com` | Developer-token scrape (MusicKit JS) + the sign-in WebView | Your sign-in happens here, on Apple's own page |
| `universal-activity-service.itunes.apple.com` | **Play reporting** so TV plays show in your Apple history — **off by default, opt-in** | Your token; what you played |
| `www.apple.com/support/systemstatus` | The "Apple status" health check in Settings | Nothing |

### Lyrics (tried in fallback order)

| Host | Why | What's sent |
|---|---|---|
| `api.spicylyrics.org` | Primary word-synced lyrics | Needs a Spotify track id (below) |
| `api-partner.spotify.com`, `open.spotify.com` | Anonymous (no login) Spotify search to resolve that track id | The track's **title / artist / duration** to find a match |
| `lrclib.net` | Open lyrics fallback | Track **title / artist / album / duration** |
| Apple lyrics | via the `amp-api` hosts above | Your token |

### Other features

| Host | Why | What's sent | Optional? |
|---|---|---|---|
| `spclient.wg.spotify.com` | Anonymous audio analysis (BPM / key / energy) for **AutoMix** | Track id only | Only when AutoMix is on |
| `de1.api.radio-browser.info` | The internet-radio station directory | Search terms / country | Only in the Radio tab |
| Shazam | **Radio song-ID** — runs on **your proxy machine**: it grabs an ~8-second snippet of the radio stream and identifies it | A short audio snippet, from your machine | Only when identifying radio |
| `translate.googleapis.com` | **Lyric translation** (keyless) | The lyric lines to translate | Only when translation is on |
| Google Widevine provisioning | DRM device provisioning via Android's MediaDrm (standard Android, not an Apple call) | Standard CDM provisioning request | Required for playback |
| `ipapi.co` | Region / storefront detection | Your IP address → your country | — |
| `api.github.com` | In-app update checks (and downloads) | Standard update request | Only if you check for updates |
| `repo1.maven.org` | Downloads the Japanese dictionary for kanji pronunciation | Nothing personal | Only if you enable JP pronunciation |

### Your own network (not external)

- The optional **PC proxy** (`:3000`) and the **phone setup server** (`:8080`) run on your
  own LAN. mDNS is used to rediscover the proxy if its address changes. None of this leaves
  your network. The phone sign-in relay uses a self-signed HTTPS cert baked into the app.

## What the app never does

- No analytics, crash reporting, advertising IDs, or usage tracking of any kind.
- No developer-owned server receives anything — there is nothing to opt out of on our side.
- No access to your contacts, location (beyond coarse region from your IP for storefront),
  photos, or other apps.
- Your Apple ID password is never read, stored, or transmitted by the app.

## Honest caveats

- Looking up lyrics necessarily sends a track's **title and artist** to third-party lyric
  services (Spicy / Spotify / LRCLIB). That's metadata about what you're playing, not your
  identity.
- If you enable **translation**, lyric text goes to Google's public translate endpoint.
- If you use **radio song-ID**, a short audio snippet of the stream goes to Shazam from
  your proxy machine.
- `ipapi.co` sees your IP to pick the right Apple storefront.

You can disable the optional features (translation, AutoMix, radio, play reporting, updates)
to avoid their calls, run **standalone** (no proxy) or **self-host the proxy**, and read
every request in the source. Not affiliated with Apple; streams are decrypted locally for
your personal playback only.
