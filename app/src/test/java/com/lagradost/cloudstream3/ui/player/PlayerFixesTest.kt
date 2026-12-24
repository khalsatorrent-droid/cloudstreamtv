package com.lagradost.cloudstream3.ui.player

import androidx.media3.common.C
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class PlayerFixesTest {
    /** Sample order of each channel count, the same as Util.getAudioTrackChannelConfig plays */
    private val layouts = mapOf(
        3 to listOf("FL", "FR", "FC"),
        4 to listOf("FL", "FR", "BL", "BR"),
        5 to listOf("FL", "FR", "FC", "BL", "BR"),
        6 to listOf("FL", "FR", "FC", "LFE", "BL", "BR"),
        7 to listOf("FL", "FR", "FC", "LFE", "BL", "BR", "BC"),
        8 to listOf("FL", "FR", "FC", "LFE", "BL", "BR", "SL", "SR"),
    )

    @Test
    fun downmix_sends_every_channel_to_its_side() {
        for ((channels, layout) in layouts) {
            val (left, right) = StereoDownmixProcessor.stereoWeights(channels)
            assertEquals(channels, left.size)
            assertEquals(channels, right.size)
            layout.forEachIndexed { i, name ->
                val where = "$name of $channels channels"
                when (name) {
                    "FL", "BL", "SL" -> assertTrue(where, left[i] > 0f && right[i] == 0f)
                    "FR", "BR", "SR" -> assertTrue(where, right[i] > 0f && left[i] == 0f)
                    "FC", "BC" -> assertTrue(where, left[i] > 0f && left[i] == right[i])
                    "LFE" -> assertTrue(where, left[i] == 0f && right[i] == 0f)
                }
            }
            // Loud in every channel at once must not clip
            assertTrue(left.sum() <= 1.0001f && right.sum() <= 1.0001f)
        }
    }

    @Test
    fun seeks_stay_inside_the_video() {
        assertEquals(0L, CS3IPlayer.clampSeek(-5_000, 60_000))
        assertEquals(60_000L, CS3IPlayer.clampSeek(70_000, 60_000))
        assertEquals(30_000L, CS3IPlayer.clampSeek(30_000, 60_000))
        // Unknown length
        assertEquals(70_000L, CS3IPlayer.clampSeek(70_000, C.TIME_UNSET))
        assertEquals(0L, CS3IPlayer.clampSeek(-1, C.TIME_UNSET))
    }

    @Test
    fun ranges_are_only_used_when_the_server_supports_them() {
        fun supports(code: Int, vararg headers: Pair<String, String>) =
            ParallelHttpDataSource.supportsRanges(code, headers.associate { it.first to listOf(it.second) })
        assertTrue(supports(206))
        assertTrue(supports(200, "accept-ranges" to "bytes"))
        assertFalse(supports(200))
        assertFalse(supports(200, "Accept-Ranges" to "none"))
    }

    @Test
    fun subtitle_bytes_leave_out_the_rest_of_a_reused_buffer() {
        val buffer = "new cue|end of an older and longer cue".toByteArray()
        assertEquals("new cue", String(CustomDecoder.subtitleBytes(buffer, 0, 7)))
        assertEquals("cue", String(CustomDecoder.subtitleBytes(buffer, 4, 3)))
        // Never outside the array
        assertEquals("cue", String(CustomDecoder.subtitleBytes(buffer, buffer.size - 3, 100)))
        assertArrayEquals(buffer, CustomDecoder.subtitleBytes(buffer, 0, buffer.size))
    }

    @Test
    fun cyrillic_text_grows_in_utf8() {
        // Why the original length must not be used after converting: half of the text was cut off
        val text = "Привет, как дела?"
        val original = text.toByteArray(Charset.forName("windows-1251"))
        assertTrue(text.toByteArray().size > original.size)
    }

    @Test
    fun subtitle_offset_works_without_a_start_time() {
        assertEquals(C.TIME_UNSET, CustomDecoder.offsetStartTime(C.TIME_UNSET, 0))
        assertEquals(-2_000_000L, CustomDecoder.offsetStartTime(C.TIME_UNSET, 2_000))
        assertEquals(2_000_000L, CustomDecoder.offsetStartTime(C.TIME_UNSET, -2_000))
        assertEquals(3_000_000L, CustomDecoder.offsetStartTime(5_000_000, 2_000))
    }
}
