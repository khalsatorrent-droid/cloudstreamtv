package com.lagradost.cloudstream3.simulation

import android.app.Activity
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Measures the work of the main thread per frame: input, animation, layout and drawing. That is
 * what an app can change, and unlike the time of the whole frame it does not depend on the
 * graphics of the machine the emulator runs on.
 *
 * With [profile] it also looks at what the main thread is doing every few milliseconds.
 */
class SmoothnessMeter(private val activity: Activity, private val profile: Boolean) {
    private val thread = HandlerThread("SimMetrics").apply { start() }
    private val handler = Handler(thread.looper)

    /** How much the main thread worked so far, in ms, without what it waited for */
    private fun mainThreadWork(): Long {
        val answer = LinkedBlockingQueue<Long>()
        activity.runOnUiThread { answer.add(SystemClock.currentThreadTimeMillis()) }
        return answer.poll(30, TimeUnit.SECONDS) ?: 0
    }

    fun memory(name: String) {
        val info = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        val runtime = Runtime.getRuntime()
        log(
            "RESULT memory $name | heap ${(runtime.totalMemory() - runtime.freeMemory()) / 1048576} MB, " +
                    "native ${Debug.getNativeHeapAllocatedSize() / 1048576} MB, " +
                    "graphics ${(info.getMemoryStat("summary.graphics")?.toIntOrNull() ?: 0) / 1024} MB, " +
                    "all ${info.totalPss / 1024} MB"
        )
    }

    fun measure(name: String, block: () -> Unit) {
        val frames = Collections.synchronizedList(ArrayList<Double>())
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val ns = UI_PARTS.sumOf { metrics.getMetric(it) }
            frames.add(ns / 1e6)
        }
        activity.runOnUiThread { activity.window.addOnFrameMetricsAvailableListener(listener, handler) }
        SystemClock.sleep(50)

        val sampler = if (profile) Sampler().apply { start() } else null
        val workBefore = mainThreadWork()
        val appBefore = Process.getElapsedCpuTime()
        val gcBefore = Debug.getRuntimeStat("art.gc.gc-count").toLongOrNull() ?: 0
        val start = SystemClock.elapsedRealtime()
        val failure = runCatching(block).exceptionOrNull()
        val took = SystemClock.elapsedRealtime() - start
        val appWork = Process.getElapsedCpuTime() - appBefore
        val work = mainThreadWork() - workBefore
        val gc = (Debug.getRuntimeStat("art.gc.gc-count").toLongOrNull() ?: 0) - gcBefore
        sampler?.finish(name)

        SystemClock.sleep(150)
        activity.runOnUiThread {
            runCatching { activity.window.removeOnFrameMetricsAvailableListener(listener) }
        }
        val sorted = synchronized(frames) { frames.sorted() }
        failure?.let { throw it }
        log("RESULT work $name | main $work ms | app $appWork ms | took $took ms")
        if (sorted.isEmpty()) return log("RESULT $name | no frames")
        fun at(p: Double) = sorted[((sorted.size - 1) * p).toInt()]
        log(
            "RESULT %s | frames %d | median %.1f | p90 %.1f | p95 %.1f | p99 %.1f | max %.1f | over16ms %d (%.1f%%) | over50ms %d | gc %d | %d ms".format(
                java.util.Locale.US, name, sorted.size, at(0.5), at(0.9), at(0.95), at(0.99), sorted.last(),
                sorted.count { it > 16.6 }, 100.0 * sorted.count { it > 16.6 } / sorted.size,
                sorted.count { it > 50 }, gc, took
            )
        )
    }

    private class Sampler : Thread("SimSampler") {
        @Volatile
        private var running = true
        private val inclusive = HashMap<String, Int>()
        private val firstOfApp = HashMap<String, Int>()
        private var busy = 0
        private var total = 0

        override fun run() {
            priority = MAX_PRIORITY
            val main = Looper.getMainLooper().thread
            while (running) {
                val stack = main.stackTrace
                total++
                val top = stack.firstOrNull()
                if (top != null && top.methodName != "nativePollOnce") {
                    busy++
                    val seen = HashSet<String>()
                    for (frame in stack) {
                        val key = frame.className.substringAfterLast('.') + "." + frame.methodName
                        if (seen.add(key)) inclusive[key] = (inclusive[key] ?: 0) + 1
                    }
                    val own = stack.firstOrNull { it.className.startsWith("com.lagradost") }
                    val key = if (own == null) "(no app code)" else
                        own.className.substringAfterLast('.') + "." + own.methodName + ":" + own.lineNumber
                    firstOfApp[key] = (firstOfApp[key] ?: 0) + 1
                }
                sleep(3)
            }
        }

        fun finish(name: String) {
            running = false
            join()
            log("PROFILE $name | busy $busy of $total samples")
            fun top(map: Map<String, Int>, n: Int) = map.entries.sortedByDescending { it.value }.take(n)
            for ((key, count) in top(firstOfApp, 22)) log("PROFILE   own $count $key")
            for ((key, count) in top(inclusive.filterKeys { k -> BORING.none { k.startsWith(it) } }, 60)) {
                log("PROFILE   all $count $key")
            }
        }
    }

    companion object {
        const val TAG = "SIM"

        /** What the main thread does during [block], also before there is a window to measure */
        fun <T> sample(name: String, block: () -> T): T {
            val sampler = Sampler().apply { start() }
            try {
                return block()
            } finally {
                sampler.finish(name)
            }
        }

        fun log(text: String) {
            Log.i(TAG, text)
        }

        private val UI_PARTS = intArrayOf(
            FrameMetrics.INPUT_HANDLING_DURATION, FrameMetrics.ANIMATION_DURATION,
            FrameMetrics.LAYOUT_MEASURE_DURATION, FrameMetrics.DRAW_DURATION,
        )
        private val BORING = listOf(
            "Handler.", "Looper.", "ActivityThread.", "Method.", "RuntimeInit", "ZygoteInit.",
            "MessageQueue.",
        )
    }
}
