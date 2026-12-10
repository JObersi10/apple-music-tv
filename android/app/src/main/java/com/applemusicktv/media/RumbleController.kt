package com.applemusicktv.media

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice

/**
 * Rumbles a connected game controller to the bass. Fed the [BeatAnalyzer] energy envelope; on each
 * onset it fires a short amplitude-scaled vibration on every gamepad that has a motor. A plain TV
 * remote has no gamepad vibrator, so it's a silent no-op there — that's the auto-detect: rumble only
 * happens when an actual controller is attached.
 */
class RumbleController(context: Context) {
    private val appCtx = context.applicationContext

    /** Vibrators belonging to attached game controllers (re-scanned cheaply on demand). */
    private fun gamepadVibrators(): List<Vibrator> {
        val out = ArrayList<Vibrator>()
        for (id in InputDevice.getDeviceIds()) {
            val dev = InputDevice.getDevice(id) ?: continue
            val isGamepad = (dev.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (dev.sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            if (!isGamepad) continue
            @Suppress("DEPRECATION") val vib = dev.vibrator  // device is SDK 30; vibratorManager is 31+
            if (vib != null && vib.hasVibrator()) out.add(vib)
        }
        return out
    }

    /**
     * One-shot dump of every input device and whether it exposes a motor, so we can see what a
     * controller actually reports on this SDK-30 Fire TV (BT-HID gamepad motors are often not
     * surfaced through InputDevice.vibrator before API 31). Read it: `adb logcat -s AMRUMBLE`.
     */
    fun logDevices() {
        for (id in InputDevice.getDeviceIds()) {
            val dev = InputDevice.getDevice(id) ?: continue
            val isGamepad = (dev.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (dev.sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            @Suppress("DEPRECATION") val vib = dev.vibrator
            android.util.Log.i(
                "AMRUMBLE",
                "id=$id name='${dev.name}' sources=0x${Integer.toHexString(dev.sources)} " +
                    "gamepad=$isGamepad hasVibrator=${vib?.hasVibrator()}"
            )
        }
        android.util.Log.i("AMRUMBLE", "hasGamepadRumble=${hasGamepadRumble()} deviceVibrator=${deviceVibrator != null}")
    }

    /** True when at least one attached controller can rumble (used to auto-detect gamepad vs remote). */
    fun hasGamepadRumble(): Boolean = gamepadVibrators().isNotEmpty()

    /** True when SOME motor can fire — a controller's or the device's own. False = nothing will buzz
     *  (e.g. a PS pad on Android 11, whose rumble the OS doesn't expose, on a motor-less TV box). */
    fun hasAnyMotor(): Boolean = hasGamepadRumble() || deviceVibrator != null

    /** The phone/tablet's own vibrator, used when no game controller is attached (a plain TV box has
     *  none, so it stays a silent no-op there — exactly the gamepad-vs-remote auto-detect). */
    private val deviceVibrator: Vibrator? by lazy {
        @Suppress("DEPRECATION")
        (appCtx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.takeIf { it.hasVibrator() }
    }

    private var lastEnergy = 0f
    private var lastFireNs = 0L

    /** Intensity multiplier, 0f..2f (100% = 1f). Scales every pulse's amplitude. */
    @Volatile var strength: Float = 1f
    /** "beat" = steady pulse on every onset; "drums" = sharper, kick-weighted (ignores soft onsets). */
    @Volatile var follow: String = "beat"

    private val audio by lazy { appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }

    /** Current media volume as 0..1 — so a quiet passage buzzes gently and a loud one hits hard,
     *  instead of a flat thump that ignores how loud the music actually is. Never drops to 0 (a floor),
     *  so a low-but-audible volume still gives feedback. */
    private fun volumeScale(): Float {
        val am = audio ?: return 1f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).takeIf { it > 0 } ?: return 1f
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        return (0.35f + 0.65f * cur).coerceIn(0f, 1f)
    }

    private fun scaleAmp(amp: Int): Int = (amp * strength * volumeScale()).toInt().coerceIn(1, 255)

    /**
     * Feed the latest beat energy (0..~1). Fires on a rising bass onset with a PS5-style
     * attack-decay envelope whose punch and length scale with how hard the hit is — a soft kick
     * is a light short tap, a heavy kick is a sharp crack that falls off over ~90ms. Not a flat
     * 40ms blip every time, so it feels alive and tracks the groove instead of buzzing uniformly.
     *
     * The energy bus is already delayed by [BeatAnalyzer.latencyMs], so this is in sync with the
     * audible beat (the same offset the lyrics/visuals ride).
     */
    fun onEnergy(energy: Float) {
        if (strength <= 0f) return
        val e = energy.coerceIn(0f, 1f)
        val onset = (e - lastEnergy).coerceIn(0f, 1f)   // how hard the onset is, not just level
        // "drums" mode wants only the sharp hits (kicks/snares) — higher bar, bigger rise required.
        // "beat" mode reacts to the steady pulse too, so smaller onsets still tap.
        val drums = follow == "drums"
        val levelGate = if (drums) 0.15f else 0.10f
        val riseGate  = if (drums) 0.05f else 0.025f
        val rising = e > levelGate && onset > riseGate
        lastEnergy = e
        if (!rising) return
        // Refractory so a sustained swell doesn't machine-gun the motor (~70ms min gap).
        val now = System.nanoTime()
        if (now - lastFireNs < 70_000_000L) return
        lastFireNs = now

        val vibs = gamepadVibrators().ifEmpty { listOfNotNull(deviceVibrator) }
        if (vibs.isEmpty()) return

        // Peak amplitude is weighted toward ABSOLUTE bass level (how loud the hit is), not just the
        // onset delta — the delta alone jumped around (steady beats felt uneven, "all over the place").
        // "beat" tracks loudness so the groove is consistent; "drums" still leans on the transient so
        // kicks crack. volumeScale() (in scaleAmp) then ties the whole thing to the media volume.
        val punch = (if (drums) 0.5f * e + 0.5f * onset else 0.75f * e + 0.25f * onset).coerceIn(0f, 1f)
        val peak = scaleAmp((40 + punch * 215f).toInt())
        val effect = buildEnvelope(peak, punch)
        for (v in vibs) runCatching {
            if (effect != null) v.vibrate(effect)
            else @Suppress("DEPRECATION") v.vibrate((30 + (punch * 40)).toLong())
        }
    }

    /**
     * A short waveform that cracks to [peak] then decays — stronger hits get a longer tail. Modern
     * controllers (and most phones) honor per-step amplitudes, so this reads as a textured thump
     * rather than a square buzz.
     */
    private fun buildEnvelope(peak: Int, punch: Float): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val tail = (punch * 60f).toInt()               // 0..60ms extra on heavy hits
        val mid = (peak * 0.6f).toInt().coerceIn(1, 255)
        val low = (peak * 0.28f).toInt().coerceIn(1, 255)
        // attack(8ms,peak) → body(mid) → decay(low, scaled)
        val timings = longArrayOf(8L, 14L, (18 + tail).toLong())
        val amps = intArrayOf(peak, mid, low)
        return VibrationEffect.createWaveform(timings, amps, -1)
    }

    /**
     * Fire one representative pulse so the user can feel the current strength: a deep kick, a crisp
     * snare, a soft note, or a big drop. Scaled by [strength] exactly like live playback.
     */
    fun test(kind: String) {
        if (strength <= 0f) return
        logDevices()
        val gamepads = gamepadVibrators()
        val vibs = gamepads.ifEmpty { listOfNotNull(deviceVibrator) }
        android.util.Log.i("AMRUMBLE", "test '$kind' → ${if (gamepads.isNotEmpty()) "controller x${gamepads.size}" else "device"} (${vibs.size} motor)")
        if (vibs.isEmpty()) return
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) when (kind) {
            // kick: low, round, a little sustain
            "kick"  -> VibrationEffect.createWaveform(longArrayOf(10L, 55L), intArrayOf(scaleAmp(210), scaleAmp(70)), -1)
            // snare: short, sharp crack
            "snare" -> VibrationEffect.createWaveform(longArrayOf(6L, 12L), intArrayOf(scaleAmp(230), scaleAmp(40)), -1)
            // note: light tap
            "note"  -> VibrationEffect.createOneShot(18L, scaleAmp(95))
            // drop: build then a heavy hit
            "drop"  -> VibrationEffect.createWaveform(
                longArrayOf(40L, 40L, 14L, 90L),
                intArrayOf(scaleAmp(60), scaleAmp(120), scaleAmp(255), scaleAmp(110)), -1)
            else    -> VibrationEffect.createOneShot(30L, scaleAmp(180))
        } else null
        for (v in vibs) runCatching {
            if (effect != null) v.vibrate(effect) else @Suppress("DEPRECATION") v.vibrate(40L)
        }
    }

    fun stop() {
        lastEnergy = 0f
        gamepadVibrators().forEach { runCatching { it.cancel() } }
        runCatching { deviceVibrator?.cancel() }
    }
}
