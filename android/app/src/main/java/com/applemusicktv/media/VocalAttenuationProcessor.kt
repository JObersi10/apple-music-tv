package com.applemusicktv.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Apple Music Sing-style vocal attenuator — a centre-channel subtraction, not a stem separator.
 *
 * Proper mid/side per stereo sample: `mid = 0.5(L+R)`, `side = 0.5(L−R)`. Vocals are centre-panned
 * → they live in the mid. Band-pass the MID around the vocal range as a SERIES cascade —
 * 2× RBJ biquad high-pass at 120 Hz feeding 2× RBJ biquad low-pass at 9 kHz (4th-order
 * Butterworth, Q=0.7071 per stage) — and subtract ONLY that band from the mid:
 * `midOut = mid − mix*midBand`, then
 * `L = midOut + side`, `R = midOut − side` — the stereo side (wide instruments/reverb) is left
 * fully intact. At mix=1.0 centred vocals in-band cancel strongly while the stereo field stays,
 * which sounds like vocal removal rather than a flat volume drop. Series HP→LP (vs subtracting
 * two low-pass outputs) avoids the crossover overshoot of the old one-pole difference: measured
 * band gain is ~0.17 at 80 Hz (bass/kick body survives) vs ~0.97 before, ~1.00 across
 * 300 Hz–3.4 kHz, 0.94 at 5 kHz (sibilance). It can still never be stem-quality separation.
 * ~20 multiplies per sample on the mono mid only, zero allocation on the hot path.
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

    private var mixRamp = 0f

    // RBJ biquad cascade on the mono mid: stages 0–1 = HP 120 Hz, stages 2–3 = LP 9 kHz
    // (Q = 0.7071 each). Coefficients [b0,b1,b2,a1,a2] (a0 normalised to 1) recomputed in
    // onConfigure; per-stage state [x1,x2,y1,y2]. Zero allocation after configure.
    private val bqCoeffs = Array(4) { FloatArray(5) }
    private val bqState = Array(4) { FloatArray(4) }
    private var smoothedMix = 0f
    // Voice-likelihood envelopes (adaptive gating): fast-attack/slow-release followers on the
    // vocal-band output and the broadband mid. Their ratio estimates "a voice is singing right
    // now" vs "centred instruments only" — see voiceScale().
    private var bandEnv = 0f
    private var midEnv = 0f
    private var lastLoggedActive: Boolean? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> {
                isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
                channels = inputAudioFormat.channelCount.coerceAtLeast(1)
                sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
                fun loOperator(hz: Float): Float = 1f - exp(-2f * Math.PI.toFloat() * hz / sampleRate)
                mixRamp = loOperator(10f)   // ~16 ms time constant — fast enough to feel instant, slow enough not to click
                // RBJ audio-EQ cookbook, Q = 1/√2 (Butterworth per stage).
                fun biquad(stage: Int, fcHz: Float, highPass: Boolean) {
                    val w0 = 2f * Math.PI.toFloat() * fcHz / sampleRate
                    val alpha = kotlin.math.sin(w0) / (2f * 0.70710678f)
                    val cos = kotlin.math.cos(w0)
                    val (b0, b1, b2) = if (highPass)
                        Triple((1f + cos) / 2f, -(1f + cos), (1f + cos) / 2f)
                    else
                        Triple((1f - cos) / 2f, 1f - cos, (1f - cos) / 2f)
                    val a0 = 1f + alpha; val a1 = -2f * cos; val a2 = 1f - alpha
                    val c = bqCoeffs[stage]
                    c[0] = b0 / a0; c[1] = b1 / a0; c[2] = b2 / a0; c[3] = a1 / a0; c[4] = a2 / a0
                    bqState[stage].fill(0f)
                }
                biquad(0, 120f, highPass = true); biquad(1, 120f, highPass = true)
                biquad(2, 9000f, highPass = false); biquad(3, 9000f, highPass = false)
                bandEnv = 0f; midEnv = 0f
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
            for (s in bqState) s.fill(0f)
            bandEnv = 0f; midEnv = 0f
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
                val band = bandPass(mid)
                val midOut = mid - smoothedMix * voiceScale(band, mid) * band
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
                val band = bandPass(mid)
                val midOut = mid - smoothedMix * voiceScale(band, mid) * band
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

    /** Mono mid → 120 Hz–9 kHz vocal band: HP 120 Hz ×2 → LP 9 kHz ×2 RBJ biquads in series
     *  (4th-order Butterworth magnitude; no subtraction-topology overshoot at the crossovers,
     *  so sub-bass stays in the mid instead of being cancelled with the vocal). */
    private fun bandPass(mid: Float): Float {
        var x = mid
        for (stage in 0 until 4) {
            val c = bqCoeffs[stage]; val s = bqState[stage]
            val y = c[0] * x + c[1] * s[0] + c[2] * s[1] - c[3] * s[2] - c[4] * s[3]
            s[1] = s[0]; s[0] = x; s[3] = s[2]; s[2] = y
            x = y
        }
        return x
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
        for (s in bqState) s.fill(0f)
        bandEnv = 0f; midEnv = 0f
    }

    /**
     * Adaptive voice-likelihood scale in [VOICE_FLOOR]..1: how much of the vocal band is
     * currently voice-like, from the band/mid envelope ratio (attack ~fast, release ~28ms,
     * so it tracks phrases, not transients). Singing → ratio high → full attenuation;
     * centred kick/snare/bass with no voice → ratio low → attenuation eases to the floor,
     * sparing centred instruments during intros/breaks. Floor (not 0) keeps Sing audibly
     * doing its job even when the estimate is wrong — this is a heuristic, never a gate.
     */
    private fun voiceScale(band: Float, mid: Float): Float {
        val ab = abs(band); val am = abs(mid)
        bandEnv += (if (ab > bandEnv) 0.25f else 0.0008f) * (ab - bandEnv)
        midEnv += (if (am > midEnv) 0.05f else 0.0005f) * (am - midEnv)
        val ratio = bandEnv / (midEnv + 1e-6f)
        val tt = ((ratio - 0.35f) / 0.40f).coerceIn(0f, 1f)
        return VOICE_FLOOR + (1f - VOICE_FLOOR) * tt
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
        private const val VOICE_FLOOR = 0.5f     // min attenuation scale when no voice is detected
    }
}
