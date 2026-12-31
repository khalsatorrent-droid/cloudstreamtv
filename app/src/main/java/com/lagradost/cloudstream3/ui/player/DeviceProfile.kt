package com.lagradost.cloudstream3.ui.player

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * What this device is, for the TV playback tuning.
 *
 * The Fire TV 4K sticks (4K, 4K Max, 4K Plus) are 2 GB devices with a MediaTek decoder, Wi-Fi 6
 * and Dolby Vision / HDR10+ on the newer ones. They are the target of the TV buffer settings:
 * with more room for the read-ahead, a bitrate spike of a 4K remux does not starve the decoder.
 */
object DeviceProfile {
    private val model: String get() = Build.MODEL?.uppercase().orEmpty()
    private val maker: String get() = Build.MANUFACTURER.orEmpty()

    /** Amazon's Fire TV sticks, cubes and TVs. */
    val isFireTv: Boolean get() = maker.equals("Amazon", true) || model.startsWith("AFT")

    private const val MB = 1024L * 1024L
    private const val MIN_BUFFER_BYTES = 48L * MB

    /**
     * The most the video buffer may take on this device. The buffer is outside the Java heap, so
     * the heap limit says nothing about it: on a 2 GB stick Fire OS kills the app without any
     * error once the system runs out.
     *
     * @param heldBytes what the buffer pool holds already, it is used again by the next video
     */
    fun safeBufferBytes(context: Context, heldBytes: Long): Long {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return MIN_BUFFER_BYTES
        val info = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        return safeBufferBytes(info.totalMem, info.availMem, info.threshold, heldBytes)
    }

    /** A twelfth of the memory (about 160 MB of 2 GB), and at most half of what is free now */
    internal fun safeBufferBytes(total: Long, available: Long, threshold: Long, held: Long): Long =
        minOf(total / 12, (available + held - threshold) / 2).coerceAtLeast(MIN_BUFFER_BYTES)
}
