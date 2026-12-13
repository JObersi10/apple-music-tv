# AGENTS.md

Orientation for AI coding agents and new contributors working in this repository.
For a human-facing overview see [README.md](README.md); for deep architecture see
[docs/TECHNICAL.md](docs/TECHNICAL.md).

## What this is

A native Apple Music client for Android TV / Google TV / Fire TV. Users bring their own
Apple Music subscription; playback is for personal use only. Two parts:

- **`android/`** — the TV app. Jetpack Compose for TV, Media3 (ExoPlayer), Hilt, Retrofit +
  Moshi, Coil. Minimum SDK 23, target/compile SDK 35.
- **`server/`** — an optional PC proxy. Bun + Hono, wrapping Apple Music's web APIs. The app
  also runs fully standalone (on-device) without it.

## Repository layout

```
android/          Android TV app (Kotlin, Compose)
  app/src/main/java/com/applemusicktv/
server/           Optional Bun + Hono proxy (TypeScript)
  src/routes/     one file per API surface
docs/             Architecture, API notes, build/auth guides
fastlane/         Store / F-Droid metadata
scripts/          Dev helper scripts
```

## Build & run

Android (debug):

```bash
cd android
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  ./gradlew :app:assembleDebug
adb connect <TV_IP>
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Server:

```bash
cd server
bun install
bun run --watch src/index.ts
```

See [CONTRIBUTING.md](CONTRIBUTING.md) for the full setup and [docs/TECHNICAL.md](docs/TECHNICAL.md)
for the on-device pipeline, the auth flow, and CI.

## Conventions

- **Kotlin:** 4-space indent, 120-char lines (`.editorconfig`); `@Composable` functions are
  PascalCase; static analysis config is in `config/detekt/detekt.yml`.
- **Commits:** small and focused; describe the user-facing change. Update
  [CHANGELOG.md](CHANGELOG.md) for net features and fixes.
- **Secrets never get committed** — tokens, keystores (except the intentional debug keystore),
  `.env`, `local.properties`, and any capture files stay out of git. See [SECURITY.md](SECURITY.md).
- **TV-first:** every screen must be fully operable by D-pad; verify focus behaviour on a real
  device, it can't be checked from code alone.

## Where to look next

- Planned work and ideas: [ROADMAP.md](ROADMAP.md)
- Design tokens / component system: [DESIGN_LANGUAGE.md](DESIGN_LANGUAGE.md)
- Apple Music API notes: [docs/apple-music-api.md](docs/apple-music-api.md)
- Token / sign-in flow: [docs/mut-flow.md](docs/mut-flow.md)
