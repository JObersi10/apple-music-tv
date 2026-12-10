package com.applemusicktv.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Apple Music Sing-style vocal attenuator — a centre-channel subtraction, not a stem separator.
 *
 * Proper mid/side per stereo sample: `mid = 0.5(L+R)`, `side = 0.5(L−R)`. Vocals are centre-panned
 * → they live in the mid. Band-pass the MID around the vocal range (TWO one-pole LPs cascaded
 * on each side for a steeper 12 dB/oct skirt: `lpHigh2` at 9 kHz, `lpLow2` at 120 Hz, so
 * `midBand = lpHigh2 − lpLow2` is the 120 Hz–9 kHz content of the mid) and subtract ONLY that
 * from the mid: `midOut = mid − mix*midBand`, then
 * `L = midOut + side`, `R = midOut − side` — the stereo side (wide instruments/reverb) is left
 * fully intact. At mix=1.0 centred vocals in-band cancel strongly while the stereo field stays,
 * which sounds like vocal removal rather than a flat volume drop. The wider band bites harder on
 * sibilance/air than the original 200 Hz–4 kHz recipe, at the cost of thinning more centre
 * content — it can still never be stem-quality separation. ~6 multiplies per sample, zero
 * allocation on the hot path.
 *
 * Limits (inherent to mid/side subtraction, no way around them without real stems): centre-panned
 * bass/kick/snare in the 120 Hz–9 kHz range thins out with the vocal, hard-panned or heavily
 * reverberant vocals are only partly caught, and pushing [mix] to 1.0 leaves a hollow, karaoke-
 * backing-track hole rather than silence. Stereo only — mono downmixes pass through untouched.
 *
 * Gated three ways, all set from outside (the player wiring owns the user setting + per-track flag):
 *  - [enabled] — the app-wide Sing toggle (Settings → Audio, default OFF).
 *  - [allowed] — the current track's `Song.isVocalAttenuationAllowed`; a track Apple hasn't cleared
 *    for Sing stays untouched even with the toggle on.
 *  - [mix] — attenuation strength 0..1.
 * When the effective target is 0 and any in-flight ramp has settled this is a straight pass-through
 * with no math on the hot path, same as [GainProcessor] when disabled. The effective mix is ramped
 * (~16 ms time constant) toward its target so toggling Sing — or a track change flipping [allowed] —
 * never clicks or zippers.
 *
 * Sits AFTER [BeatProcessor] in the chain (see [BeatAwareRenderersFactory]) so beat/BPM analysis
 * always sees the un-attenuated signal: sing-along processing must not change tempo detection.
 */
class VocalAttenuationProcessor : BaseAudioProcessor() {

    private var isFloat = false
    private var channels = 2
    private var sampleRate = 44100

    // One-pole coefficients a = 1 - exp(-2π·fc/Fs), recomputed per format in onConfigure.
    private var aHigh = 0f
    private var aLow = 0f
    private var mixRamp = 0f

    // Band-pass state on the mono mid (2 poles per side), plus the click-free ramped mix.
    private var lpHigh = 0f
    private var lpHigh2 = 0f
    private var lpLow = 0f
    private var lpLow2 = 0f
    private var smoothedMix = 0f
    private var lastLoggedActive: Boolean? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> {
                isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
                channels = inputAudioFormat.channelCount.coerceAtLeast(1)
                sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
                fun a(hz: Float) = 1f - exp(-2f * Math.PI.toFloat() * hz / sampleRate)
                aHigh = a(9000f)
                aLow = a(120f)
                mixRamp = a(10f)   // ~16 ms time constant — fast enough to feel instant, slow enough not to click
                inputAudioFormat
            }
            else -> AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)

        // Mono has no centre to isolate (L+R would subtract the whole signal) — pass through.
        // Non-stereo (mono/surround) has no clean centre to isolate — pass through untouched.
        val target = if (enabled && allowed && channels == 2) mix.coerceIn(0f, 1f) else 0f
        if (channels != 2) smoothedMix = 0f
        // One log line per on/off transition (toggle, track-change gate flip), never per buffer.
        val active = target > 0f
        if (active != lastLoggedActive) {
            lastLoggedActive = active
            if (active) logger?.invoke("SING", "vocal attenuation ON mix=${"%.2f".format(target)}")
            else if (smoothedMix >= MIX_EPSILON) logger?.invoke("SING", "vocal attenuation OFF")
        }
        if (target == 0f && smoothedMix < MIX_EPSILON) {
            // Straight pass-through; drop stale filter state so re-enabling doesn't burst.
            smoothedMix = 0f
            lpHigh = 0f; lpHigh2 = 0f; lpLow = 0f; lpLow2 = 0f
            out.put(inputBuffer); out.flip(); return
        }

        val inp = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        out.order(ByteOrder.LITTLE_ENDIAN)
        if (isFloat) {
            val fin = inp.asFloatBuffer(); val fout = out.asFloatBuffer()
            while (fin.remaining() >= 2) {
                val l = fin.get()
                val r = fin.get()
                smoothedMix += (target - smoothedMix) * mixRamp
                val mid = 0.5f * (l + r)
                val side = 0.5f * (l - r)
                val midOut = mid - smoothedMix * bandPass(mid)
                fout.put(softClip(midOut + side))
                fout.put(softClip(midOut - side))
            }
        } else {
            val sin = inp.asShortBuffer(); val sout = out.asShortBuffer()
            while (sin.remaining() >= 2) {
                val l = sin.get() / 32768f
                val r = sin.get() / 32768f
                smoothedMix += (target - smoothedMix) * mixRamp
                val mid = 0.5f * (l + r)
                val side = 0.5f * (l - r)
                val midOut = mid - smoothedMix * bandPass(mid)
                sout.put((softClip(midOut + side) * 32767f).toInt().toShort())
                sout.put((softClip(midOut - side) * 32767f).toInt().toShort())
            }
        }
        inputBuffer.position(inputBuffer.limit())   // we consumed it all
        // asShortBuffer()/asFloatBuffer() are VIEWS — writing through them does NOT advance `out`'s own
        // position, so a bare out.flip() would flip at position 0 and emit an EMPTY buffer (silence).
        // We wrote exactly `size` bytes, so advance to there before flipping.
        out.position(size)
        out.flip()
    }

    /** Mono mid → 120 Hz–9 kHz vocal band: two one-pole LPs cascaded per side (steeper skirts
     *  than a single pole pair, so more of the vocal band cancels at mix=1 while bass/body below
     *  120 Hz and air above 9 kHz stay), difference taken. */
    private fun bandPass(mid: Float): Float {
        lpHigh += aHigh * (mid - lpHigh)
        lpHigh2 += aHigh * (lpHigh - lpHigh2)
        lpLow += aLow * (lpHigh2 - lpLow)
        lpLow2 += aLow * (lpLow - lpLow2)
        return lpHigh2 - lpLow2
    }

    /** Soft limiter, same as [GainProcessor]'s: linear until [KNEE], then compresses toward ±1
     *  so the centre subtraction can never hard-clip a channel that was already near full-scale. */
    private fun softClip(v: Float): Float = when {
        v >  KNEE ->  KNEE + (1f - KNEE) * tanh((v - KNEE) / (1f - KNEE))
        v < -KNEE -> -KNEE - (1f - KNEE) * tanh((-v - KNEE) / (1f - KNEE))
        else -> v
    }

    override fun onFlush() {
        // Track change / seek / stop: drop filter ringing from the outgoing audio. smoothedMix is
        // kept so a mid-track toggle-off ramp (or a Sing-allowed → Sing-allowed track change) stays
        // click-free across the flush.
        lpHigh = 0f; lpHigh2 = 0f; lpLow = 0f; lpLow2 = 0f
    }

    companion object {
        /** App-wide Sing toggle (Settings → Audio), default OFF. */
        @Volatile var enabled: Boolean = false
        /** Per-track gate: the current song's `isVocalAttenuationAllowed`, set by the player. */
        @Volatile var allowed: Boolean = true
        /** Attenuation strength 0..1 (clamped at use) — the Sing amount slider. Default 1.0
         *  (full in-band centre cancel); the app overrides this from the `sing_mix` pref at init. */
        @Volatile var mix: Float = 1.0f
        /** Live-log sink (tag, msg). Wired to NetworkLog by the player. */
        @Volatile var logger: ((String, String) -> Unit)? = null

        private const val MIX_EPSILON = 0.001f   // below this the ramp is settled → true pass-through
        private const val KNEE = 0.85f           // soft-limiter threshold, mirrors GainProcessor
    }
}
