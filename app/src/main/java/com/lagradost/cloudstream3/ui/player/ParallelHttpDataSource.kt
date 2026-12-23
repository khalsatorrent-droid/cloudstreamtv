package com.lagradost.cloudstream3.ui.player

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Reads a video over several HTTP connections at once, each fetching the next piece of the file
 * with a Range request, like NuvioTV's parallel connections. Servers that limit the speed of
 * each connection (many debrid and file hosts) then deliver several times faster.
 *
 * The first piece after every open is read over a single connection, so the short reads an
 * extractor makes (headers, the index at the end of an mkv) do not start any extra downloads.
 * Only when playback reads on past it do the parallel connections start. Files of unknown
 * length, and servers that do not say they can send a part of a file, play over one connection
 * as before.
 */
@OptIn(UnstableApi::class)
class ParallelHttpDataSource private constructor(
    private val upstreamFactory: HttpDataSource.Factory,
    private val connections: Int,
    private val chunkBytes: Int,
) : HttpDataSource {

    class Factory(
        private val upstreamFactory: HttpDataSource.Factory,
        private val connections: Int,
        private val chunkBytes: Int = DEFAULT_CHUNK_BYTES,
    ) : HttpDataSource.Factory {
        override fun createDataSource(): HttpDataSource =
            ParallelHttpDataSource(upstreamFactory, connections.coerceIn(2, 8), chunkBytes)

        override fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): HttpDataSource.Factory {
            upstreamFactory.setDefaultRequestProperties(defaultRequestProperties)
            return this
        }
    }

    companion object {
        private const val TAG = "ParallelHttp"
        const val DEFAULT_CHUNK_BYTES = 2 * 1024 * 1024
        private const val MAX_ATTEMPTS = 3
        private const val RETRY_DELAY_MS = 250L

        /**
         * If the server can send a part of a file. One that can not answers every Range request
         * with the whole file from the start (200), and each piece would then be downloaded
         * from byte 0 up to where it begins, more and more the further the film is.
         */
        internal fun supportsRanges(code: Int, headers: Map<String, List<String>>): Boolean {
            if (code == 206) return true
            return headers.any { (name, values) ->
                name.equals("Accept-Ranges", ignoreCase = true) &&
                        values.any { it.contains("bytes", ignoreCase = true) }
            }
        }
    }

    private val listeners = ArrayList<TransferListener>()
    private val requestProperties = HashMap<String, String>()

    /** The connection of the open: the first piece, and all of it in single mode */
    private var first: HttpDataSource? = null
    private var dataSpec: DataSpec? = null
    private var openedAt = 0L

    /** Bytes from [openedAt] to the end, C.LENGTH_UNSET when unknown */
    private var length = C.LENGTH_UNSET.toLong()
    private var position = 0L // relative to openedAt

    /** Decided on every open, see [supportsRanges] */
    private var canUseRanges = false

    /** The server refused the extra connections (too many requests...), stay on one from then on */
    private var refusedParallel = false

    // Parallel mode
    private var parallel: Parallel? = null

    /** Piece buffers kept between opens (a seek opens again), so seeking makes no garbage */
    private val spareBuffers = ArrayList<ByteArray>()

    private fun newUpstream(): HttpDataSource = upstreamFactory.createDataSource().also { source ->
        listeners.forEach { source.addTransferListener(it) }
        requestProperties.forEach { (k, v) -> source.setRequestProperty(k, v) }
    }

    override fun addTransferListener(transferListener: TransferListener) {
        listeners.add(transferListener)
        first?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        close()
        this.dataSpec = dataSpec
        openedAt = dataSpec.position
        position = 0
        val source = newUpstream()
        first = source
        length = source.open(withRangeProbe(dataSpec))
        canUseRanges = supportsRanges(source.responseCode, source.responseHeaders)
        return length
    }

    /**
     * Asks for "the whole file as a range" when it is read from the start, like browsers do:
     * the answer (206 or 200) then tells if the server supports ranges.
     */
    private fun withRangeProbe(dataSpec: DataSpec): DataSpec {
        if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) return dataSpec
        if (dataSpec.httpRequestHeaders.keys.any { it.equals("Range", ignoreCase = true) }) return dataSpec
        return dataSpec.withAdditionalHeaders(mapOf("Range" to "bytes=0-"))
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        parallel?.let { return it.read(buffer, offset, length) }
        val total = this.length
        val single = total == C.LENGTH_UNSET.toLong() || total <= chunkBytes * 2L ||
                !canUseRanges || refusedParallel
        // Single connection for the first piece, or for all of a file of unknown size
        if (single || position < chunkBytes) {
            val limit = if (!single) min(length.toLong(), chunkBytes - position).toInt() else length
            val read = first?.read(buffer, offset, limit) ?: return C.RESULT_END_OF_INPUT
            if (read > 0) position += read
            return read
        }
        // Past the first piece of a large file: the rest comes over parallel connections
        first?.let {
            try {
                it.close()
            } catch (_: IOException) {
            }
        }
        first = null
        val spec = dataSpec ?: throw IOException("Not open")
        parallel = Parallel(spec, openedAt + position, total - position).also { it.start() }
        return parallel!!.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = first?.uri ?: dataSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        first?.responseHeaders ?: parallel?.responseHeaders ?: emptyMap()

    override fun getResponseCode(): Int = first?.responseCode ?: parallel?.responseCode ?: -1

    override fun close() {
        parallel?.stop()
        parallel = null
        first?.let {
            try {
                it.close()
            } catch (_: IOException) {
            }
        }
        first = null
    }

    override fun setRequestProperty(name: String, value: String) {
        requestProperties[name] = value
    }

    override fun clearRequestProperty(name: String) {
        requestProperties.remove(name)
    }

    override fun clearAllRequestProperties() {
        requestProperties.clear()
    }

    /** Pieces from [start] on, [total] bytes, fetched by [connections] workers */
    private inner class Parallel(
        private val spec: DataSpec,
        private val start: Long,
        private val total: Long,
    ) {
        private val pieceCount = ((total + chunkBytes - 1) / chunkBytes).toInt()
        private val nextToFetch = AtomicInteger(0)

        // At most this many pieces held at once: being fetched or waiting to be read
        private val slots = connections * 2
        private val freeBuffers = LinkedBlockingQueue<ByteArray>()
        private val done = HashMap<Int, Piece>()
        private val lock = Object()

        @Volatile
        private var stopped = false
        private var failure: IOException? = null
        private val active = java.util.Collections.synchronizedSet(HashSet<HttpDataSource>())
        private val pool = ThreadPoolExecutor(
            connections, connections, 10, TimeUnit.SECONDS, LinkedBlockingQueue()
        ) { r -> Thread(r, "ParallelHttp").apply { isDaemon = true } }

        var responseHeaders: Map<String, List<String>>? = null
        var responseCode: Int? = null

        private var readIndex = 0
        private var current: Piece? = null
        private var currentOffset = 0

        private inner class Piece(val buffer: ByteArray, val size: Int)

        fun start() {
            repeat(slots) {
                freeBuffers.add(spareBuffers.removeLastOrNull() ?: ByteArray(chunkBytes))
            }
            repeat(connections) { pool.execute { work() } }
        }

        private fun work() {
            try {
                while (!stopped) {
                    // Keep the order: a piece is only started when a buffer is free for it
                    val buffer = freeBuffers.take()
                    val index = nextToFetch.getAndIncrement()
                    if (index >= pieceCount || stopped) {
                        freeBuffers.add(buffer)
                        return
                    }
                    val size = fetch(index, buffer)
                    synchronized(lock) {
                        done[index] = Piece(buffer, size)
                        lock.notifyAll()
                    }
                }
            } catch (_: InterruptedException) {
            } catch (e: IOException) {
                fail(e)
            } catch (t: Throwable) {
                // stop() closes the connections from another thread, and one that is being used
                // at that moment fails with more than IOException. Uncaught in this thread it
                // would take the whole app down
                fail(IOException(t))
            }
        }

        private fun fail(e: IOException) {
            synchronized(lock) {
                if (failure == null) failure = e
                lock.notifyAll()
            }
        }

        private fun fetch(index: Int, buffer: ByteArray): Int {
            val from = start + index.toLong() * chunkBytes
            val size = min(chunkBytes.toLong(), total - index.toLong() * chunkBytes).toInt()
            var attempt = 0
            while (true) {
                if (stopped) throw InterruptedIOException()
                val source = newUpstream()
                active.add(source)
                try {
                    source.open(spec.buildUpon().setPosition(from).setLength(size.toLong()).build())
                    if (responseHeaders == null) {
                        responseHeaders = source.responseHeaders
                        responseCode = source.responseCode
                    }
                    var got = 0
                    while (got < size) {
                        val read = source.read(buffer, got, size - got)
                        if (read == C.RESULT_END_OF_INPUT) break
                        got += read
                    }
                    if (got < size) throw IOException("Piece $index ended at $got of $size bytes")
                    return size
                } catch (e: IOException) {
                    if (stopped || ++attempt >= MAX_ATTEMPTS) throw e
                    Log.w(TAG, "Piece $index failed ($e), retrying")
                    Thread.sleep(RETRY_DELAY_MS * attempt)
                } finally {
                    active.remove(source)
                    try {
                        source.close()
                    } catch (_: IOException) {
                    }
                }
            }
        }

        fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            var piece = current
            if (piece == null) {
                if (readIndex >= pieceCount) return C.RESULT_END_OF_INPUT
                synchronized(lock) {
                    while (!done.containsKey(readIndex)) {
                        failure?.let { cause ->
                            // The player opens the file again after an error, on one connection
                            if (cause is HttpDataSource.InvalidResponseCodeException) refusedParallel = true
                            throw cause
                        }
                        if (stopped) throw InterruptedIOException()
                        try {
                            lock.wait(1000)
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw InterruptedIOException()
                        }
                    }
                    piece = done.remove(readIndex)
                }
                current = piece
                currentOffset = 0
            }
            val p = piece!!
            val count = min(length, p.size - currentOffset)
            System.arraycopy(p.buffer, currentOffset, buffer, offset, count)
            currentOffset += count
            if (currentOffset >= p.size) {
                current = null
                readIndex++
                freeBuffers.add(p.buffer)
            }
            return count
        }

        fun stop() {
            stopped = true
            pool.shutdownNow()
            // Unblock connections that are waiting for data
            // The connections remove themselves from this set while it is read
            synchronized(active) { ArrayList(active) }.forEach {
                try {
                    it.close()
                } catch (_: Throwable) {
                }
            }
            synchronized(lock) { lock.notifyAll() }
            // The buffers can be used again once no connection writes into them any more
            val finished = try {
                pool.awaitTermination(2, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
            if (finished) {
                synchronized(lock) {
                    spareBuffers.addAll(freeBuffers)
                    done.values.forEach { spareBuffers.add(it.buffer) }
                    current?.let { spareBuffers.add(it.buffer) }
                    freeBuffers.clear()
                    done.clear()
                    current = null
                }
            }
        }
    }
}
