package com.lagradost.cloudstream3.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.lagradost.cloudstream3.CloudStreamApp

/**
 * The decoder order NuvioTV uses on Fire TV: for video, hardware decoders come first when one of
 * them supports the format. Software decoders stay in the list, so a stream the hardware cannot
 * decode still plays in software.
 */
@OptIn(UnstableApi::class)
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

    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean
    ): List<MediaCodecInfo> {
        val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        if (mimeType !in HARDWARE_FIRST_VIDEO_TYPES) return all
        val context = CloudStreamApp.context ?: return all
        val format = Format.Builder().setSampleMimeType(mimeType).build()
        val hardware = all.filterNot { isSoftware(it) }
        val supported = hardware.any {
            runCatching { it.isFormatSupported(context, format) }.getOrDefault(false)
        }
        return if (supported) hardware + all.filter { isSoftware(it) } else all
    }
}
