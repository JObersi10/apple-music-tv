package com.applemusicktv.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.BaseAudioProcessor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Shared beat bus. Each ExoPlayer gets its own [BeatProcessor] (an AudioProcessor
 * can't be shared between two audio sinks), but only the *active* processor is
 * allowed to publish — so during a crossfade the visuals keep following whichever
 * player is the one we're actually listening to.
 */
@Singleton
class BeatAnalyzer @Inject constructor() {

    private val _energy = MutableStateFlow(0f)
    val energy: StateFlow<Float> = _energy

    // Per-band levels for the projector orbs: [bass, vocal, treble], each 0..1. Separate from
    // [energy] (a bass-onset envelope for the dynamic blobs) because the orbs want a *sustained*
    // RMS level per band — the bass orb swells on the kick, the middle orb tracks the centre-panned
    // voice, the treble orb flickers on cymbals.
    private val _bands = MutableStateFlow(floatArrayOf(0f, 0f, 0f))
    val bands: StateFlow<FloatArray> = _bands

    /** Set to match current audio output latency (0 for speakers, ~200 for BT). */
    @Volatile var latencyMs: Long = 0L

    @Volatile private var activeId: Int = -1
    @Volatile private var active: BeatProcessor? = null
    private var nextId = 0

    fun newProcessor(): BeatProcessor = BeatProcessor(this, nextId++)

    /** Make [p] the only processor allowed to drive [energy]. */
    fun activate(p: BeatProcessor) {
        activeId = p.id
        active = p
        p.resetBeat()
    }

    internal fun publish(id: Int, value: Float) {
        if (id == activeId) _energy.value = value
    }

    internal fun publishBands(id: Int, b: FloatArray) {
        if (id == activeId) _bands.value = b
    }

    internal fun isActive(id: Int) = id == activeId

    /** Drop buffered pulses and detector history (e.g. after a latency change). */
    fun resetBeat() {
        active?.resetBeat()
        _energy.value = 0f
        _bands.value = floatArrayOf(0f, 0f, 0f)
    }

    // ── DIAGNOSTIC: raw decoded-PCM capture ────────────────────────────────
    // The active BeatProcessor writes post-decrypt PCM here so we can inspect the
    // standalone chop offline. Remove once the gap-repair processor is built.
    @Volatile var captureOut: java.io.OutputStream? = null
    private var captureLeft = 0
    @Synchronized fun startCapture(out: java.io.OutputStream, bytes: Int) {
        captureOut = out; captureLeft = bytes
    }
    @Synchronized fun capture(buf: java.nio.ByteBuffer) {
        val out = captureOut ?: return
        if (captureLeft <= 0) {
            try { out.flush(); out.close() } catch (_: Exception) {}
            captureOut = null; return
        }
        val d = buf.duplicate()
        val n = minOf(d.remaining(), captureLeft)
        val arr = ByteArray(n); d.get(arr, 0, n)
        try { out.write(arr) } catch (_: Exception) {}
        captureLeft -= n
    }
}

/**
 * Bass-focused onset detector. Instead of tracking overall loudness (which stays
 * flat through dense mixes and reacts to vocals/cymbals), it:
 *  1. downmixes to mono, blocks DC, then cascades 3 low-pass poles at 100 Hz
 *     (-18 dB/oct) so only kick/bass gets through — one pole let vocals in,
 *  2. measures energy in fixed 10 ms windows so timing doesn't depend on buffer size,
 *  3. flags an onset when a window jumps above `mean + k·stddev` of the last ~1 s,
 *     with a refractory gap so one kick fires once,
 *  4. outputs a punch-then-decay envelope, which is what actually reads as rhythmic.
 *
 * Emission is delayed by [BeatAnalyzer.latencyMs] to compensate for output latency
 * (Bluetooth A2DP adds ~150-300 ms between PCM write and audible sound).
 */
class BeatProcessor internal constructor(
    private val bus: BeatAnalyzer,
    internal val id: Int,
) : BaseAudioProcessor() {

    private var isFloat = false
    private var channels = 2
    private var sampleRate = 44100

    // --- AutoMix tempo estimate (cheap; only read when AutoMix is on) ---
    /** When true, run the onset DSP even while this processor is NOT the active one, so the incoming
     *  crossfade player can have its BPM measured during the fade lead. Orb/band DSP stays skipped. */
    @Volatile var probe = false
    /** Latest BPM estimate (0 = not enough onsets yet). Folded into [TEMPO_LO, TEMPO_HI). */
    @Volatile var bpm: Float = 0f
    /** Playback-time clock in samples (not wall-clock) so the BPM is right even under a speed change. */
    private var samplesFed = 0L
    /** Onset times in ms (playback clock), newest last — kept short for a cheap median. */
    private val onsetMs = ArrayDeque<Long>()

    // --- cascaded one-pole low-pass (bass isolation) ---
    // A single pole rolls off at only -6 dB/oct, so a 130 Hz cutoff still passed
    // most of a vocal fundamental. Three stages => -18 dB/oct, vocals stay out.
    private var lpAlpha = 0.02f
    private val lp = FloatArray(LP_STAGES)
    // --- DC / rumble removal ---
    private var hpAlpha = 0.004f
    private var hp = 0f

    // --- per-band orb levels (bass / vocal / treble) ---
    // A small filter bank, not an FFT: three multiplies per sample and the visual difference at orb
    // scale is nil. Bass = low-pass of the mono mid; treble = mid minus a 4 kHz low-pass (the high
    // residue); vocal = band-passed MID minus band-passed SIDE, so only centre-panned content (the
    // singer) survives — instruments sharing the vocal range cancel because they're panned wide.
    private var aBass = 0f      // 160 Hz low-pass
    private var aVocLo = 0f     // 300 Hz  (low edge of the vocal band-pass)
    private var aVocHi = 0f     // 3400 Hz (high edge)
    private var aTreb = 0f      // 4000 Hz
    private var sBassMid = 0f
    private var sVocLoMid = 0f; private var sVocHiMid = 0f
    private var sVocLoSide = 0f; private var sVocHiSide = 0f
    private var sTrebMid = 0f
    private var bAccBass = 0f; private var bAccTreb = 0f
    private var bAccVocMid = 0f; private var bAccVocSide = 0f
    private var bandWinCount = 0
    private var bandWindowSamples = 1323     // ~30 ms — one emit per, so ~33 updates/sec
    // Per-band slow baseline (~1.5 s) and the smoothed output level. The orbs react to how far each
    // band rises ABOVE its own baseline, not to absolute loudness — a steady-loud band (bass on a
    // four-on-the-floor track) sits at its baseline and reads ~0, so it pulses on the hit instead of
    // pinning at max forever. See PROJECTOR_MODE.md §normalise.
    private val bandBase = floatArrayOf(0f, 0f, 0f)
    private val bandLevel = floatArrayOf(0f, 0f, 0f)
    // Per-band sensitivity. Bass reads great already so it keeps headroom (rarely pins); vocal and
    // especially treble are quieter/subtler, so they get a lower excess ceiling + gate to light up on
    // smaller swells. Index = [bass, vocal, treble].
    private val bandExcessMax = floatArrayOf(1.15f, 0.85f, 0.62f)
    private val bandGate      = floatArrayOf(0.06f, 0.05f, 0.04f)
    // Decaying peak per band → an absolute "presence" figure (how loud a band is vs its own recent
    // max). The vocal orb uses this so a sustained, un-rhythmic held note still lights it.
    private val bandPeak = floatArrayOf(1e-4f, 1e-4f, 1e-4f)

    // --- fixed analysis window ---
    private var windowSamples = 441          // 10 ms @ 44.1 kHz
    private var winAcc = 0f                  // sum of squares
    private var winCount = 0

    // --- adaptive threshold over the last ~1 s of windows ---
    private val hist = ArrayDeque<Float>()
    private var histSum = 0f
    private var histSumSq = 0f
    private val histMax = 100

    // --- output envelope ---
    private var level = 0f
    private var windowsSinceBeat = 99
    private var lastEmitted = -1f

    // Ring buffer of (emitAtMs, energy) pairs for latency compensation
    private val pending = ArrayDeque<Pair<Long, Float>>()
    // …and the same for the per-band orb levels.
    private val bandPending = ArrayDeque<Pair<Long, FloatArray>>()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> {
                isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
                channels = inputAudioFormat.channelCount.coerceAtLeast(1)
                sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
                windowSamples = (sampleRate / 100).coerceAtLeast(64)
                // alpha for a one-pole LPF at CUTOFF_HZ
                lpAlpha = (2f * Math.PI.toFloat() * CUTOFF_HZ / sampleRate).coerceIn(0.001f, 0.9f)
                hpAlpha = (2f * Math.PI.toFloat() * HP_HZ / sampleRate).coerceIn(0.0001f, 0.5f)
                fun a(hz: Float) = (2f * Math.PI.toFloat() * hz / sampleRate).coerceIn(0.0001f, 0.9f)
                aBass = a(160f); aVocLo = a(300f); aVocHi = a(3400f); aTreb = a(4000f)
                bandWindowSamples = (windowSamples * BAND_EMIT_EVERY).coerceAtLeast(64)
                inputAudioFormat
            }
            else -> AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val byteCount = inputBuffer.remaining()
        if (byteCount == 0) return

        // Skip all DSP entirely when this player isn't the one being heard.
        // DSP_ENABLED gates the whole per-sample analysis loop — a diagnostic to test
        // whether that work on the playback thread is starving the audio decoder
        // (frame-drop chop) on the weak Fire TV.
        // Active player: full DSP (onset + orb bands) and publish. Probe-only (incoming crossfade
        // player while AutoMix is on): run just the cheap onset path for a BPM — skip the heavier
        // band filter bank and don't publish (publish() is id-gated anyway, so it'd no-op).
        val active = bus.isActive(id)
        if (DSP_ENABLED && (active || probe)) {
            if (active) bus.capture(inputBuffer)   // diagnostic PCM tap (no-op unless capturing)
            val dup = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            if (isFloat) {
                val v = dup.asFloatBuffer()
                while (v.remaining() >= channels) {
                    val l = v.get()
                    val r = if (channels > 1) v.get() else l
                    var c = 2; while (c < channels) { v.get(); c++ }   // drop surround channels
                    val mid = (l + r) * 0.5f
                    feed(mid)                                   // bass-onset envelope (mono ≈ mid)
                    if (active) feedBands(mid, (l - r) * 0.5f)  // per-band orb levels
                }
            } else {
                val v = dup.asShortBuffer()
                while (v.remaining() >= channels) {
                    val l = v.get().toFloat() / 32768f
                    val r = if (channels > 1) v.get().toFloat() / 32768f else l
                    var c = 2; while (c < channels) { v.get(); c++ }
                    val mid = (l + r) * 0.5f
                    feed(mid)
                    if (active) feedBands(mid, (l - r) * 0.5f)
                }
            }
            if (active) drain()
        }

        val out = replaceOutputBuffer(byteCount)
        out.put(inputBuffer)
        out.flip()
    }

    /** One mono sample: low-pass, accumulate, close the window when full. */
    private fun feed(sample: Float) {
        samplesFed++                            // playback-time clock for the BPM estimate
        hp += hpAlpha * (sample - hp)          // running DC estimate
        var x = sample - hp                     // high-passed
        for (i in 0 until LP_STAGES) {          // cascaded low-pass
            lp[i] += lpAlpha * (x - lp[i])
            x = lp[i]
        }
        winAcc += x * x
        if (++winCount < windowSamples) return

        val e = sqrt(winAcc / winCount)
        winAcc = 0f; winCount = 0
        closeWindow(e)
    }

    /**
     * One stereo frame → the three orb bands. Accumulates squared energy per band over a ~30 ms
     * window, then normalises each band against its own decaying peak and emits [bass, vocal, treble].
     */
    private fun feedBands(mid: Float, side: Float) {
        sBassMid  += aBass  * (mid  - sBassMid)
        sTrebMid  += aTreb  * (mid  - sTrebMid)
        sVocLoMid += aVocLo * (mid  - sVocLoMid);  sVocHiMid += aVocHi * (mid  - sVocHiMid)
        sVocLoSide += aVocLo * (side - sVocLoSide); sVocHiSide += aVocHi * (side - sVocHiSide)

        val treb   = mid - sTrebMid                 // high residue
        val bpMid  = sVocHiMid - sVocLoMid          // 300–3400 Hz band-pass, mid
        val bpSide = sVocHiSide - sVocLoSide        // …and side

        bAccBass    += sBassMid * sBassMid
        bAccTreb    += treb * treb
        bAccVocMid  += bpMid * bpMid
        bAccVocSide += bpSide * bpSide
        if (++bandWinCount < bandWindowSamples) return

        val inv = 1f / bandWinCount
        val raw0 = sqrt(bAccBass * inv)                                        // bass
        val raw2 = sqrt(bAccTreb * inv)                                        // treble
        val raw1 = (sqrt(bAccVocMid * inv) - sqrt(bAccVocSide * inv))          // vocal = centre only
            .coerceAtLeast(0f)
        bAccBass = 0f; bAccTreb = 0f; bAccVocMid = 0f; bAccVocSide = 0f; bandWinCount = 0

        val raw = floatArrayOf(raw0, raw1, raw2)
        for (b in 0 until 3) {
            // Track a slow baseline for this band, then measure the RELATIVE swell above it. Ratio 1.0
            // means "at its own average" → 0 output; it takes a real rise above baseline to light up,
            // so the orb breathes with the beat instead of sitting pinned. Seed the baseline on the
            // first window so the opening seconds aren't a blast while it converges from zero.
            if (bandBase[b] < 1e-5f) bandBase[b] = raw[b]
            else bandBase[b] += BAND_BASE_RATE * (raw[b] - bandBase[b])
            val excess = (raw[b] / (bandBase[b] + 1e-5f) - 1f).coerceIn(0f, bandExcessMax[b]) / bandExcessMax[b]
            val swell  = ((excess - bandGate[b]) / (1f - bandGate[b])).coerceIn(0f, 1f)
            // Absolute presence: how loud this band is vs its own decaying peak.
            bandPeak[b] = maxOf(raw[b], bandPeak[b] * BAND_PEAK_DECAY, 1e-5f)
            val presence = ((raw[b] / bandPeak[b] - BAND_PRESENCE_GATE) / (1f - BAND_PRESENCE_GATE)).coerceIn(0f, 1f)
            // Vocals hold one tone with no beat, so swell alone leaves the orb dark mid-note. Drive the
            // vocal orb (band 1) by PRESENCE — lit whenever centre-panned voice is there — and let a beat
            // swell add on top. Bass/treble stay swell-driven so they read as hits, not a constant glow.
            val norm = if (b == 1) maxOf(swell, presence * 0.9f) else swell
            // Asymmetric follow: a glow should arrive with the hit and fade after it, so attack is
            // quick and release slow. Symmetric smoothing just looks like breathing on a timer.
            val rate   = if (norm > bandLevel[b]) BAND_ATTACK else BAND_RELEASE
            bandLevel[b] += (norm - bandLevel[b]) * rate
        }
        val delay = bus.latencyMs
        val out = floatArrayOf(bandLevel[0], bandLevel[1], bandLevel[2])
        if (delay <= 0L) bus.publishBands(id, out)
        else bandPending.addLast(Pair(System.currentTimeMillis() + delay, out))
    }

    /**
     * Fold a fresh onset time into a BPM estimate. Still just per-onset integer/short-list work —
     * no autocorrelation/FFT needed for this to be meaningfully more stable, just better statistics
     * on the same cheap accounting:
     *
     * 1. Fold EACH interval into its own canonical octave [TEMPO_LO, TEMPO_HI) first, not just the
     *    final aggregate. A track with mixed subdivisions (hi-hat eighths alongside kick quarters)
     *    has both ~250ms and ~500ms raw intervals in the same history window; taking the median of
     *    *raw* milliseconds (the old approach) meant which value landed as the median — and so the
     *    whole BPM reading — shifted every time an old onset aged out, even on a track with a rock-
     *    steady tempo. Folding first turns the 250ms/500ms mix into the SAME bin (same bpm, one
     *    octave apart folds to equal), so the statistic is actually measuring one tempo.
     * 2. Take the MODE of the folded bins (nearest whole BPM), not the median. Mode is robust to a
     *    genuinely syncopated rhythm the same way median was meant to be robust to a missed/extra
     *    kick, but works on the already-folded values instead of raw ms.
     * 3. Smooth onto the previous estimate (simple EMA) once a stable prior exists, so one noisy
     *    onset can't jerk the published [bpm] — AutoMix reads this once at crossfade-probe time, so
     *    stability matters more than instant responsiveness here.
     */
    private fun recordOnset(ms: Long) {
        onsetMs.addLast(ms)
        while (onsetMs.size > ONSET_HISTORY) onsetMs.pollFirst()
        if (onsetMs.size < 5) return
        val folded = ArrayList<Int>(onsetMs.size)
        var prev = Long.MIN_VALUE
        for (t in onsetMs) {
            if (prev != Long.MIN_VALUE) {
                val d = t - prev
                if (d in MIN_IOI_MS..MAX_IOI_MS) {
                    var b = 60000f / d.toFloat()
                    while (b < TEMPO_LO) b *= 2f
                    while (b >= TEMPO_HI) b /= 2f
                    folded.add(Math.round(b))
                }
            }
            prev = t
        }
        if (folded.size < 4) return
        val mode = folded.groupingBy { it }.eachCount().entries.maxByOrNull { it.value }!!.key.toFloat()
        bpm = if (bpm <= 0f) mode else bpm * (1f - BPM_SMOOTHING) + mode * BPM_SMOOTHING
    }

    private fun closeWindow(e: Float) {
        val n = hist.size
        val mean = if (n > 0) histSum / n else 0f
        val varr = if (n > 0) (histSumSq / n - mean * mean).coerceAtLeast(0f) else 0f
        val sd = sqrt(varr)

        // Decay the envelope one window's worth.
        level *= DECAY_PER_WINDOW
        windowsSinceBeat++

        if (n >= MIN_HIST && windowsSinceBeat >= REFRACTORY_WINDOWS) {
            val thresh = mean + SENSITIVITY * sd + 1e-5f
            if (e > thresh && e > FLOOR) {
                // How far past the threshold it landed → how hard the pulse hits.
                val strength = ((e - mean) / (sd + 1e-5f) / 4f).coerceIn(0.4f, 1f)
                if (strength > level) level = strength
                windowsSinceBeat = 0
                recordOnset(samplesFed * 1000L / sampleRate)   // BPM estimate (cheap)
            }
        }

        hist.addLast(e); histSum += e; histSumSq += e * e
        if (hist.size > histMax) {
            val old = hist.pollFirst(); histSum -= old; histSumSq -= old * old
        }

        // Emit sparsely — this drives recomposition of the whole background.
        if (abs(level - lastEmitted) > 0.015f || (level == 0f && lastEmitted != 0f)) {
            lastEmitted = level
            val delay = bus.latencyMs
            if (delay <= 0L) bus.publish(id, level)
            else pending.addLast(Pair(System.currentTimeMillis() + delay, level))
        }
    }

    /** Release anything whose latency-compensated emit time has arrived. */
    private fun drain() {
        val now = System.currentTimeMillis()
        while (pending.isNotEmpty() && pending.peekFirst().first <= now) {
            bus.publish(id, pending.pollFirst().second)
        }
        while (bandPending.isNotEmpty() && bandPending.peekFirst().first <= now) {
            bus.publishBands(id, bandPending.pollFirst().second)
        }
    }

    fun resetBeat() {
        pending.clear(); bandPending.clear()
        hist.clear(); histSum = 0f; histSumSq = 0f
        winAcc = 0f; winCount = 0
        lp.fill(0f); hp = 0f; level = 0f; lastEmitted = -1f
        windowsSinceBeat = 99
        sBassMid = 0f; sTrebMid = 0f
        sVocLoMid = 0f; sVocHiMid = 0f; sVocLoSide = 0f; sVocHiSide = 0f
        bAccBass = 0f; bAccTreb = 0f; bAccVocMid = 0f; bAccVocSide = 0f; bandWinCount = 0
        bandBase.fill(0f); bandLevel.fill(0f); bandPeak.fill(1e-4f)
        samplesFed = 0L; onsetMs.clear(); bpm = 0f
        bus.publish(id, 0f)
        bus.publishBands(id, floatArrayOf(0f, 0f, 0f))
    }

    override fun onReset() { resetBeat() }

    private companion object {
        const val DSP_ENABLED = true       // DIAGNOSTIC: off = skip beat DSP on audio thread
        const val LP_STAGES = 2             // -12 dB/oct — wider passband so higher-keyed
                                            // kicks/basslines (e.g. "I Gotta Feeling") still
                                            // fall inside the band instead of getting rolled off.
        const val CUTOFF_HZ = 180f          // kick/bass band, widened from 100 Hz to catch
                                            // beats whose fundamental sits higher up.
        const val HP_HZ = 25f               // kill DC and sub rumble
        const val SENSITIVITY = 1.1f        // stddevs above mean to count as a beat — lowered
                                            // so kicks in dense electro mixes (wobble bass keeps
                                            // the running mean high) still clear the bar.
        const val REFRACTORY_WINDOWS = 12   // 120 ms → max ~500 BPM
        const val MIN_HIST = 25             // need 250 ms of history before firing
        const val FLOOR = 0.004f            // ignore near-silence
        const val DECAY_PER_WINDOW = 0.955f // ~10 ms step → ~250 ms fall

        // --- orb bands ---
        const val BAND_EMIT_EVERY = 3       // windows per band emit → ~33 updates/sec (10 ms × 3)
        const val BAND_BASE_RATE = 0.02f    // per-emission baseline follow (~1.5 s) — the reference the
                                            // orb swells above. Slow enough to stay a "typical" level.
        // Rise-above-baseline mapping + noise gate are now PER-BAND (bandExcessMax / bandGate) so
        // treble and vocals can light on smaller swells than bass needs.
        const val BAND_PEAK_DECAY = 0.9997f     // slow-decaying per-band peak for the presence figure
        const val BAND_PRESENCE_GATE = 0.35f    // vocal orb lights only when the voice is ≥35% of peak
        const val BAND_ATTACK = 0.42f       // snap up on the hit…
        const val BAND_RELEASE = 0.11f      // …and fall back BETWEEN hits so it visibly pulses

        // --- AutoMix BPM estimate ---
        const val ONSET_HISTORY = 16        // onsets kept for the median (≈ last 4–12 s)
        const val MIN_IOI_MS = 250L         // ignore intervals faster than 240 BPM (double-trigger)
        const val MAX_IOI_MS = 1500L        // …or slower than 40 BPM (a dropped beat)
        const val TEMPO_LO = 76f            // fold the estimate into one octave [76, 152) BPM
        const val TEMPO_HI = 152f
        const val BPM_SMOOTHING = 0.35f     // EMA weight for each new onset's folded-mode estimate
    }
}
