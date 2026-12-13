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
 *
 * The corners are not fixed: a lightweight detector (centre-vs-side energy in seven sub-bands,
 * learned only while a voice is actually singing — timed-lyric sung spans when available, else the
 * voice-likelihood ratio below) estimates where this track's vocal energy sits, and the HP/LP
 * corners are periodically retuned (one band of margin each side, clamped, with hysteresis) to
 * cover just that range instead of the whole 120 Hz–9 kHz span. Every track starts at the wide
 * default and narrows as the detector learns; a retune logs `[SING] vocal range ~…`.
 * ~20 multiplies per sample on the mono mid only (plus the detector's sub-band energies while
 * Sing is active), zero allocation on the hot path.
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

    /** Per-INSTANCE vocal duck, independent of the global Sing toggle: AutoMix ramps this up on the
     *  OUTGOING player so song 1's vocals recede first (DJ-style vocal-out) while its volume is still
     *  high. 0 = no duck. The effective attenuation is max(this, Sing mix). Reset to 0 when the
     *  player is released or becomes the new main track. */
    @Volatile var duckOverride: Float = 0f

    /** Per-INSTANCE per-track gate (this deck's song's `isVocalAttenuationAllowed`), set by the
     *  player when the deck is loaded. This exists because the companion [allowed] is GLOBAL and
     *  flips to the INCOMING song at the AutoMix midpoint display-flip: gating the outgoing deck's
     *  duck on that shared flag killed the duck mid-fade whenever the incoming track forbade
     *  attenuation, so song 1's vocals dropped out then audibly came right back. The duck is now
     *  gated only by THIS deck's own flag; the global Sing mix still needs both flags. */
    @Volatile var trackAllowed: Boolean = true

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
    // --- Vocal-range detector (see class doc): one-pole LP states at DET_EDGES for mid+side,
    // per-sub-band squared-energy accumulators over ~50 ms windows, and a slow EMA profile of
    // centre-only energy per sub-band. Feeds the periodic HP/LP retune in maybeRetuneBand(). ---
    private val detLpMid = FloatArray(DET_EDGES.size)
    private val detLpSide = FloatArray(DET_EDGES.size)
    private val detAlpha = FloatArray(DET_EDGES.size)
    private val detAccMid = FloatArray(BANDS)
    private val detAccSide = FloatArray(BANDS)
    private val detProfile = FloatArray(BANDS)
    private var detProfileInit = false
    private var detWinCount = 0
    private var detWinTarget = 2205
    private var detWinsSinceEval = 0
    private var samplesSinceRetune = Long.MAX_VALUE / 2
    private var curHpHz = 120f
    private var curLpHz = 9000f

    /** (Re)compute the four biquad coefficients for the given band corners. Filter state is
     *  deliberately kept: retuning with the delay lines intact is a faint shift, clearing them
     *  would click. */
    private fun applyBand(hpHz: Float, lpHz: Float) {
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
        }
        biquad(0, hpHz, highPass = true); biquad(1, hpHz, highPass = true)
        biquad(2, lpHz, highPass = false); biquad(3, lpHz, highPass = false)
        curHpHz = hpHz; curLpHz = lpHz
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> {
                isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
                channels = inputAudioFormat.channelCount.coerceAtLeast(1)
                sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
                fun loOperator(hz: Float): Float = 1f - exp(-2f * Math.PI.toFloat() * hz / sampleRate)
                mixRamp = loOperator(10f)   // ~16 ms time constant — fast enough to feel instant, slow enough not to click
                // RBJ audio-EQ cookbook, Q = 1/√2 (Butterworth per stage) — see applyBand().
                applyBand(DEFAULT_HP_HZ, DEFAULT_LP_HZ)
                for (s in bqState) s.fill(0f)
                for (i in DET_EDGES.indices) detAlpha[i] = loOperator(DET_EDGES[i])
                detLpMid.fill(0f); detLpSide.fill(0f)
                detAccMid.fill(0f); detAccSide.fill(0f); detProfile.fill(0f)
                detProfileInit = false; detWinCount = 0; detWinsSinceEval = 0
                detWinTarget = (sampleRate / 20).coerceAtLeast(256)   // ~50 ms windows
                samplesSinceRetune = Long.MAX_VALUE / 2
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
        // Effective attenuation = the stronger of the global Sing mix and this instance's AutoMix
        // vocal-out duck. The Sing mix needs the global toggle AND both per-track gates; the duck
        // needs only THIS deck's gate — so flipping the global [allowed] to the incoming song
        // mid-fade can never resurrect the outgoing song's vocals.
        // Lyric-gated: suppress attenuation during instrumental gaps (sungNow == false). With no
        // usable timings (sungNow == null) this is a no-op, so it falls back to always-on.
        val singGateOpen = !(lyricGated && sungNow == false)
        val singPart = if (allowed && trackAllowed && enabled && singGateOpen) mix else 0f
        val duckPart = if (trackAllowed) duckOverride else 0f
        val target = if (channels == 2) maxOf(singPart, duckPart).coerceIn(0f, 1f) else 0f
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
                val vs = voiceScale(band, mid)
                feedDetector(mid, side)
                val midOut = mid - smoothedMix * vs * band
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
                val vs = voiceScale(band, mid)
                feedDetector(mid, side)
                val midOut = mid - smoothedMix * vs * band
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
        // Fresh detector + wide default band for the incoming track; it re-narrows within a
        // few seconds of singing.
        detLpMid.fill(0f); detLpSide.fill(0f)
        detAccMid.fill(0f); detAccSide.fill(0f); detProfile.fill(0f)
        detProfileInit = false; detWinCount = 0; detWinsSinceEval = 0
        samplesSinceRetune = Long.MAX_VALUE / 2
        applyBand(DEFAULT_HP_HZ, DEFAULT_LP_HZ)
    }

    /**
     * One sample of detector input: update the mid/side one-pole LPs at [DET_EDGES] and the
     * per-sub-band energy accumulators. Every ~50 ms window, if a voice is singing (timed-lyric
     * sung-span hint from the player, else the voice-likelihood ratio), fold the window's
     * centre-only energy (`sqrt(mid) − sqrt(side)` per band) into the slow profile; every ~1 s,
     * maybe retune the Sing band to the learned range. Only ever called while Sing is processing
     * audio — pass-through (Sing off) pays none of this.
     */
    private fun feedDetector(mid: Float, side: Float) {
        samplesSinceRetune++
        for (e in DET_EDGES.indices) {
            val a = detAlpha[e]
            detLpMid[e] += a * (mid - detLpMid[e])
            detLpSide[e] += a * (side - detLpSide[e])
        }
        for (b in 0 until BANDS) {
            val bm = detLpMid[b] - detLpMid[b + 1]
            val bs = detLpSide[b] - detLpSide[b + 1]
            detAccMid[b] += bm * bm
            detAccSide[b] += bs * bs
        }
        if (++detWinCount < detWinTarget) return
        detWinCount = 0
        val learning = when (sungNow) {
            true -> true
            false -> false
            null -> {
                val ratio = bandEnv / (midEnv + 1e-6f)
                ((ratio - 0.35f) / 0.40f) > 0.25f
            }
        }
        if (learning) {
            val inv = 1f / detWinTarget
            for (b in 0 until BANDS) {
                val centre = (kotlin.math.sqrt(detAccMid[b] * inv) -
                    kotlin.math.sqrt(detAccSide[b] * inv)).coerceAtLeast(0f)
                if (!detProfileInit) detProfile[b] = centre
                else detProfile[b] += PROFILE_ALPHA * (centre - detProfile[b])
            }
            detProfileInit = true
        }
        detAccMid.fill(0f); detAccSide.fill(0f)
        if (++detWinsSinceEval >= EVAL_WINDOWS) {
            detWinsSinceEval = 0
            maybeRetuneBand()
        }
    }

    /**
     * Aim the Sing band at the learned vocal range: bands whose centre profile exceeds
     * [ACTIVE_REL] of the peak define the range; the corners get one band of margin each side,
     * clamped to sane limits. Retunes at most every ~3 s and only on a >25 % corner move
     * (hysteresis), so the band settles instead of pumping with the music.
     */
    private fun maybeRetuneBand() {
        if (!detProfileInit) return
        if (samplesSinceRetune < RETUNE_MIN_SAMPLES_PER_SEC * 3 * sampleRate) return
        var peak = 0f
        for (v in detProfile) if (v > peak) peak = v
        if (peak <= 1e-6f) return
        var loIdx = -1; var hiIdx = -1
        for (b in 0 until BANDS) {
            if (detProfile[b] > peak * ACTIVE_REL) {
                if (loIdx < 0) loIdx = b
                hiIdx = b
            }
        }
        if (loIdx < 0) return
        var targetHp = DET_EDGES[maxOf(0, loIdx - 1)]
        var targetLp = DET_EDGES[minOf(BANDS, hiIdx + 2)]
        targetHp = targetHp.coerceIn(80f, 800f)
        targetLp = targetLp.coerceIn(2400f, 14000f)
        if (targetLp < targetHp * 3f) targetLp = targetHp * 3f
        val moved = targetHp > curHpHz * 1.25f || targetHp < curHpHz / 1.25f ||
            targetLp > curLpHz * 1.25f || targetLp < curLpHz / 1.25f
        if (!moved) return
        applyBand(targetHp, targetLp)
        samplesSinceRetune = 0
        logger?.invoke("SING", "vocal range ~${targetHp.toInt()}Hz-${targetLp.toInt()}Hz — Sing band narrowed")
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
        /** Sung-span hint from the player (timed lyrics): true while a lyric line is being sung,
         *  false between lines, null when the lyrics carry no usable timings. The range detector
         *  only learns while this is true (or, when null, while the voice-likelihood ratio fires). */
        @Volatile var sungNow: Boolean? = null
        /** Lyric-gated Sing (separate toggle): only attenuate while a timed lyric line is actually
         *  being sung, leaving instrumental sections fully intact. Needs usable timings ([sungNow]
         *  non-null); with no timings it falls back to always-on. The mix ramp (~16ms) smooths the
         *  per-line on/off so boundaries don't click. */
        @Volatile var lyricGated: Boolean = false

        private const val MIX_EPSILON = 0.001f   // below this the ramp is settled → true pass-through
        private const val KNEE = 0.85f           // soft-limiter threshold, mirrors GainProcessor
        private const val VOICE_FLOOR = 0.5f     // min attenuation scale when no voice is detected
        private const val DEFAULT_HP_HZ = 120f
        private const val DEFAULT_LP_HZ = 9000f
        // Detector sub-band edges (Hz): BANDS bands between consecutive edges.
        private val DET_EDGES = floatArrayOf(100f, 200f, 400f, 800f, 1600f, 3200f, 6400f, 12000f)
        private const val BANDS = 7
        private const val PROFILE_ALPHA = 0.03f    // per 50 ms window → ~1.7 s time constant
        private const val ACTIVE_REL = 0.30f       // band counts as "vocal" above 30 % of peak profile
        private const val EVAL_WINDOWS = 20        // evaluate a retune ~every 1 s of windows
        private const val RETUNE_MIN_SAMPLES_PER_SEC = 3
    }
}
