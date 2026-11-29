package com.lagradost.cloudstream3.ui.player

import android.app.Activity
import android.content.Context
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.Window
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/** Plain copy of the parts of [Display.Mode] that matter here, so the selection can be unit tested. */
internal data class DisplayModeInfo(
    val id: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
)

/**
 * Switches the HDMI output to the refresh rate that fits the video, so that 23.976/24/25/29.97 fps
 * content is not shown with 3:2 pulldown judder on a 60 Hz output. This is what Fire TV calls
 * "Match original frame rate", and the system setting only applies to the built in apps.
 *
 * Only the refresh rate is changed unless "Match resolution" is on, then the TV also takes the
 * smallest resolution that holds the video (never below 720p), like NuvioTV.
 *
 * Like NuvioTV the switch happens before playback when the frame rate can be read from the file
 * ([CS3IPlayer] preflight), so the TV changes mode before any picture or sound has started.
 */
object FrameRateMatcher {
    private const val TAG = "FrameRateMatcher"

    /** Window.preferredDisplayModeId value for "no preference", the system default is used. */
    private const val NO_PREFERRED_MODE = 0

    /** The mode the player asked for, so windows opened over it can ask for the same one */
    @Volatile
    private var activeModeId = NO_PREFERRED_MODE

    /**
     * Android only uses the mode of windows that are not covered. A full screen menu over the
     * player (sources, tracks, subtitle settings) covers the player window, so the TV went back
     * to its default refresh rate and blanked, and blanked again when the menu closed. Calling
     * this on such a window before it shows keeps the TV in the video's mode.
     */
    fun follow(window: Window?) {
        val modeId = activeModeId
        if (window == null || modeId == NO_PREFERRED_MODE) return
        try {
            val params = window.attributes
            if (params.preferredDisplayModeId == modeId) return
            params.preferredDisplayModeId = modeId
            window.attributes = params
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to keep the display mode", t)
        }
    }

    /** How far the display may be from a whole multiple of the video rate, 23.976 vs 24 is 0.1% */
    private const val MAX_RATIO_ERROR = 0.01f

    /**
     * Below this a mode counts as exact. 24 Hz for 23.976 fps is 0.1% off, which repeats a frame
     * about every 42 seconds, a visible skip on panning shots. 29.97 on 60 Hz does the same
     * every 33 seconds. So an exact mode is worth a switch even when a near one is active
     */
    private const val EXACT_RATIO_ERROR = 0.0005f

    /** 24 fps on a 120 Hz display is still judder free, anything beyond that is not realistic */
    private const val MAX_MULTIPLE = 5

    private const val MIN_VIDEO_FPS = 10f
    private const val MAX_VIDEO_FPS = 120f

    /** Returns how many display refreshes fit in one video frame, and how far it is off. */
    private fun fit(refreshRate: Float, videoFps: Float): Pair<Int, Float>? {
        if (refreshRate <= 0f) return null
        val ratio = refreshRate / videoFps
        val multiple = ratio.roundToInt()
        if (multiple !in 1..MAX_MULTIPLE) return null
        val error = abs(ratio - multiple) / multiple
        return if (error <= MAX_RATIO_ERROR) multiple to error else null
    }

    /**
     * Picks the mode to switch to, or null if the current one is fine (or nothing better fits).
     *
     * A mode fits if its refresh rate is a whole multiple of the frame rate, 30 fps on 60 Hz
     * needs no switch. Exact modes win over near ones (23.976 Hz over 24 Hz for 23.976 fps),
     * then the lowest multiple, then the closest rate. The current mode is kept when it is exact,
     * or when it is near and no exact mode exists.
     */
    internal fun pickMode(
        modes: List<DisplayModeInfo>,
        current: DisplayModeInfo,
        videoFps: Float,
        videoWidth: Int = 0,
        videoHeight: Int = 0,
        matchResolution: Boolean = false,
    ): DisplayModeInfo? {
        val validFps = videoFps.isFinite() && videoFps in MIN_VIDEO_FPS..MAX_VIDEO_FPS
        if (matchResolution && videoWidth > 0 && videoHeight > 0) {
            return pickModeWithResolution(modes, current, videoFps, validFps, videoWidth, videoHeight)
        }
        if (!validFps) return null
        val currentFit = fit(current.refreshRate, videoFps)
        if (currentFit != null && currentFit.second <= EXACT_RATIO_ERROR) return null

        val (best, bestFit) = modes
            .filter { it.width == current.width && it.height == current.height }
            .mapNotNull { mode -> fit(mode.refreshRate, videoFps)?.let { mode to it } }
            .minWithOrNull(
                compareBy(
                    { it.second.second > EXACT_RATIO_ERROR },
                    { it.second.first },
                    { it.second.second })
            ) ?: return null

        // Near is as good as it gets on this TV, a switch would only blank the screen
        if (currentFit != null && bestFit.second > EXACT_RATIO_ERROR) return null
        if (best.id == current.id) return null
        return best
    }

    /** Never below 720p when the TV offers 720p or more, like NuvioTV */
    private const val MIN_RESOLUTION_SHORT_SIDE = 720

    private fun longSide(mode: DisplayModeInfo) = maxOf(mode.width, mode.height)
    private fun shortSide(mode: DisplayModeInfo) = minOf(mode.width, mode.height)

    /**
     * The modes by size, smallest first, of the sizes that hold the whole video. If none does,
     * only the largest size.
     */
    internal fun resolutionGroups(
        modes: List<DisplayModeInfo>,
        videoWidth: Int,
        videoHeight: Int
    ): List<List<DisplayModeInfo>> {
        if (modes.isEmpty()) return emptyList()
        val videoLong = maxOf(videoWidth, videoHeight)
        val videoShort = minOf(videoWidth, videoHeight)
        val eligible = modes.filter { shortSide(it) >= MIN_RESOLUTION_SHORT_SIDE }.ifEmpty { modes }
        fun area(mode: DisplayModeInfo) = longSide(mode).toLong() * shortSide(mode)
        val fitting = eligible.filter { longSide(it) >= videoLong && shortSide(it) >= videoShort }
        if (fitting.isNotEmpty()) {
            return fitting.groupBy { area(it) }.toSortedMap().values.toList()
        }
        val maxArea = eligible.maxOf { area(it) }
        return listOf(eligible.filter { area(it) == maxArea })
    }

    private fun pickModeWithResolution(
        modes: List<DisplayModeInfo>,
        current: DisplayModeInfo,
        videoFps: Float,
        validFps: Boolean,
        videoWidth: Int,
        videoHeight: Int,
    ): DisplayModeInfo? {
        val groups = resolutionGroups(modes, videoWidth, videoHeight)
        if (groups.isEmpty()) return null
        fun best(group: List<DisplayModeInfo>, exactOnly: Boolean): DisplayModeInfo? {
            if (!validFps) return null
            return group
                .mapNotNull { mode -> fit(mode.refreshRate, videoFps)?.let { mode to it } }
                .filter { !exactOnly || it.second.second <= EXACT_RATIO_ERROR }
                // The current mode first among equals, a switch blanks the screen
                .minWithOrNull(
                    compareBy(
                        { it.second.second > EXACT_RATIO_ERROR },
                        { it.second.first },
                        { it.second.second },
                        { it.first.id != current.id })
                )?.first
        }
        // Frame rate first: the smallest size that shows the rate exactly, then nearly
        val picked = groups.firstNotNullOfOrNull { best(it, exactOnly = true) }
            ?: groups.firstNotNullOfOrNull { best(it, exactOnly = false) }
            // No rate fits: the right size at the refresh rate closest to the current one
            ?: groups.first().minWithOrNull(
                compareBy(
                    { abs(it.refreshRate - current.refreshRate) },
                    { it.id != current.id })
            )
            ?: return null
        return picked.takeIf { it.id != current.id }
    }

    private fun Display.Mode.toInfo() = DisplayModeInfo(
        id = modeId,
        width = physicalWidth,
        height = physicalHeight,
        refreshRate = refreshRate
    )

    private const val MODE_OFF = 0
    private const val MODE_ON_START = 1

    private fun mode(context: Context): Int {
        // Phones and tablets switch their refresh rate on their own, this is for HDMI outputs
        if (!isLayout(TV or EMULATOR)) return MODE_OFF
        return PreferenceManager.getDefaultSharedPreferences(context)
            .getInt(context.getString(R.string.match_frame_rate_mode_key), MODE_OFF)
    }

    fun isEnabled(context: Context): Boolean = mode(context) != MODE_OFF

    fun matchesResolution(context: Context): Boolean = isEnabled(context) &&
            PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.match_resolution_key), false)

    /** The player's activity, for the switch before playback. Weak, the player outlives it */
    @Volatile
    private var boundActivity: java.lang.ref.WeakReference<Activity>? = null

    fun bind(activity: Activity?) {
        boundActivity = activity?.let { java.lang.ref.WeakReference(it) }
    }

    fun boundActivity(): Activity? = boundActivity?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    @Suppress("DEPRECATION")
    private fun Activity.currentDisplay(): Display? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display
        else windowManager?.defaultDisplay
    }

    /**
     * Call when the frame rate of the playing video is known, on the main thread.
     * Returns true when the display is switching, the screen then goes black for a moment.
     */
    fun onVideoFrameRate(
        activity: Activity?,
        frameRate: Float,
        videoWidth: Int = 0,
        videoHeight: Int = 0
    ): Boolean {
        if (activity == null || !isEnabled(activity)) return false
        try {
            val display = activity.currentDisplay() ?: return false
            val modes = display.supportedModes.map { it.toInfo() }
            val picked = pickMode(
                modes,
                display.mode.toInfo(),
                frameRate,
                videoWidth,
                videoHeight,
                matchesResolution(activity)
            ) ?: return false

            val window = activity.window
            val params = window.attributes
            if (params.preferredDisplayModeId == picked.id) return false

            Log.i(
                TAG,
                "Video ${frameRate}fps ${videoWidth}x$videoHeight on ${display.mode.refreshRate}Hz, " +
                        "switching to mode ${picked.id} (${picked.width}x${picked.height} ${picked.refreshRate}Hz)"
            )
            params.preferredDisplayModeId = picked.id
            window.attributes = params
            activeModeId = picked.id
            return true
        } catch (t: Throwable) {
            // A failed switch must never break playback
            Log.e(TAG, "Failed to match frame rate", t)
            return false
        }
    }

    /**
     * Waits until the display has taken the mode asked for (or [timeoutMs] passed), then a
     * moment more for the TV to lock onto the signal. For the switch before playback.
     */
    suspend fun awaitSwitch(activity: Activity, timeoutMs: Long = 4000L, settleMs: Long = 700L) {
        val target = activeModeId
        val start = android.os.SystemClock.elapsedRealtime()
        var stable = 0
        while (android.os.SystemClock.elapsedRealtime() - start < timeoutMs) {
            val current = try {
                activity.currentDisplay()?.mode?.modeId
            } catch (_: Throwable) {
                null
            } ?: break
            if (current == target) {
                // Two looks in a row, some TVs report the mode before the picture is back
                if (++stable >= 2) break
            } else stable = 0
            kotlinx.coroutines.delay(60)
        }
        kotlinx.coroutines.delay(settleMs)
    }

    /**
     * Give the display back to the system. The window outlives the player, so without this
     * the menus would stay in the 24 Hz mode after leaving a movie.
     */
    fun reset(activity: Activity?) {
        if (activity == null) return
        // "On start" keeps the TV in the video's mode after it ends, the next video at the same
        // frame rate then starts without a switch. The system default comes back with the app
        if (mode(activity) == MODE_ON_START) return
        try {
            val window = activity.window
            val params = window.attributes
            activeModeId = NO_PREFERRED_MODE
            if (params.preferredDisplayModeId == NO_PREFERRED_MODE) return
            params.preferredDisplayModeId = NO_PREFERRED_MODE
            window.attributes = params
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to reset display mode", t)
        }
    }
}
