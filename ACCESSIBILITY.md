# Accessibility

Apple Music TV is built for a living-room, 10-foot experience, and I try to keep it usable for everyone. This is an honest statement of where it stands — it's a hobby project, so it's a work in progress, not a certified audit.

## What's supported

- **Full D-pad / remote navigation.** Every screen is operable with a TV remote; focus is always visible (highlighted tiles, focused controls).
- **Game controller** navigation as an alternative to the remote.
- **Touch** support on phones, tablets, and touch-capable devices.
- **Reduce Motion / Low Power mode** — drops the heavier animations (reactive background, motion artwork effects, lyric glow/blur) for a calmer, lighter interface.
- **Readable lyrics** — adjustable lyric size, high-contrast active line, and optional **translation** and **pronunciation** (romaji / pinyin) for following along.
- **Large, high-contrast Now Playing** layout intended to be legible from across a room.
- Works at the system display size and respects light/dark theming where the platform provides it.

## Known limitations

- **Screen-reader (TalkBack) support is incomplete.** Many controls are reachable by D-pad but not all are fully labeled for spoken feedback yet.
- Some dynamic visual effects can be busy; use **Reduce Motion** if that's a problem.
- The app targets TV form factors first, so a few touch-only affordances on phones are still rough.
- Captions/lyrics depend on the source having synced lyrics; not every track does.

## Reporting a barrier

If something is hard or impossible to use, please [open an issue](https://github.com/JObersi10/apple-music-tv/issues) describing your device, how you navigate (remote, controller, touch, screen reader), and what got in the way. Accessibility reports are genuinely welcome and get priority.
