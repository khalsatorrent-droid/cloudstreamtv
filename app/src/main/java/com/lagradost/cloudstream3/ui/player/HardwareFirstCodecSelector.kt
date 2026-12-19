package com.lagradost.cloudstream3.ui.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/**
 * The decoder order NuvioTV uses on Fire TV: for video, hardware decoders come first when one of
 * them supports the exact format (profile, level, size). Software decoders stay in the list, so a
 * stream the hardware cannot decode still plays in software.
 */
object HardwareFirstCodecSelector : MediaCodecSelector {
    private val HARDWARE_FIRST_VIDEO_TYPES = setOf(
        MimeTypes.VIDEO_H264,
        MimeTypes.VIDEO_H265,
        MimeTypes.VIDEO_VP9,
        MimeTypes.VIDEO_AV1,
        MimeTypes.VIDEO_DOLBY_VISION,
    )
    private val SOFTWARE_DECODER_PREFIXES = listOf("omx.google.", "c2.android.", "c2.google.", "omx.ffmpeg.")

    private fun isSoftware(info: MediaCodecInfo): Boolean {
        val name = info.name.lowercase()
        return SOFTWARE_DECODER_PREFIXES.any { name.startsWith(it) }
    }

    private fun hardwareFirst(format: Format, decoders: List<MediaCodecInfo>): List<MediaCodecInfo> {
        if (format.sampleMimeType !in HARDWARE_FIRST_VIDEO_TYPES) return decoders
        val hardware = decoders.filterNot { isSoftware(it) }
        val supported = hardware.any { runCatching { it.isFormatSupported(format) }.getOrDefault(false) }
        return if (supported) hardware + decoders.filter { isSoftware(it) } else decoders
    }

    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean
    ): List<MediaCodecInfo> =
        MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)

    override fun getDecoderInfos(
        format: Format,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean
    ): List<MediaCodecInfo> =
        hardwareFirst(
            format,
            MediaCodecSelector.DEFAULT.getDecoderInfos(format, requiresSecureDecoder, requiresTunnelingDecoder)
        )
}
