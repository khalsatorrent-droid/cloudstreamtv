package com.lagradost.cloudstream3.simulation

import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lagradost.cloudstream3.ui.player.CustomDecoder
import com.lagradost.cloudstream3.ui.player.ParallelHttpDataSource
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.charset.Charset
import java.util.Random
import java.util.concurrent.atomic.AtomicReference

/** Stress tests of single parts of the player, on a real Android runtime */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class ComponentSimulationTest {
    private val film = ByteArray(20 * 1024 * 1024 + 12_345).also { Random(1).nextBytes(it) }
    private lateinit var server: SimServer
    private val crash = AtomicReference<Throwable>()
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        server = SimServer(delayMs = 5)
        server.files["/film.bin"] = film
        // What would close the whole app
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, t -> crash.set(t) }
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        server.close()
    }

    private fun source() = ParallelHttpDataSource.Factory(
        DefaultHttpDataSource.Factory(), connections = 4, chunkBytes = 512 * 1024
    ).createDataSource()

    private fun spec(path: String, from: Long = 0) =
        DataSpec.Builder().setUri(Uri.parse(server.url + path)).setPosition(from).build()

    private fun read(source: ParallelHttpDataSource, count: Int): ByteArray {
        val out = ByteArray(count)
        var at = 0
        while (at < count) {
            val n = source.read(out, at, count - at)
            if (n == C.RESULT_END_OF_INPUT) break
            at += n
        }
        return out.copyOf(at)
    }

    @Test
    fun parallel_connections_give_the_right_bytes() {
        val source = source() as ParallelHttpDataSource
        assertEquals(film.size.toLong(), source.open(spec("/film.bin")))
        assertArrayEquals(film, read(source, film.size + 10))
        source.close()

        // Seeks like a viewer
        val random = Random(2)
        repeat(25) {
            val from = random.nextInt(film.size - 1)
            val count = minOf(random.nextInt(3_000_000) + 1, film.size - from)
            assertEquals((film.size - from).toLong(), source.open(spec("/film.bin", from.toLong())))
            assertArrayEquals("from $from", film.copyOfRange(from, from + count), read(source, count))
            source.close()
        }
        assertNull(crash.get())
    }

    @Test
    fun server_without_ranges_sends_the_film_only_once() {
        val source = source() as ParallelHttpDataSource
        source.open(spec("/norange/film.bin"))
        assertArrayEquals(film, read(source, film.size + 10))
        source.close()
        assertTrue(
            "sent ${server.bytesSent.get()} of ${film.size}",
            server.bytesSent.get() < film.size * 11L / 10
        )
    }

    @Test
    fun closing_in_the_middle_does_not_crash() {
        val random = Random(3)
        repeat(80) {
            val source = source() as ParallelHttpDataSource
            source.open(spec("/film.bin", random.nextInt(film.size / 2).toLong()))
            runCatching { read(source, 600_000 + random.nextInt(1_500_000)) }
            source.close()
        }
        SystemClock.sleep(500)
        assertNull(crash.get()?.stackTraceToString(), crash.get())
    }

    // ---- Subtitles

    private fun parse(data: ByteArray, format: Format? = null, offset: Int = 0, length: Int = data.size): List<CuesWithTiming> {
        val cues = ArrayList<CuesWithTiming>()
        CustomDecoder(format).parse(data, offset, length, SubtitleParser.OutputOptions.allCues()) { cues.add(it) }
        return cues
    }

    private fun srt(lines: List<String>) = lines.mapIndexed { i, text ->
        "${i + 1}\n00:00:%02d,000 --> 00:00:%02d,900\n$text\n".format(i, i)
    }.joinToString("\n")

    @Test
    fun old_encodings_keep_every_line() {
        val lines = List(50) { "Привет, как дела сегодня? Строка номер $it" }
        val cues = parse(srt(lines).toByteArray(Charset.forName("windows-1251")))
        assertEquals(50, cues.size)
        assertTrue(cues.last().cues.first().text.toString().contains("49"))
    }

    @Test
    fun very_short_subtitles_work() {
        assertEquals(1, parse("1\n00:00:01,000 --> 00:00:02,000\nHi\n".toByteArray()).size)
        // Nothing to show, but nothing to fail on either
        parse("Hi".toByteArray(), Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_SUBRIP).build())
    }

    @Test
    fun the_rest_of_a_reused_buffer_is_not_shown() {
        val current = "1\n00:00:01,000 --> 00:00:02,000\nNew line\n\n".toByteArray()
        val buffer = current + "2\n00:00:03,000 --> 00:00:04,000\nOld line\n\n".toByteArray()
        val cues = parse(buffer, length = current.size)
        assertEquals(listOf("New line"), cues.map { it.cues.first().text.toString().trim() })
    }

    @Test
    fun picture_subtitles_stay_intact() {
        fun section(type: Int, vararg data: Int) =
            byteArrayOf(type.toByte(), (data.size shr 8).toByte(), data.size.toByte()) +
                    data.map { it.toByte() }.toByteArray()

        // A picture of 4x2 in one color, values above 127 are what text decoding destroys
        val sample = section(0x16, 0x07, 0x80, 0x04, 0x38, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 100, 0, 200) +
                section(0x14, 0, 0, 0xC8, 0xEB, 0x80, 0x80, 0xFF) +
                section(0x15, 0, 0, 0, 0xC0, 0, 0, 12, 0, 4, 0, 2, 0xC8, 0xC8, 0xC8, 0xC8, 0xC8, 0xC8, 0xC8, 0xC8) +
                section(0x80)
        val cues = parse(sample, Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_PGS).build())
        val bitmap = cues.firstOrNull()?.cues?.firstOrNull()?.bitmap
        assertNotNull("no picture", bitmap)
        assertEquals(4, bitmap!!.width)
        assertEquals(2, bitmap.height)
    }
}
