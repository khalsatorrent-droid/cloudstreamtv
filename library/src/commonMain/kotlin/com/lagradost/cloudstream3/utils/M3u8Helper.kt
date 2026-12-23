package com.lagradost.cloudstream3.utils

import com.lagradost.api.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.app
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** backwards api surface */
class M3u8Helper {
    companion object {
        suspend fun generateM3u8(
            source: String,
            streamUrl: String,
            referer: String,
            quality: Int? = null,
            headers: Map<String, String> = mapOf(),
            name: String = source
        ): List<ExtractorLink> {
            return M3u8Helper2.generateM3u8(source, streamUrl, referer, quality, headers, name)
        }
    }


    data class M3u8Stream(
        val streamUrl: String,
        val quality: Int? = null,
        val headers: Map<String, String> = mapOf()
    )

    suspend fun m3u8Generation(m3u8: M3u8Stream, returnThis: Boolean? = true): List<M3u8Stream> {
        return M3u8Helper2.m3u8Generation(m3u8, returnThis ?: true)
    }
}


object M3u8Helper2 {
    private val TAG = "M3u8Helper"

    private val aesCbc = CryptographyProvider.Default.get(AES.CBC)

    suspend fun generateM3u8(
        source: String,
        streamUrl: String,
        referer: String,
        quality: Int? = null,
        headers: Map<String, String> = mapOf(),
        name: String = source
    ): List<ExtractorLink> {
        return m3u8Generation(
            M3u8Helper.M3u8Stream(
                streamUrl = streamUrl,
                quality = quality,
                headers = headers,
            ), true
        )
            .map { stream ->
                newExtractorLink(
                    source,
                    name = name,
                    stream.streamUrl,
                    type = ExtractorLinkType.M3U8
                ) {
                    this.referer = referer
                    this.quality = stream.quality ?: Qualities.Unknown.value
                    this.headers = stream.headers
                }
            }
    }

    private val KEY_METHOD_REGEX = Regex("METHOD=([^,\\s]+)")
    private val URI_REGEX = Regex("URI=\"([^\"]+)\"")
    private val KEY_IV_REGEX = Regex("IV=0[xX]([0-9a-fA-F]+)")
    private val MAP_BYTERANGE_REGEX = Regex("BYTERANGE=\"([^\"]+)\"")
    private val QUALITY_REGEX =
        Regex("""#EXT-X-STREAM-INF:(?:(?:.*?(?:RESOLUTION=\d+x(\d+)).*?\s+(.*))|(?:.*?\s+(.*)))""")

    /** One file of a media playlist, [range] when it is only a part of [url] */
    internal data class Segment(val url: String, val time: Double?, val range: LongRange?)

    internal class MediaPlaylist(
        val segments: List<Segment>,
        /** Number of the first segment */
        val mediaSequence: Long,
        /** Header of fragmented mp4 streams, the segments can not be played without it */
        val initSegment: Segment?,
        val keyUrl: String?,
        /** 16 bytes, null when the playlist has none and the segment number is used */
        val keyIv: ByteArray?,
    )

    /** Reads the segments of a media playlist, urls are left as they are in the text */
    internal fun parseMediaPlaylist(text: String): MediaPlaylist {
        val segments = mutableListOf<Segment>()
        var mediaSequence = 0L
        var initSegment: Segment? = null
        var keyUrl: String? = null
        var keyIv: ByteArray? = null
        var hasKeyTag = false

        var isSegment = false
        var time: Double? = null
        var range: String? = null

        /** "length@start", without a start it follows the previous part of the same file */
        fun parseRange(value: String, url: String): LongRange? {
            val length = value.substringBefore('@').trim().toLongOrNull() ?: return null
            val start = value.substringAfter('@', "").trim().toLongOrNull()
                ?: segments.lastOrNull()?.takeIf { it.url == url }?.range?.let { it.last + 1 }
                ?: 0L
            return start until start + length
        }

        for (rawLine in text.lineSequence()) {
            // Also removes the \r of files with Windows line ends
            val line = rawLine.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF:") -> {
                    isSegment = true
                    time = line.removePrefix("#EXTINF:").substringBefore(',').trim().toDoubleOrNull()
                }

                line.startsWith("#EXT-X-BYTERANGE:") -> range = line.removePrefix("#EXT-X-BYTERANGE:")

                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") ->
                    mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L

                line.startsWith("#EXT-X-MAP:") && initSegment == null -> {
                    val url = URI_REGEX.find(line)?.groupValues?.get(1)
                    if (url != null) {
                        initSegment = Segment(
                            url,
                            null,
                            MAP_BYTERANGE_REGEX.find(line)?.groupValues?.get(1)
                                ?.let { parseRange(it, url) }
                        )
                    }
                }

                line.startsWith("#EXT-X-KEY:") && !hasKeyTag -> {
                    hasKeyTag = true
                    val method = KEY_METHOD_REGEX.find(line)?.groupValues?.get(1)
                    if (method != null && method != "NONE") {
                        keyUrl = URI_REGEX.find(line)?.groupValues?.get(1)
                        keyIv = KEY_IV_REGEX.find(line)?.groupValues?.get(1)?.let(::hexToIv)
                    }
                }

                // Any other tag, these can stand between #EXTINF and the url
                line.startsWith("#") -> Unit

                isSegment -> {
                    segments += Segment(line, time, range?.let { parseRange(it, line) })
                    isSegment = false
                    time = null
                    range = null
                }
            }
        }

        return MediaPlaylist(segments, mediaSequence, initSegment, keyUrl, keyIv)
    }

    /** The 16 bytes that a hexadecimal number like in "IV=0x1A2B..." stands for */
    private fun hexToIv(hex: String): ByteArray {
        val digits = hex.takeLast(32).padStart(32, '0')
        return ByteArray(16) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /** Without an IV in the playlist, it is the number of the segment */
    internal fun sequenceIv(sequence: Long): ByteArray =
        ByteArray(16) { if (it < 8) 0 else (sequence ushr ((15 - it) * 8)).toByte() }

    private fun absoluteExtensionDetermination(url: String): String? {
        val split = url.split("/")
        val gg: String = split[split.size - 1].split("?")[0]
        return if (gg.contains(".")) {
            gg.split(".").ifEmpty { null }?.last()
        } else null
    }

    private fun defaultIv(index: Int): ByteArray {
        return sequenceIv(index + 1L)
    }

    @OptIn(DelicateCryptographyApi::class)
    fun getDecrypted(
        secretKey: ByteArray,
        data: ByteArray,
        iv: ByteArray = byteArrayOf(),
        index: Int,
    ): ByteArray {
        val ivKey = if (iv.isEmpty()) defaultIv(index) else iv
        val aesKey = aesCbc.keyDecoder().decodeFromByteArrayBlocking(AES.Key.Format.RAW, secretKey)
        return aesKey.cipher(padding = true).decryptWithIvBlocking(ivKey, data)
    }

    private fun getParentLink(url: String): String {
        val split = url.split("/").toMutableList()
        split.removeAt(split.lastIndex)
        return split.joinToString("/")
    }

    private fun isNotCompleteUrl(url: String): Boolean {
        return !url.startsWith("https://") && !url.startsWith("http://")
    }

    /** Resolves a playlist entry against the playlist url, as done for variants in [HlsPlaylistParser] */
    private fun resolveUrl(playlistUrl: String, url: String): String {
        return if (isNotCompleteUrl(url)) {
            HlsPlaylistParser.UrlUtil.resolveToUrl(playlistUrl, url).toString()
        } else {
            url
        }
    }

    @Throws
    suspend fun m3u8Generation(
        m3u8: M3u8Helper.M3u8Stream,
        returnThis: Boolean = true
    ): List<M3u8Helper.M3u8Stream> {
        val list = mutableListOf<M3u8Helper.M3u8Stream>()
        val response = app.get(m3u8.streamUrl, headers = m3u8.headers, verify = false).text
        val parsed = HlsPlaylistParser.parse(m3u8.streamUrl, response)

        var anyFound = false
        if (parsed != null) {
            for (video in parsed.variants) {
                // The m3u8 should not be split it that causes a loss of audio, however this can not be done reliably
                // Therefore that should be figured out on the extension level, so only "trick play" is checked for
                if (video.isTrickPlay()) {
                    //println("Denied m3u8Generation, isTrickPlay = ${video.isTrickPlay()} containsAudio = ${video.containsAudio()}, codec = ${video.format.codecs}, url = ${video.url}")
                    continue
                }

                anyFound = true
                val quality = video.format.height
                list.add(
                    M3u8Helper.M3u8Stream(
                        streamUrl = video.url.toString(),
                        quality = if (quality > 0) quality else null,
                        headers = m3u8.headers
                    )
                )
            }
        }

        // If it is not a "Master Playlist", or if it does not contain any playable "Media Playlist" or if it should return itself
        if (parsed == null || !anyFound || returnThis) {
            // Only include it if is a "Media Playlist" (any TS files are found), or if it is a "Master Playlist" (parsing is non null)
            if (parsed != null || parseMediaPlaylist(response).segments.isNotEmpty()) {
                list += m3u8
            } else {
                Log.i(TAG, "M3u8 Playlist is not a \"Master Playlist\" nor a \"Media Playlist\". Removing this link as it is invalid and will not open in player: ${m3u8.streamUrl}")
            }
        }

        return list
    }

    data class TsLink(
        val url: String,
        val time: Double?,
    )

    data class LazyHlsDownloadData(
        private val encryptionData: ByteArray,
        private val encryptionIv: ByteArray,
        val isEncrypted: Boolean,
        val allTsLinks: List<TsLink>,
        val relativeUrl: String,
        val headers: Map<String, String>,
    ) {

        val size get() = allTsLinks.size

        /** Number of the first segment in the playlist, encrypted segments can depend on it */
        internal var mediaSequence: Long = 0L

        /** Same order as [allTsLinks], for segments that are only a part of a file */
        internal var ranges: List<LongRange?> = emptyList()

        internal var initSegment: Segment? = null

        suspend fun resolveLinkWhileSafe(
            index: Int,
            tries: Int = 3,
            failDelay: Long = 3000,
            condition: (() -> Boolean)
        ): ByteArray? {
            for (i in 0 until tries) {
                if (!condition()) return null

                try {
                    val out = resolveLink(index)
                    return if (condition()) out else null
                } catch (e: IllegalArgumentException) {
                    return null
                } catch (e: CancellationException) {
                    return null
                } catch (t: Throwable) {
                    delay(failDelay)
                }
            }
            return null
        }

        suspend fun resolveLinkSafe(
            index: Int,
            tries: Int = 3,
            failDelay: Long = 3000
        ): ByteArray? {
            for (i in 0 until tries) {
                try {
                    return resolveLink(index)
                } catch (e: IllegalArgumentException) {
                    return null
                } catch (e: CancellationException) {
                    return null
                } catch (t: Throwable) {
                    delay(failDelay)
                }
            }
            return null
        }

        @Throws
        suspend fun resolveLink(index: Int): ByteArray {
            if (index < 0 || index >= size) throw IllegalArgumentException("index must be in the bounds of the ts")
            val tsData = download(allTsLinks[index].url, ranges.getOrNull(index))

            // Some sources respond with "error 404" or similar, this checks for small responses that
            // looks like ASCII
            if (tsData.size < 128 && tsData.all { it >= 0 }) throw ErrorLoadingException("ASCII found instead of data")

            val segment = if (isEncrypted) {
                val iv = if (encryptionIv.isEmpty()) sequenceIv(mediaSequence + index) else encryptionIv
                getDecrypted(encryptionData, tsData, iv, index)
            } else {
                tsData
            }

            // The file starts with the header, everything after it only continues the file
            val header = initSegment.takeIf { index == 0 } ?: return segment
            return download(header.url, header.range) + segment
        }

        private suspend fun download(url: String, range: LongRange?): ByteArray {
            val response = app.get(
                url,
                headers = if (range == null) headers
                else headers + mapOf("Range" to "bytes=${range.first}-${range.last}"),
                verify = false
            )
            val body = response.body
            val data = try {
                // An error page is not a part of the video, it was written into the download
                if (!response.isSuccessful) throw ErrorLoadingException("HTTP ${response.code}")
                body.bytes()
            } finally {
                body.close()
            }
            if (data.isEmpty()) throw ErrorLoadingException("no data")
            // The server ignored the range and sent the whole file
            if (range != null && response.code == 200 && data.size > range.last) {
                return data.copyOfRange(range.first.toInt(), range.last.toInt() + 1)
            }
            return data
        }
    }

    @Throws
    suspend fun hslLazy(
        playlistStream: M3u8Helper.M3u8Stream,
        selectBest: Boolean = true,
        requireAudio: Boolean,
        depth: Int = 3,
    ): LazyHlsDownloadData {
        // Allow nesting, but not too much:
        // Master Playlist (different videos)
        // -> Media Playlist (different qualities of the same video)
        // -> Media Segments (ts files of a single video)
        if (depth < 0) {
            throw IllegalArgumentException()
        }

        val playlistResponse =
            app.get(
                playlistStream.streamUrl,
                headers = playlistStream.headers,
                verify = false
            ).text

        val parsed = HlsPlaylistParser.parse(playlistStream.streamUrl, playlistResponse)
        if (parsed != null) {
            // find first with no audio group if audio is required, as otherwise muxing is required
            // as m3u8 files can include separate tracks for dubs/subs
            val variants = if (requireAudio) {
                parsed.variants.filter { it.isPlayableStandalone(parsed) }
            } else {
                parsed.variants.filter { !it.isTrickPlay() }
            }

            if (variants.isEmpty()) {
                throw IllegalStateException(
                    if (requireAudio) "M3u8 contains no video with audio"
                    else "M3u8 contains no video"
                )
            }

            // M3u8 can also include different camera angles (parsed.videos) for the same quality
            // but here the default is used
            val bestVideo = if (selectBest) {
                // Sort by pixels, while this normally is a bad idea if one is -1,
                // in the m3u8 parsing must contains both or neither, so NO_VALUE => 1
                // Tie break on averageBitrate
                variants.maxBy { (it.format.width * it.format.height).toLong() * 1000L + it.format.averageBitrate.toLong() }
            } else {
                variants.minBy { (it.format.width * it.format.height).toLong() * 1000L + it.format.averageBitrate.toLong() }
            }

            val quality = bestVideo.format.height
            return hslLazy(
                playlistStream = M3u8Helper.M3u8Stream(
                    bestVideo.url.toString(),
                    if (quality > 0) quality else null,
                    playlistStream.headers
                ),
                selectBest = selectBest,
                requireAudio = requireAudio,
                depth = depth - 1
            )
        }

        // This is already a "Media Segments" file

        val playlist = parseMediaPlaylist(playlistResponse)
        if (playlist.segments.isEmpty()) throw IllegalStateException("M3u8 must contains TS files")

        // Encryption, this is because crunchy uses it
        val encryptionIv = playlist.keyIv ?: byteArrayOf()
        var encryptionData = byteArrayOf()
        val encryptionState = playlist.keyUrl != null

        if (playlist.keyUrl != null) {
            val encryptionUrl = resolveUrl(playlistStream.streamUrl, playlist.keyUrl)
            val encryptionKeyResponse =
                app.get(encryptionUrl, headers = playlistStream.headers, verify = false)
            val body = encryptionKeyResponse.body
            encryptionData = body.bytes()
            body.close()
        }

        val relativeUrl = getParentLink(playlistStream.streamUrl)
        val allTsList = playlist.segments.map { segment ->
            TsLink(url = resolveUrl(playlistStream.streamUrl, segment.url), time = segment.time)
        }

        return LazyHlsDownloadData(
            encryptionData = encryptionData,
            encryptionIv = encryptionIv,
            isEncrypted = encryptionState,
            allTsLinks = allTsList,
            relativeUrl = relativeUrl,
            headers = playlistStream.headers
        ).apply {
            mediaSequence = playlist.mediaSequence
            ranges = playlist.segments.map { it.range }
            initSegment = playlist.initSegment?.let {
                it.copy(url = resolveUrl(playlistStream.streamUrl, it.url))
            }
        }
    }
}
