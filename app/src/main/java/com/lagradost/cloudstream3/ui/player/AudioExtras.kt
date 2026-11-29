package com.lagradost.cloudstream3.ui.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.R
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Sound options from NuvioTV: stereo downmix, volume boost and skip silence. The first two
 * work on decoded sound (PCM) only, so they are audio processors of the audio sink.
 */
@OptIn(UnstableApi::class)
object AudioExtras {
    fun stereoDownmix(context: Context): Boolean = prefs(context)
        .getBoolean(context.getString(R.string.stereo_downmix_key), false)

    fun volumeBoostDb(context: Context): Int = prefs(context)
        .getInt(context.getString(R.string.volume_boost_db_key), 0).coerceIn(0, 12)

    fun skipSilence(context: Context): Boolean = prefs(context)
        .getBoolean(context.getString(R.string.skip_silence_key), false)

    private fun prefs(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    /** The processors to add to the audio sink, in order */
    fun processors(context: Context): List<AudioProcessor> = buildList {
        if (stereoDownmix(context)) add(StereoDownmixProcessor())
        volumeBoostDb(context).takeIf { it > 0 }?.let { add(VolumeBoostProcessor(it)) }
    }

    /**
     * Passthrough sends Dolby and DTS untouched to the TV or receiver, then nothing in the app
     * can mix it. With stereo downmix the sound is always decoded here
     */
    fun forcePcm(context: Context): Boolean = stereoDownmix(context)
}

/**
 * 16 bit PCM with 3 to 8 channels to stereo. Android's channel order is FL FR FC LFE BL BR SL
 * SR. The usual downmix (ITU-R BS.775): centre and surrounds at -3 dB, the LFE left out,
 * scaled so a full scale signal on every channel does not clip.
 */
@UnstableApi
class StereoDownmixProcessor : BaseAudioProcessor() {
    private var left = FloatArray(0)
    private var right = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Other formats pass through untouched, playback must never fail over this
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        val channels = inputAudioFormat.channelCount
        if (channels <= 2 || channels > 8) return AudioProcessor.AudioFormat.NOT_SET
        val c = 0.7071f
        // Weights per input channel for the left and right output
        val l = floatArrayOf(1f, 0f, c, 0f, c, 0f, c, 0f)
        val r = floatArrayOf(0f, 1f, c, 0f, 0f, c, 0f, c)
        left = FloatArray(channels) { l[it] }
        right = FloatArray(channels) { r[it] }
        // 3.0 and 4.0 have no LFE, their third and fourth channels are centre and back centre
        if (channels == 3) {
            left[2] = c; right[2] = c
        } else if (channels == 4) {
            // FL FR BL BR
            left = floatArrayOf(1f, 0f, c, 0f)
            right = floatArrayOf(0f, 1f, 0f, c)
        }
        val scale = 1f / maxOf(left.sum(), right.sum())
        for (i in left.indices) {
            left[i] *= scale
            right[i] *= scale
        }
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        val frames = inputBuffer.remaining() / (2 * channels)
        val output = replaceOutputBuffer(frames * 4)
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        repeat(frames) {
            var l = 0f
            var r = 0f
            for (ch in 0 until channels) {
                val sample = input.getShort().toFloat()
                l += sample * left[ch]
                r += sample * right[ch]
            }
            output.putShort(l.toInt().coerceIn(-32768, 32767).toShort())
            output.putShort(r.toInt().coerceIn(-32768, 32767).toShort())
        }
        output.flip()
    }
}

/** Raises 16 bit PCM by a few dB, peaks are limited softly instead of clipping hard */
@UnstableApi
class VolumeBoostProcessor(boostDb: Int) : BaseAudioProcessor() {
    private val gain = 10f.pow(boostDb / 20f)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Other formats pass through untouched, playback must never fail over this
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val samples = inputBuffer.remaining() / 2
        val output = replaceOutputBuffer(samples * 2)
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        repeat(samples) {
            val x = input.getShort() * gain / 32768f
            // Linear up to 0.8, then eased towards full scale
            val y = when {
                x > 0.8f -> 0.8f + 0.2f * kotlin.math.tanh((x - 0.8f) / 0.2f)
                x < -0.8f -> -0.8f - 0.2f * kotlin.math.tanh((-x - 0.8f) / 0.2f)
                else -> x
            }
            output.putShort((y * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        }
        output.flip()
    }
}
