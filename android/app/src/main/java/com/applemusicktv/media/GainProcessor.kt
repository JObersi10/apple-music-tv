package com.applemusicktv.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Volume leveling — ReplayGain-style: ONE constant gain per track, decided before the track starts and
 * held dead-flat for its whole duration. This is a full rewrite of the old running-AGC design, which
 * eased the gain toward a target over the first ~8 s and then kept drifting — so every track started at
 * the wrong level (the "amplified/distorted at the start"), the level moved *within* a track (the one
 * thing a normalizer must never do), and the per-track memory held a half-settled moving value.
 *
 * How it works now:
 *  - The gain applied this play is a single constant, [appliedGain], chosen in [onTrackChanged] from the
 *    track's remembered measurement ([cacheGet]) — or **1.0 (flat, untouched)** the first time we ever
 *    see the track. Nothing eases it; every sample in the track gets the same gain.
 *  - Meanwhile we silently MEASURE the track's integrated loudness (sum of squares over all non-silent
 *    samples, independent of the gain we're applying). On track change / flush we convert that to the
 *    correct constant gain and store it ([cachePut]). The NEXT play of that track starts pre-levelled
 *    from sample 0, with no ramp and no drift.
 *  - A soft limiter on the output keeps a boosted peak from hard-clipping.
 *
 * Trade: a brand-new track plays flat (gain 1.0) on its first listen, then is correctly levelled on
 * every replay. That's deliberate — a look-ahead loudness measurement is impossible inside the realtime
 * playback path, and a flat first listen is far better than the old audible start-ramp + pumping.
 *
 * App-wide on/off via [enabled]; when off it's a straight pass-through with no math on the hot path.
 */
class GainProcessor : BaseAudioProcessor() {

    private var isFloat = false
    // Channel count of the currently-configured format — folded into the CACHE key (not the
    // plain trackKey used for "did the song change" comparisons) so a song's measured gain from
    // one decode (e.g. a 6ch Atmos mix) is never reused on a later, differently-mastered decode
    // of the SAME song id (e.g. a 2ch AAC fallback) — those have genuinely different raw
    // loudness, and reusing the wrong gain was silently mis-correcting Volume Leveling across a
    // quality-tier fallback.
    private var lastChannelCount = 0

    private var trackKey: String? = null
    private var appliedGain = 1f          // constant gain applied for the whole current track
    /** Per-instance track key (set by the player per deck): the AutoMix deck must measure
     *  under the INCOMING song's key. The old shared static made both decks use the outgoing
     *  song's key/caught gain during a fade and poisoned both cache entries. */
    @Volatile var assignedTrackKey: String? = null
    /** Per-instance (this deck's current track): is it actually playing the user's highest
     *  REQUESTED quality tier right now (Atmos, or Lossless/Hi-Res when Atmos is off/unavailable)
     *  — i.e. NOT a fallback? Set by the player from the same FMT/codec detection that drives the
     *  Now Playing badge, compared against the requested tier. Drives [capEnabled] below — NOT
     *  part of Volume Leveling's per-track measurement. */
    @Volatile var referenceTierNow: Boolean = false

    // Integrated-loudness measurement of the RAW (pre-gain) signal for the current track.
    private var measSumSq = 0.0
    private var measCount = 0L
    private var measuredLogged = false    // emitted the one "measured" line for this track yet

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> {
                isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
                lastChannelCount = inputAudioFormat.channelCount
                inputAudioFormat
            }
            else -> AudioProcessor.AudioFormat.NOT_SET
        }
    }

    /** Commit the finished track's measurement, then adopt the new track's constant gain. */
    private fun onTrackChanged(newKey: String?) {
        commitMeasurement()                     // store what the outgoing track measured to
        trackKey = newKey
        // The gain for this play is the remembered measured constant, clamped — or a flat 1.0 the first
        // time we see the track. No easing, no running estimate: this value is used for every sample.
        val remembered = newKey?.let { cacheGet?.invoke(cacheKeyFor(it)) }
        appliedGain = (remembered ?: 1f).coerceIn(MIN_GAIN, MAX_GAIN)
        measSumSq = 0.0
        measCount = 0L
        measuredLogged = false
        logger?.invoke("VOL", "track=${newKey ?: "?"} gain=${"%.2f".format(appliedGain)} " +
            "(${if (remembered != null) "levelled" else "flat — first listen, measuring"})")
    }

    /** Turn the current track's integrated loudness into a constant gain and remember it. */
    private fun commitMeasurement() {
        val key = trackKey ?: return
        if (measCount < MIN_MEASURE_SAMPLES) return   // too little non-silent audio to trust
        val integratedRms = sqrt(measSumSq / measCount).toFloat()
        if (integratedRms < SILENCE_RMS) return
        val g = (TARGET_RMS / integratedRms).coerceIn(MIN_GAIN, MAX_GAIN)
        cachePut?.invoke(cacheKeyFor(key), g)
    }

    /** Appends the decoded channel count so a different-tier decode of the same song id (a
     *  6ch Atmos mix vs a 2ch AAC fallback) never shares a cached gain. */
    private fun cacheKeyFor(songKey: String) = "$songKey|ch$lastChannelCount"

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)

        if (!enabled && !capEnabled) { out.put(inputBuffer); out.flip(); return }  // pass-through

        if (enabled && assignedTrackKey != trackKey) onTrackChanged(assignedTrackKey)

        val inp = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        out.order(ByteOrder.LITTLE_ENDIAN)
        // Loudness Cap: a FLAT, universal trim on anything that ISN'T the requested reference tier
        // — deliberately NOT a per-track measurement like Volume Leveling above. Dolby Atmos masters
        // on Apple Music target roughly -18 LUFS; a normalized stereo master commonly runs -16
        // (Apple) to -14 (Tidal/Amazon) LUFS (+2 to +4 dB), and an un-normalized master can run -8
        // to -11 LUFS (+7 to +10 dB) — so a fallback away from the tier you asked for (a
        // native-acquire miss, a DRM retry, an unavailable Atmos mix, Atmos falling to Lossless,
        // Lossless falling to AAC) can otherwise jump noticeably louder mid-queue. CAP_GAIN is a
        // fixed middle-ground cut, not an attempt to match any specific track's real loudness.
        val capGain = if (capEnabled && !referenceTierNow) CAP_GAIN else 1f
        val g = (if (enabled) appliedGain else 1f) * capGain
        var sumSq = 0.0
        var count = 0
        if (isFloat) {
            val fin = inp.asFloatBuffer(); val fout = out.asFloatBuffer()
            while (fin.hasRemaining()) {
                val x = fin.get()
                sumSq += x.toDouble() * x; count++
                fout.put(softClip(x * g))
            }
        } else {
            val sin = inp.asShortBuffer(); val sout = out.asShortBuffer()
            while (sin.hasRemaining()) {
                val x = sin.get() / 32768f
                sumSq += x.toDouble() * x; count++
                sout.put((softClip(x * g) * 32767f).toInt().toShort())
            }
        }
        inputBuffer.position(inputBuffer.limit())   // we consumed it all
        // asShortBuffer()/asFloatBuffer() are VIEWS — writing through them does NOT advance `out`'s own
        // position, so a bare out.flip() would flip at position 0 and emit an EMPTY buffer (silence).
        // We wrote exactly `size` bytes, so advance to there before flipping.
        out.position(size)
        out.flip()

        // Accumulate the RAW signal's loudness (pre-gain) for this track. Skip near-silence so lead-in /
        // lead-out / a crossfade partner feeding quiet doesn't drag the integrated figure down.
        // Gated on `enabled` only — Loudness Cap running alone (Volume Leveling off) must never feed
        // this analyzer, per its own design: a flat universal trim, not a measurement.
        if (enabled && count > 0) {
            val bufRms = sqrt(sumSq / count).toFloat()
            if (bufRms >= SILENCE_RMS) {
                measSumSq += sumSq
                measCount += count
                // One informational line once we've gathered enough to know where this track will land.
                if (!measuredLogged && measCount >= MIN_MEASURE_SAMPLES) {
                    measuredLogged = true
                    val integrated = sqrt(measSumSq / measCount).toFloat()
                    val wouldBe = (TARGET_RMS / (integrated + 1e-4f)).coerceIn(MIN_GAIN, MAX_GAIN)
                    logger?.invoke("VOL", "measured rms=${"%.3f".format(integrated)} → next-play gain=${"%.2f".format(wouldBe)}")
                }
            }
        }
    }

    /** Soft limiter: linear until [KNEE], then compresses toward ±1 so a boosted peak never hard-clips. */
    private fun softClip(v: Float): Float = when {
        v >  KNEE ->  KNEE + (1f - KNEE) * tanh((v - KNEE) / (1f - KNEE))
        v < -KNEE -> -KNEE - (1f - KNEE) * tanh((-v - KNEE) / (1f - KNEE))
        else -> v
    }

    override fun onFlush() {
        // Track change / seek / stop: commit whatever the current track measured so a full listen is
        // remembered even if the user moves on. (A seek re-flushes mid-track; partial measurements below
        // MIN_MEASURE_SAMPLES are simply ignored by commitMeasurement.)
        commitMeasurement()
    }

    companion object {
        /** App-wide toggle, set from the Volume-leveling setting. */
        @Volatile var enabled: Boolean = false
        /** App-wide toggle for Loudness Cap — independent of [enabled]; see the LUFS note above. */
        @Volatile var capEnabled: Boolean = false
        /** Live-log sink (tag, msg). Wired to NetworkLog by the player. */
        @Volatile var logger: ((String, String) -> Unit)? = null
        /** Per-track MEASURED-gain memory, backed by a tiny prefs store the player wires in. */
        @Volatile var cacheGet: ((String) -> Float?)? = null
        @Volatile var cachePut: ((String, Float) -> Unit)? = null

        private const val TARGET_RMS = 0.16f    // ~ -16 dBFS RMS — a comfortable, loud-but-safe target
        private const val MIN_GAIN   = 0.5f     // deepest cut
        private const val MAX_GAIN   = 2.0f     // biggest boost. Constant (not chased), so a correct 2×
                                                // on a quiet master is the right steady level, not a blast;
                                                // the soft limiter catches any boosted peak.
        // Soft-limiter threshold. 0.85 (old) saturated constantly on boosted quiet tracks —
        // tanh harmonics everywhere = "fried" (user, 2026-12-13). 0.95 only catches true peaks.
        private const val KNEE       = 0.95f
        private const val SILENCE_RMS = 0.02f   // below this a buffer/track is treated as silence (skip)
        // Need at least this much non-silent audio before a measurement is trustworthy enough to store
        // (~30 s stereo @ 48k). Shorter snippets (fast skips, intros) don't poison per-track memory:
        // a gain measured off a quiet intro cut/boosted the whole track wrongly (user: Death by
        // Glamour dropping "like a lot" from an intro-only measurement).
        private const val MIN_MEASURE_SAMPLES = 30L * 48000 * 2
        // ~-4 dB (10^(-4/20)): splits the difference between Apple's normalized-lossless target
        // (+2 dB over Atmos) and Tidal/Amazon's (+4 dB) per the LUFS table in the comment above.
        private const val CAP_GAIN = 0.631f
    }
}
