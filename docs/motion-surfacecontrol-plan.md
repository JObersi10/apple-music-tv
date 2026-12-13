# Motion cover — SurfaceControl child-layer plan (the fps-vs-animate fix)

**Problem we keep hitting.** Motion album art (looping HLS video over the static cover) on the MTK
Fire TV (API 30, weak GPU):
- **SurfaceView** (current, commit `fafc14b`) = free hardware overlay plane → smooth 30fps, BUT can't
  smoothly scale/translate to follow the Compose idle "breathe" grow (buffer realloc = drift). Today
  we sidestep that by fading the video out as idle rises and letting the static cover breathe.
- **TextureView** (tried, reverted `8142f46`→`fafc14b`) = scales perfectly with layout BUT
  GPU-composites every frame → ~6fps on this GPU and dragged overall NP fps.

**The fix (Gemini-researched, 2026-12-12, grounded w/ sources).** Keep SurfaceView, but give the VIDEO
its own **child `SurfaceControl`** and animate THAT with `SurfaceControl.Transaction`:
- ExoPlayer decodes into a fixed-size child Surface (buffer size never changes).
- Breathe = `Transaction.setGeometry(control, src=Rect(0,0,w,h), dst=scaledCenteredRect, ROTATION_0)`
  — **API 29**, available on our API 30. (`setScale`/`setPosition` are API 33 — NOT needed.)
- Alpha / crossfade = `Transaction.setAlpha(control, a)` — API 29.
- Child created via `SurfaceControl.Builder().setParent(surfaceView.surfaceControl).build()`.
  **Do NOT** mutate `SurfaceView.getSurfaceControl()` itself (read-only, SV overwrites it) — always a
  child. AndroidX Camera's `SurfaceControlCompat` is a real reference for the child-under-SV pattern.
- Static Compose cover and the video child animate off the SAME scale value (one `Animatable`) so they
  stay aligned — but the video's transform goes through SurfaceControl, never the Compose/GPU pipeline.

**THE unknown — must benchmark on THIS device, don't assume.** SurfaceControl transform does NOT
guarantee the HWC keeps the layer on a hardware overlay. Scaling + alpha-blend MAY fall back to GPU
composition on MTK, which would negate the win. Benchmark first:
- Test A: baseline SurfaceView 720p HEVC, no transform (reference).
- Test B: child SurfaceControl, continuous 1.00–1.03 `setGeometry` scale.
- Test C: child SurfaceControl, animated `setAlpha`.
- Test D: two child layers, opposing alpha (true video crossfade — likely too heavy, dual decode).
- Tools: `adb shell dumpsys SurfaceFlinger` (layer composition type HWC vs GPU), Perfetto/AGI for GPU
  util + SurfaceFlinger composition time + dropped frames; `AnalyticsListener.onVideoDecoderInitialized`
  for decoder name/frame rate. **Critical comparison = A vs B.** If B keeps ~A's fps and doesn't spike
  GPU composition → ship it. If not → stay on the current fade-out approach.

**Build order (only after A-vs-B passes):**
1. Child SurfaceControl + Media3 wired, verify 720p HEVC still 30fps (Test A/B).
2. 3% breathe via `setGeometry`, synced to the static cover's Compose scale.
3. Single-player song transition (fade old child out → swap media item → fade new in when first frame
   ready; static cover carries continuity). NOT dual-decoder crossfade by default.
4. Only then experiment with dual child layers (Test D) if overlay/decoder capacity allows.
5. Reuse one Transaction (don't alloc per frame), gate updates on visibility, sync to Choreographer.

**ExoPlayer tuning for cheap looping decode (apply regardless):** `setMaxVideoSize(720,720)`,
`setMaxVideoFrameRate(30)`, `setMaxVideoBitrate(2_500_000)`, `setEnableDecoderFallback(true)`,
`REPEAT_MODE_ONE`, `VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING`; small LoadControl buffer (1.5s/6s/
0.5s/1s) — buffering ≠ decode speed. Let Media3 pick the decoder (HEVC already decodes fine here; don't
force H.264). `setFrameRate(30f, FIXED_SOURCE)` is a hint only, NOT a perf fix.

## Device tiering + the "modern surface" developer toggle (REQUIRED, not optional)

minSdk is 23. `SurfaceControl` child layers + `setGeometry`/`setAlpha` are **API 29+**, so API 23–28
devices (older Fire sticks, cheap boxes) CANNOT use the new path at all. The motion renderer must pick
a tier at runtime and degrade gracefully:

- **Tier A — modern (API ≥ 29, toggle ON, HWC keeps the overlay):** SurfaceControl child-layer path
  above. Video transform (breathe + alpha/crossfade) done at the compositor.
- **Tier B — simple (API < 29, OR the dev toggle is OFF, OR the A-vs-B benchmark showed GPU fallback
  on this device):** today's proven path — plain SurfaceView, video NOT transformed; animate ONLY the
  static Compose cover (the "grow"/breathe), and fade the video out as idle rises so the growing static
  cover is what's seen. Cheap everywhere, already shipped. This is the universal fallback.

Guard every SurfaceControl call behind `Build.VERSION.SDK_INT >= 29 && modernSurfaceEnabled` and fall
straight to Tier B otherwise. Never crash an old stick by calling a 29+ API — resolve the tier once,
up front.

**Developer toggle — "Use modern surface rendering" (default ON).** New pref (e.g.
`motion_modern_surface` in a prefs class, volatile-mirrored like the others so it applies live),
surfaced in Settings → Developer (and/or Playback). OFF forces Tier B on ANY device — doubles as the
kill-switch if SurfaceControl misbehaves on some box, and as the A/B test lever during benchmarking.
On API < 29 the toggle is shown disabled/"not supported" (it's forced OFF anyway). Log the chosen tier
(`AppLog.log("MOTION", "tier=A/B reason=…")`) so a bug report says which path ran.

**Fallback if MTK HWC won't keep the overlay:** = Tier B above. Keep today's SurfaceView +
fade-video-out-on-grow (static cover breathes). It's the proven path and already shipped.

Refs: SurfaceControl / SurfaceControl.Transaction API docs; AndroidX Camera SurfaceControlCompat;
Media3 PlayerSurface.kt (SURFACE_VIEW vs TEXTURE_VIEW); Jellyfin VideoManager (plain SV ExoPlayer).
