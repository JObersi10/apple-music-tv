package com.applemusicktv.media

import android.content.Context
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

class BeatAwareRenderersFactory(
    context: Context,
    val beatProcessor: BeatProcessor,
    private val gapConceal: GapConcealProcessor,
    val gainProcessor: GainProcessor = GainProcessor(),
    val vocal: VocalAttenuationProcessor = VocalAttenuationProcessor(),
    private val bypassProcessors: Boolean = false,
) : DefaultRenderersFactory(context) {

    // Audio-only players (songs + crossfade deck) build NO video renderers. DefaultRenderersFactory
    // otherwise creates MediaCodec video renderers that probe HEVC/AVC decoders at startup — the
    // +2.2s / +7.2s codec-query bursts in the cold-start trace. These players never show video;
    // music video and motion artwork use their OWN factories/players, so stripping the unused video
    // path here only speeds up the song players (empty `out` = no video renderers created).
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: androidx.media3.exoplayer.mediacodec.MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: android.os.Handler,
        eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<androidx.media3.exoplayer.Renderer>,
    ) { /* no video renderers for audio-only players */ }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = if (bypassProcessors) {
        // Atmos passthrough: NO processor chain, so the sink may bitstream E-AC-3 JOC
        // straight to the AVR. Beat/tempo/gain/vocal features are off in this mode.
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .build()
    } else DefaultAudioSink.Builder(context)
        .setAudioProcessorChain(
            // Gap repair FIRST so the decoder's dropped-frame silences are concealed before anything
            // else sees them. Gain leveling BEFORE the beat detector so the detector analyses the same
            // normalized signal the listener hears — otherwise a boosted quiet track still produces weak
            // beats. Gain only scales amplitude, never timing, so the beat stays in sync.
            // Vocal attenuation LAST, after the beat detector, so Sing never perturbs onset/BPM analysis.
            DefaultAudioSink.DefaultAudioProcessorChain(gapConceal, gainProcessor, beatProcessor, vocal)
        )
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        .build()
}
