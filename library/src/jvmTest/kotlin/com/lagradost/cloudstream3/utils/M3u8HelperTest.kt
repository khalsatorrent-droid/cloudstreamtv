package com.lagradost.cloudstream3.utils

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class M3u8HelperTest {
    private lateinit var server: HttpServer
    private lateinit var host: String
    private val requestedPaths: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val segment = ByteArray(256) { (it or 0x80).toByte() }

    @BeforeTest
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        host = "127.0.0.1:${server.address.port}"
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requestedPaths += path
            val body = when (path) {
                "/a/b/index.m3u8" -> playlist(key = null).encodeToByteArray()
                "/a/b/encrypted.m3u8" -> playlist(key = "/keys/k.bin").encodeToByteArray()
                "/a/b/seg0.ts", "/root/seg1.ts", "/proto/seg2.ts" -> segment
                "/keys/k.bin" -> ByteArray(16)
                else -> null
            }
            val bytes = body ?: "404 not found".encodeToByteArray()
            exchange.sendResponseHeaders(if (body == null) 404 else 200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
    }

    private fun playlist(key: String?): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-TARGETDURATION:10")
        if (key != null) appendLine("#EXT-X-KEY:METHOD=AES-128,URI=\"$key\"")
        appendLine("#EXTINF:10.0,")
        appendLine("seg0.ts")
        appendLine("#EXTINF:10.0,")
        appendLine("/root/seg1.ts")
        appendLine("#EXTINF:10.0,")
        appendLine("//$host/proto/seg2.ts")
        appendLine("#EXT-X-ENDLIST")
    }

    @Test
    fun hslLazyResolvesSegmentUrlsAgainstPlaylistUrl() = runBlocking {
        val data = M3u8Helper2.hslLazy(
            M3u8Helper.M3u8Stream("http://$host/a/b/index.m3u8?token=abc"),
            requireAudio = false,
        )

        assertEquals(
            listOf(
                "http://$host/a/b/seg0.ts",
                "http://$host/root/seg1.ts",
                "http://$host/proto/seg2.ts",
            ),
            data.allTsLinks.map { it.url },
        )
        for (index in 0 until data.size) {
            assertContentEquals(segment, data.resolveLink(index))
        }
    }

    @Test
    fun hslLazyResolvesKeyUrlAgainstPlaylistUrl() = runBlocking {
        M3u8Helper2.hslLazy(
            M3u8Helper.M3u8Stream("http://$host/a/b/encrypted.m3u8"),
            requireAudio = false,
        )

        assertTrue("/keys/k.bin" in requestedPaths, "requested: $requestedPaths")
    }

    // ---- parsing

    @Test
    fun readsPlaylistsWithWindowsLineEndsAndTagsBeforeTheUrl() {
        val text = listOf(
            "#EXTM3U", "#EXT-X-MEDIA-SEQUENCE:7",
            "#EXTINF:9.6,Title, with a comma",
            "#EXT-X-PROGRAM-DATE-TIME:2026-12-23T21:00:00Z",
            "", "a.ts?x=1",
            "#EXTINF:10,", "#EXT-X-DISCONTINUITY", "b.ts",
            "#EXT-X-ENDLIST",
        )
        for (end in listOf("\n", "\r\n")) {
            val playlist = M3u8Helper2.parseMediaPlaylist(text.joinToString(end))
            assertEquals(listOf("a.ts?x=1", "b.ts"), playlist.segments.map { it.url })
            assertEquals(listOf<Double?>(9.6, 10.0), playlist.segments.map { it.time })
            assertEquals(7L, playlist.mediaSequence)
        }
    }

    @Test
    fun readsByteRangesAndTheInitSegment() {
        val playlist = M3u8Helper2.parseMediaPlaylist(
            """
            #EXTM3U
            #EXT-X-MAP:URI="movie.mp4",BYTERANGE="800@0"
            #EXTINF:4,
            #EXT-X-BYTERANGE:1000@800
            movie.mp4
            #EXTINF:4,
            #EXT-X-BYTERANGE:500
            movie.mp4
            """.trimIndent()
        )
        assertEquals(0L..799L, playlist.initSegment?.range)
        assertEquals(listOf<LongRange?>(800L..1799L, 1800L..2299L), playlist.segments.map { it.range })
    }

    @Test
    fun readsTheKeyInAnyOrder() {
        val playlist = M3u8Helper2.parseMediaPlaylist(
            "#EXT-X-KEY:METHOD=AES-128,IV=0x000102030405060708090A0B0C0D0E0F,URI=\"k.bin\",KEYFORMAT=\"identity\"\n#EXTINF:1,\na.ts"
        )
        assertEquals("k.bin", playlist.keyUrl)
        assertContentEquals(ByteArray(16) { it.toByte() }, playlist.keyIv)
        assertEquals(null, M3u8Helper2.parseMediaPlaylist("#EXT-X-KEY:METHOD=NONE\n#EXTINF:1,\na.ts").keyUrl)
    }

    // ---- downloading like the app does it

    private fun encrypt(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(
                javax.crypto.Cipher.ENCRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(key, "AES"),
                javax.crypto.spec.IvParameterSpec(iv)
            )
            doFinal(data)
        }

    /** Serves [files], with support for Range */
    private fun serve(files: Map<String, ByteArray>, ranges: Boolean = true) {
        server.removeContext("/")
        server.createContext("/") { exchange ->
            val file = files[exchange.requestURI.path]
            val range = exchange.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.split("-")
            val (code, body) = when {
                file == null -> 404 to ByteArray(4000) { 'x'.code.toByte() }
                range != null && ranges -> 206 to file.copyOfRange(range[0].toInt(), range[1].toInt() + 1)
                else -> 200 to file
            }
            exchange.sendResponseHeaders(code, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
    }

    private suspend fun open(path: String) =
        M3u8Helper2.hslLazy(M3u8Helper.M3u8Stream("http://$host$path"), requireAudio = false)

    @Test
    fun decryptsWithTheIvOfThePlaylist() = runBlocking {
        val key = ByteArray(16) { (it * 3).toByte() }
        val iv = ByteArray(16) { (0xF0 + it).toByte() }
        val hex = iv.joinToString("") { "%02X".format(it) }
        serve(
            mapOf(
                "/v.m3u8" to "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\",IV=0x$hex\n#EXTINF:1,\ns\n".toByteArray(),
                "/k" to key,
                "/s" to encrypt(segment, key, iv),
            )
        )
        assertContentEquals(segment, open("/v.m3u8").resolveLink(0))
    }

    @Test
    fun decryptsWithTheSegmentNumberWhenThereIsNoIv() = runBlocking {
        val key = ByteArray(16) { (it * 5).toByte() }
        // Large numbers are common, some servers use the time
        for (first in listOf(0L, 1L, 300L, 5_000_000_000L)) {
            val files = mutableMapOf(
                "/v.m3u8" to buildString {
                    append("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:$first\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n")
                    repeat(3) { append("#EXTINF:1,\ns$it\n") }
                }.toByteArray(),
                "/k" to key,
            )
            repeat(3) {
                val iv = java.nio.ByteBuffer.allocate(16).putLong(0L).putLong(first + it).array()
                files["/s$it"] = encrypt(segment, key, iv)
            }
            serve(files)
            val data = open("/v.m3u8")
            repeat(3) { assertContentEquals(segment, data.resolveLink(it), "segment $it from $first") }
        }
    }

    @Test
    fun fragmentedMp4StartsWithItsHeader() = runBlocking {
        val movie = ByteArray(3000) { (it % 251 or 0x80).toByte() }
        val files = mapOf(
            "/v.m3u8" to ("#EXTM3U\n#EXT-X-MAP:URI=\"m.mp4\",BYTERANGE=\"800@0\"\n" +
                    "#EXTINF:1,\n#EXT-X-BYTERANGE:1200@800\nm.mp4\n#EXTINF:1,\n#EXT-X-BYTERANGE:1000\nm.mp4\n").toByteArray(),
            "/m.mp4" to movie,
        )
        // Also when the server ignores the range and sends everything
        for (ranges in listOf(true, false)) {
            serve(files, ranges)
            val data = open("/v.m3u8")
            assertContentEquals(movie, data.resolveLink(0) + data.resolveLink(1))
        }
    }

    @Test
    fun errorPagesAreNotPartOfTheVideo() = runBlocking {
        serve(mapOf("/v.m3u8" to "#EXTM3U\n#EXTINF:1,\nmissing.ts\n".toByteArray()))
        assertEquals(null, open("/v.m3u8").resolveLinkSafe(0, tries = 1, failDelay = 0))
    }
}
