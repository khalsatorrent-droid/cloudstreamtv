package com.lagradost.cloudstream3.ui.player

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegAudioRenderer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegVideoRenderer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory

import android.os.Handler
import androidx.media3.common.util.Log
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

@UnstableApi
class FixedNextRenderersFactory(
    context: Context,
    private val compressor: DynamicRangeCompressor? = null,
    /** Stereo downmix and volume boost, see [AudioExtras] */
    private val extraProcessors: List<AudioProcessor> = emptyList(),
    /** Decode everything in the app instead of passing Dolby/DTS to the TV */
    private val forcePcm: Boolean = false,
) : NextRenderersFactory(context) {
    /** Somehow the nextlib authors decided that we need a text renderer that causes
     * "ERROR_CODE_FAILED_RUNTIME_CHECK".
     *
     * Core issue: https://github.com/anilbeesetti/nextlib/pull/158
     * Comment: https://github.com/recloudstream/cloudstream/pull/2342#issuecomment-3917751718
     * */
    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>
    ) {
        out.add(TextRenderer(output, outputLooper))
    }

    /**
     * Only builds a custom [DefaultAudioSink] when a compressor is actually supplied.
     * When [compressor] is null (the setting is off, or unsupported on this device) we
     * fall through to the completely unmodified default sink from the parent factory,
     * so playback behaves exactly as it did before this feature existed.
     */
    @OptIn(UnstableApi::class)
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink? {
        return buildCustomAudioSink(
            context, enableFloatOutput, enableAudioTrackPlaybackParams,
            compressor, extraProcessors, forcePcm
        ) ?: super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
    }
}


@UnstableApi
open class FixedNextRenderersFactoryWithoutVideo(
    context: Context,
    private val compressor: DynamicRangeCompressor? = null,
    /** Stereo downmix and volume boost, see [AudioExtras] */
    private val extraProcessors: List<AudioProcessor> = emptyList(),
    /** Decode everything in the app instead of passing Dolby/DTS to the TV */
    private val forcePcm: Boolean = false,
) : DefaultRenderersFactory(context) {
    /** Somehow the nextlib authors decided that we need a text renderer that causes
     * "ERROR_CODE_FAILED_RUNTIME_CHECK".
     *
     * Core issue: https://github.com/anilbeesetti/nextlib/pull/158
     * Comment: https://github.com/recloudstream/cloudstream/pull/2342#issuecomment-3917751718
     * */
    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>
    ) {
        out.add(TextRenderer(output, outputLooper))
    }
    /**
     * Only builds a custom [DefaultAudioSink] when a compressor is actually supplied.
     * When [compressor] is null (the setting is off, or unsupported on this device) we
     * fall through to the completely unmodified default sink from the parent factory,
     * so playback behaves exactly as it did before this feature existed.
     */
    @OptIn(UnstableApi::class)
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink? {
        return buildCustomAudioSink(
            context, enableFloatOutput, enableAudioTrackPlaybackParams,
            compressor, extraProcessors, forcePcm
        ) ?: super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
    }

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>
    ) {
        super.buildAudioRenderers(
            context,
            extensionRendererMode,
            mediaCodecSelector,
            enableDecoderFallback,
            audioSink,
            eventHandler,
            eventListener,
            out
        )

        if (extensionRendererMode == EXTENSION_RENDERER_MODE_OFF) return

        var extensionRendererIndex = out.size
        if (extensionRendererMode == EXTENSION_RENDERER_MODE_PREFER) {
            extensionRendererIndex--
        }

        try {
            val renderer = FfmpegAudioRenderer(eventHandler, eventListener, audioSink)
            out.add(extensionRendererIndex++, renderer)
            Log.i(TAG, "Loaded FfmpegAudioRenderer.")
        } catch (e: Exception) {
            // The extension is present, but instantiation failed.
            throw RuntimeException("Error instantiating Ffmpeg extension", e)
        }
    }

    companion object {
        const val TAG = "NextRenderersFactory"
    }
}


/**
 * The audio sink with the sound options, or null when none is on: then the parent factory's
 * sink is used unmodified, as before these options existed.
 */
@OptIn(UnstableApi::class)
fun buildCustomAudioSink(
    context: Context,
    enableFloatOutput: Boolean,
    enableAudioTrackPlaybackParams: Boolean,
    compressor: DynamicRangeCompressor?,
    extraProcessors: List<AudioProcessor>,
    forcePcm: Boolean,
): AudioSink? {
    val processors = extraProcessors + listOfNotNull(compressor)
    if (processors.isEmpty() && !forcePcm) return null
    val sink = DefaultAudioSink.Builder(context)
        // The processors work on 16 bit sound
        .setEnableFloatOutput(enableFloatOutput && extraProcessors.isEmpty())
        .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
        .setAudioProcessors(processors.toTypedArray())
        .build()
    return if (forcePcm) PcmOnlyAudioSink(sink) else sink
}

/**
 * Refuses everything but decoded sound, so Dolby and DTS are decoded in the app and can be
 * mixed. DefaultAudioSink.Builder.setAudioCapabilities was used for this, but media3 ignores it
 * for a sink made with a context: the sound went to the TV untouched and the downmix never ran.
 */
@OptIn(UnstableApi::class)
private class PcmOnlyAudioSink(sink: AudioSink) : ForwardingAudioSink(sink) {
    override fun supportsFormat(format: Format): Boolean =
        format.sampleMimeType == MimeTypes.AUDIO_RAW && super.supportsFormat(format)

    override fun getFormatSupport(format: Format): Int =
        if (format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatSupport(format)
        else AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        if (format.sampleMimeType == MimeTypes.AUDIO_RAW) super.getFormatOffloadSupport(format)
        else AudioOffloadSupport.DEFAULT_UNSUPPORTED
}
