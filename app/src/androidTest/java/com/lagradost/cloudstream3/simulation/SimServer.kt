package com.lagradost.cloudstream3.simulation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * A small web server inside the test: posters and a video, answered after a delay like a real
 * site. Everything the simulation shows comes from here, so runs can be compared.
 */
class SimServer(private val video: ByteArray? = null, private val delayMs: Long = 60) {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val pool = Executors.newCachedThreadPool()
    val url = "http://127.0.0.1:${socket.localPort}"

    val requests = AtomicInteger()
    val bytesSent = AtomicLong()

    /** Extra paths, for tests */
    val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    /** Paths below /norange/ ignore the Range header, like simple file hosts do */
    private val posters by lazy { List(12) { picture(342, 513, it) } }
    private val wide by lazy { List(4) { picture(1280, 720, it + 20) } }

    init {
        pool.execute {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Throwable) {
                    break
                }
                pool.execute { runCatching { client.use(::serve) } }
            }
        }
    }

    fun close() {
        runCatching { socket.close() }
        pool.shutdownNow()
    }

    private fun serve(client: Socket) {
        client.soTimeout = 20_000
        client.tcpNoDelay = true
        val input = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val output = client.getOutputStream().buffered(64 * 1024)
        while (true) {
            val request = input.readLine() ?: return
            var range: String? = null
            while (true) {
                val line = input.readLine() ?: return
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter('=').trim()
            }
            requests.incrementAndGet()
            val path = request.split(' ').getOrElse(1) { "/" }.substringBefore('?')
            if (delayMs > 0) Thread.sleep(delayMs)
            answer(path, range, output)
            output.flush()
        }
    }

    private fun answer(path: String, range: String?, output: OutputStream) {
        val number = path.substringAfterLast('/').substringBefore('.').toIntOrNull() ?: 0
        val (type, body) = when {
            path.startsWith("/poster/") -> "image/jpeg" to posters[number % posters.size]
            path.startsWith("/wide/") -> "image/jpeg" to wide[number % wide.size]
            path.endsWith("/video.mp4") && video != null -> "video/mp4" to video
            files.containsKey(path.removePrefix("/norange")) ->
                "application/octet-stream" to files[path.removePrefix("/norange")]!!

            else -> null to null
        }
        if (body == null) {
            output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
            return
        }
        val useRange = range != null && !path.startsWith("/norange/")
        val from = if (useRange) range!!.substringBefore('-').toInt() else 0
        val to = if (useRange) range!!.substringAfter('-').toIntOrNull() ?: (body.size - 1) else body.size - 1
        val head = buildString {
            append(if (useRange) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: $type\r\nContent-Length: ${to - from + 1}\r\n")
            if (useRange) append("Content-Range: bytes $from-$to/${body.size}\r\n")
            append("\r\n")
        }
        output.write(head.toByteArray())
        var at = from
        while (at <= to) {
            val n = minOf(64 * 1024, to - at + 1)
            output.write(body, at, n)
            bytesSent.addAndGet(n.toLong())
            at += n
        }
    }

    private fun picture(width: Int, height: Int, seed: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val hue = seed * 47f % 360f
        paint.shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.9f)),
            Color.HSVToColor(floatArrayOf((hue + 80) % 360, 0.8f, 0.3f)), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        val random = java.util.Random(seed.toLong())
        // Some detail, so the files are about as large as real posters
        repeat(500) {
            paint.color = Color.argb(90, random.nextInt(256), random.nextInt(256), random.nextInt(256))
            canvas.drawCircle(random.nextInt(width).toFloat(), random.nextInt(height).toFloat(), 4f + random.nextInt(30), paint)
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
    }
}
