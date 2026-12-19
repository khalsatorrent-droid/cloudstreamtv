package com.lagradost.cloudstream3.ui.player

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
}
