package com.lagradost.cloudstream3.ui.player

/**
 * Tells when a video that should be playing shows no new frames.
 *
 * Only counts once frames were seen moving: a device that does not report the frames of a
 * tunneled decoder at all must not look frozen.
 */
internal class FrozenPictureDetector(private val limitMs: Long = 5_000L) {
    private var lastFrames = -1
    private var lastChangeMs = 0L
    private var seenMoving = false

    /**
     * @param watching the video plays right now (not paused, not loading)
     * @param frames how many frames were shown so far
     * @return true once per freeze
     */
    fun update(nowMs: Long, watching: Boolean, frames: Int): Boolean {
        if (!watching) {
            lastFrames = -1
            seenMoving = false
            return false
        }
        if (frames != lastFrames) {
            if (lastFrames >= 0) seenMoving = true
            lastFrames = frames
            lastChangeMs = nowMs
            return false
        }
        if (!seenMoving || nowMs - lastChangeMs < limitMs) return false
        seenMoving = false
        return true
    }
}
