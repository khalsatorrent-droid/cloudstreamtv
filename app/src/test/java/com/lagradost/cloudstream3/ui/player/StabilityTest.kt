package com.lagradost.cloudstream3.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StabilityTest {
    private val mb = 1024L * 1024L

    @Test
    fun `buffer of a 2 GB stick stays small`() {
        val bytes = DeviceProfile.safeBufferBytes(1920 * mb, 900 * mb, 150 * mb, 0)
        assertEquals(160 * mb, bytes)
    }

    @Test
    fun `buffer shrinks when little memory is free`() {
        val bytes = DeviceProfile.safeBufferBytes(1920 * mb, 350 * mb, 150 * mb, 0)
        assertEquals(100 * mb, bytes)
    }

    @Test
    fun `memory of the pool counts as free for the next video`() {
        val first = DeviceProfile.safeBufferBytes(1920 * mb, 400 * mb, 150 * mb, 0)
        val next = DeviceProfile.safeBufferBytes(1920 * mb, 400 * mb - first, 150 * mb, first)
        assertEquals(first, next)
    }

    @Test
    fun `buffer never gets too small to play`() {
        assertEquals(48 * mb, DeviceProfile.safeBufferBytes(1920 * mb, 100 * mb, 150 * mb, 0))
    }

    @Test
    fun `frozen picture is found once`() {
        val detector = FrozenPictureDetector(limitMs = 5_000)
        assertFalse(detector.update(0, true, 10))
        assertFalse(detector.update(1_000, true, 34))
        assertFalse(detector.update(5_000, true, 34))
        assertTrue(detector.update(6_000, true, 34))
        assertFalse(detector.update(7_000, true, 34))
    }

    @Test
    fun `pausing and loading are not a freeze`() {
        val detector = FrozenPictureDetector(limitMs = 5_000)
        detector.update(0, true, 10)
        detector.update(1_000, true, 34)
        assertFalse(detector.update(3_000, false, 34))
        assertFalse(detector.update(60_000, true, 34))
        assertFalse(detector.update(70_000, true, 34))
    }

    @Test
    fun `a decoder that reports no frames is left alone`() {
        val detector = FrozenPictureDetector(limitMs = 5_000)
        for (second in 0L..60L) assertFalse(detector.update(second * 1_000, true, 0))
    }
}
