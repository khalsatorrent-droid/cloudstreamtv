package com.lagradost.cloudstream3.simulation

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.fragment.NavHostFragment
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.simulation.SmoothnessMeter.Companion.log
import com.lagradost.cloudstream3.ui.home.HomeViewModel
import com.lagradost.cloudstream3.ui.player.CSPlayerEvent
import com.lagradost.cloudstream3.ui.player.GeneratorPlayer
import com.lagradost.cloudstream3.ui.player.PlayerEventSource
import com.lagradost.cloudstream3.ui.search.SearchFragment
import com.lagradost.cloudstream3.ui.settings.Globals
import com.lagradost.cloudstream3.ui.setup.HAS_DONE_SETUP_KEY
import com.lagradost.cloudstream3.utils.DataStoreHelper
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.ByteArrayOutputStream

/**
 * Uses the app like somebody with a remote does, on the TV layout, and measures how smooth it is.
 * See .github/workflows/tv-simulation.yml, which slows the emulator down to about the speed of a
 * Fire TV stick. The results are in the log with the tag "SIM".
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class TvSimulationTest {
    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val profile = InstrumentationRegistry.getArguments().getString("profile") == "true"

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun waitFor(what: String, timeoutMs: Long = 60_000, condition: () -> Boolean): Long {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < timeoutMs) {
            if (onMain { runCatching(condition).getOrDefault(false) }) return SystemClock.elapsedRealtime() - start
            SystemClock.sleep(30)
        }
        throw AssertionError("Waited ${timeoutMs / 1000} s for: $what")
    }

    private fun press(code: Int, times: Int = 1, everyMs: Long = 150) = repeat(times) {
        val start = SystemClock.elapsedRealtime()
        instrumentation.sendKeyDownUpSync(code)
        SystemClock.sleep((everyMs - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(5))
    }

    private val activity: Activity? get() = CommonActivity.activity as? MainActivity
    private val navHost
        get() = (activity as MainActivity).supportFragmentManager
            .findFragmentById(R.id.nav_host_fragment) as NavHostFragment

    private fun <T : View> find(id: Int): T? = activity?.findViewById(id)

    /** The screen as text in the log, the only thing that can be read from outside while testing */
    private fun picture(name: String) {
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: return
        val small = Bitmap.createScaledBitmap(shot, 640, 640 * shot.height / shot.width, true)
        val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 55, it) }.toByteArray()
        Base64.encodeToString(bytes, Base64.NO_WRAP).chunked(3000).forEachIndexed { i, part ->
            log("PICTURE ${name.replace(' ', '_')} $i $part")
        }
    }

    private val failures = ArrayList<String>()

    /** One failure should not hide what comes after it */
    private fun step(name: String, block: () -> Unit) {
        try {
            block()
            if (!profile) picture(name)
        } catch (t: Throwable) {
            failures.add("$name: $t")
            log("FAILED $name: $t")
            t.stackTrace.filter { it.className.contains("TvSimulationTest") }.take(4).forEach { log("FAILED   at $it") }
            log("FAILED   focus ${onMain { activity?.currentFocus }}")
            picture("failed $name")
            runCatching {
                onMain { navHost.navController.popBackStack(R.id.navigation_home, false) }
                SystemClock.sleep(2000)
            }
        }
    }

    /** A fixed amount of work, to compare the speed of the machine with a real stick */
    private fun cpuScore(): Long {
        fun work(): Int {
            var x = 1
            for (i in 0 until 20_000_000) x = x * 31 + (x ushr 3) + i
            return x
        }
        work()
        val start = SystemClock.elapsedRealtimeNanos()
        val result = work()
        return (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000 + (result and 0)
    }

    /** Logs what the main thread does whenever it does not answer for a second, the app hangs then */
    private fun watchForHangs() = Thread({
        val main = android.os.Looper.getMainLooper()
        val handler = android.os.Handler(main)
        while (!Thread.currentThread().isInterrupted) {
            val answered = java.util.concurrent.CountDownLatch(1)
            val start = SystemClock.elapsedRealtime()
            handler.postAtFrontOfQueue { answered.countDown() }
            try {
                while (!answered.await(1, java.util.concurrent.TimeUnit.SECONDS)) {
                    val stack = main.thread.stackTrace.take(28).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                    log("HANG ${SystemClock.elapsedRealtime() - start} ms | $stack")
                    Thread.getAllStackTraces().filter { it.key.name.startsWith("ExoPlayer:Playback") }.forEach { (thread, frames) ->
                        log("HANG   ${thread.name} ${thread.state} | " + frames.take(22).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" })
                    }
                }
                Thread.sleep(200)
            } catch (_: InterruptedException) {
                return@Thread
            }
        }
    }, "HangWatch").apply {
        isDaemon = true
        start()
    }

    @Test
    fun use_the_app_with_a_remote() {
        watchForHangs()
        val context = instrumentation.targetContext
        val video = instrumentation.context.assets.open("sim.mp4").use { it.readBytes() }
        val server = SimServer(video)

        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putInt(context.getString(R.string.app_layout_key), 1)
            .putBoolean(context.getString(R.string.auto_update_key), false)
            .putBoolean(context.getString(R.string.auto_update_plugins_key), false)
            .commit()
        // -e video http://10.0.2.2:8099/uhd.mkv -e buffer 1000: a heavy video with a buffer size in
        // MB as picked in the settings
        SimProvider.videoUrl = InstrumentationRegistry.getArguments().getString("video")
        InstrumentationRegistry.getArguments().getString("buffer")?.toIntOrNull()?.let {
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putInt(context.getString(R.string.video_buffer_size_key), it).commit()
        }
        val pipSetting = InstrumentationRegistry.getArguments().getString("pip") != "false"
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(context.getString(R.string.pip_enabled_key), pipSetting).commit()
        setKey(HAS_DONE_SETUP_KEY, true)
        setKey(context.getString(R.string.jsdelivr_proxy_key), false)
        val providers = listOf("Simulation", "Second", "Third", "Fourth").map { SimProvider(server.url, it) }
        for (provider in providers) {
            APIHolder.allProviders.add(provider)
            APIHolder.addPluginMapping(provider)
        }
        DataStoreHelper.currentHomePage = "Simulation"

        log("CPU ${cpuScore()} ms for the fixed work (profile=$profile)")

        val start = SystemClock.elapsedRealtime()
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        fun waitForWindow() = waitFor("the app to open") { activity != null && activity!!.hasWindowFocus() }
        if (profile) SmoothnessMeter.sample("start") { waitForWindow() } else waitForWindow()
        log("RESULT start | window after ${SystemClock.elapsedRealtime() - start} ms")
        val home = R.id.navigation_home
        // Without any extension file the app opens the screen to add some
        SystemClock.sleep(500)
        onMain {
            val nav = navHost.navController
            if (nav.currentDestination?.id != home && !nav.popBackStack(home, false)) nav.navigate(home)
        }
        step("home rows") {
            try {
                waitFor("the home rows", 40_000) {
                    // The first item is the big preview, which can fill the screen by itself
                    find<RecyclerView>(R.id.home_master_recycler)?.let {
                        it.childCount > 0 && (it.adapter?.itemCount ?: 0) >= 3
                    } == true
                }
            } catch (t: Throwable) {
                val rows = find<RecyclerView>(R.id.home_master_recycler)
                log("STATE page ${DataStoreHelper.currentHomePage} | all ${APIHolder.allProviders.map { it.name }} | apis ${APIHolder.apis.map { it.name }}")
                log("STATE setup ${getKey<Boolean>(HAS_DONE_SETUP_KEY)} | layout tv ${Globals.isLayout(Globals.TV)} | loaded ${PluginManager.loadedOnlinePlugins} safe ${PluginManager.isSafeMode()}")
                log("STATE recycler $rows children ${rows?.childCount} items ${rows?.adapter?.itemCount}")
                onMain {
                    log("STATE destination ${navHost.navController.currentDestination} fragments ${navHost.childFragmentManager.fragments}")
                    val model = ViewModelProvider(activity as MainActivity)[HomeViewModel::class.java]
                    log("STATE model ${model.apiName.value} | ${model.page.value.toString().take(600)}")
                }
                throw t
            }
        }
        log("RESULT start | rows after ${SystemClock.elapsedRealtime() - start} ms")
        val meter = SmoothnessMeter(activity!!, profile)
        log("RESULT start | main ${onMain { SystemClock.currentThreadTimeMillis() }} ms of work, app ${android.os.Process.getElapsedCpuTime()} ms")
        meter.memory("start")
        meter.measure("home settles") { SystemClock.sleep(5000) }

        /** How long the posters on the screen take to be there after the last button press */
        fun posters(name: String) {
            val start = SystemClock.uptimeMillis()
            var first = -1
            var empty: Int
            do {
                empty = onMain {
                    fun count(view: View): Int = when {
                        !view.isShown || !view.getGlobalVisibleRect(Rect()) -> 0
                        view is ImageView -> if (view.id == R.id.imageView && view.drawable == null) 1 else 0
                        view is ViewGroup -> (0 until view.childCount).sumOf { count(view.getChildAt(it)) }
                        else -> 0
                    }
                    count(navHost.requireView())
                }
                if (first < 0) first = empty
                if (empty > 0) SystemClock.sleep(50)
            } while (empty > 0 && SystemClock.uptimeMillis() - start < 15_000)
            log("RESULT posters $name | $first empty at first, $empty in the end, after ${SystemClock.uptimeMillis() - start} ms")
        }

        // ---- Home
        fun destination() = navHost.navController.currentDestination?.id
        picture("home")
        step("home") {
            meter.measure("home down") { press(KeyEvent.KEYCODE_DPAD_DOWN, 24, 170) }
            posters("down")
            meter.measure("home right") { press(KeyEvent.KEYCODE_DPAD_RIGHT, 45, 90) }
            meter.measure("home left") { press(KeyEvent.KEYCODE_DPAD_LEFT, 20, 90) }
            meter.measure("home up") { press(KeyEvent.KEYCODE_DPAD_UP, 18, 120) }
            posters("up")
            meter.measure("home down again") { press(KeyEvent.KEYCODE_DPAD_DOWN, 16, 120) }
            posters("down again")
        }

        meter.memory("home")

        // ---- Details
        // The first tile of a row is "See all"
        press(KeyEvent.KEYCODE_DPAD_RIGHT, 1, 500)
        /** The title of the poster that the remote is on */
        fun chosen() = onMain { activity?.currentFocus?.findViewById<TextView>(R.id.imageText)?.text?.toString() }
        for (round in 0 until 3) step("details ${round + 1}") {
            val before = chosen()
            meter.measure("open details ${round + 1}") {
                press(KeyEvent.KEYCODE_DPAD_CENTER)
                waitFor("the details page") {
                    destination() != home && find<RecyclerView>(R.id.result_episodes)?.adapter?.itemCount ?: 0 > 5
                }
                SystemClock.sleep(1500)
            }
            if (!profile) picture("details open")
            if (round == 0) {
                meter.measure("details keys") {
                    press(KeyEvent.KEYCODE_DPAD_DOWN, 4, 250)
                    press(KeyEvent.KEYCODE_DPAD_RIGHT, 4, 200)
                    press(KeyEvent.KEYCODE_DPAD_UP, 4, 250)
                }
            }
            meter.measure("back home ${round + 1}") {
                // The episode list closes first
                repeat(4) {
                    if (onMain { destination() } != home) press(KeyEvent.KEYCODE_BACK, 1, 700)
                }
                waitFor("home") { destination() == home }
                SystemClock.sleep(700)
            }
            log("RESULT focus ${round + 1} | before $before, after ${chosen()}")
            press(KeyEvent.KEYCODE_DPAD_RIGHT, 1, 300)
        }

        meter.memory("details")

        // ---- Search in all extensions
        step("search") {
            meter.measure("search") {
                onMain {
                    navHost.navController.navigate(
                        R.id.navigation_search,
                        Bundle().apply { putString(SearchFragment.SEARCH_QUERY, "film") })
                }
                SystemClock.sleep(3500)
            }
            meter.measure("search keys") {
                // The keyboard of the emulator takes the arrows while the text has the focus
                onMain { find<RecyclerView>(R.id.search_master_recycler)?.requestFocus() }
                press(KeyEvent.KEYCODE_DPAD_DOWN, 8, 200)
                press(KeyEvent.KEYCODE_DPAD_RIGHT, 30, 90)
            }
        }
        meter.memory("search")
        onMain { navHost.navController.navigate(R.id.navigation_home) }
        SystemClock.sleep(1500)

        // ---- Player
        step("player") {
            val card = SimProvider(server.url).let { "${providers[0].mainUrl}/title/7" }
            onMain {
                (activity as MainActivity).loadResultForTest(card)
            }
            waitFor("the details page") {
                (find<RecyclerView>(R.id.result_episodes)?.adapter?.itemCount ?: 0) > 5
            }
            SystemClock.sleep(1500)
            fun player() = navHost.childFragmentManager.fragments.firstNotNullOfOrNull { it as? GeneratorPlayer }?.player
            meter.measure("open player") {
                press(KeyEvent.KEYCODE_DPAD_CENTER)
                val took = waitFor("the video to play") { (player()?.getPosition() ?: 0) > 500 }
                log("RESULT player | playing after $took ms")
            }
            meter.measure("playing") { SystemClock.sleep(5000) }
            if (SimProvider.videoUrl != null) repeat(3) {
                SystemClock.sleep(8000)
                meter.memory("heavy video ${it + 1}")
                log("RESULT heavy video | position ${onMain { player()?.getPosition() }}")
            }
            meter.measure("player controls") {
                press(KeyEvent.KEYCODE_DPAD_CENTER, 1, 600)
                press(KeyEvent.KEYCODE_DPAD_RIGHT, 5, 200)
                press(KeyEvent.KEYCODE_DPAD_DOWN, 1, 300)
                press(KeyEvent.KEYCODE_DPAD_RIGHT, 5, 200)
            }
            val position = onMain { player()?.getPosition() }
            assertNotNull(position)
            assertTrue(position!! > 500)
            log("RESULT player | position $position, server requests ${server.requests.get()}, sent ${server.bytesSent.get() / 1024} KB")

            if (!profile) picture("playing")
            meter.memory("player")

            // Behind the home screen the video must not keep its memory and decoder
            val left = onMain { player()?.getPosition() }!!
            instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            SystemClock.sleep(2000)
            val pip = onMain { activity?.isInPictureInPictureMode == true }
            log("RESULT home | picture in picture $pip, setting $pipSetting")
            if (pip) {
                // Still plays in the small window, as chosen in the settings
                assertTrue("Picture in picture although it is off", pipSetting)
                assertTrue("The small window has no player", onMain { player()?.isActive() == true })
            } else {
                // Android itself waits up to 10 s for the home screen to settle before it stops the app
                waitFor("the player to be freed behind the home screen", 20_000) { player()?.isActive() == false }
            }
            SystemClock.sleep(3000)
            meter.memory("behind home")
            context.startActivity(
                context.packageManager.getLeanbackLaunchIntentForPackage(context.packageName)!!
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            waitFor("the video to be back") { player()?.isActive() == true && activity!!.hasWindowFocus() }
            onMain { player()?.handleEvent(CSPlayerEvent.Play, PlayerEventSource.UI) }
            waitFor("the video to go on where it was") { (player()?.getPosition() ?: 0) > left + 500 }
            val back = onMain { player()?.getPosition() }!!
            log("RESULT home and back | left at $left, on at $back")
            assertTrue("Went on at $back instead of $left", back - left < 15_000)

            fun leave() {
                repeat(6) {
                    if (onMain { player() } != null) press(KeyEvent.KEYCODE_BACK, 1, 700)
                }
            }
            meter.measure("leave player") { leave() }
            assertTrue("The player is still open", onMain { player() } == null)

            // Opening videos one after the other must neither hang nor pile up memory
            if (!profile) repeat(8) { round ->
                SystemClock.sleep(800)
                press(KeyEvent.KEYCODE_DPAD_CENTER)
                val from = waitFor("the player to open again") { player()?.isActive() == true }
                val at = onMain { player()?.getPosition() ?: 0 }
                val took = from + waitFor("video ${round + 2} to play") { (player()?.getPosition() ?: 0) > at + 500 }
                log("RESULT reopen ${round + 1} | playing after $took ms")
                leave()
                assertTrue("The player is still open", onMain { player() } == null)
                meter.memory("reopen ${round + 1}")
            }
        }
        SystemClock.sleep(2000)
        meter.memory("end")
        log("DONE")
        server.close()
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** -e hls http://10.0.2.2:8097/a/index.m3u8,http://...: plays each kind of stream, from S02E06 on */
    @Test
    fun play_hls_streams() {
        val streams = InstrumentationRegistry.getArguments().getString("hls")?.split(",")
        org.junit.Assume.assumeTrue("No streams given", streams != null)
        val context = instrumentation.targetContext
        val server = SimServer(ByteArray(0))
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putInt(context.getString(R.string.app_layout_key), 1)
            .putBoolean(context.getString(R.string.auto_update_key), false)
            .putBoolean(context.getString(R.string.auto_update_plugins_key), false)
            .commit()
        setKey(HAS_DONE_SETUP_KEY, true)
        val provider = SimProvider(server.url)
        APIHolder.allProviders.add(provider)
        APIHolder.addPluginMapping(provider)
        DataStoreHelper.currentHomePage = provider.name
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        waitFor("the app to open") { activity != null && activity!!.hasWindowFocus() }
        SystemClock.sleep(3000)
        fun player() = navHost.childFragmentManager.fragments.firstNotNullOfOrNull { it as? GeneratorPlayer }?.player
        fun leave() = repeat(6) { if (onMain { player() } != null) press(KeyEvent.KEYCODE_BACK, 1, 700) }
        for ((n, url) in streams!!.withIndex()) {
            val kind = url.substringBeforeLast('/').substringAfterLast('/')
            log("HLS $kind")
            step("hls $kind") {
                SimProvider.videoUrl = url
                onMain { (activity as MainActivity).loadResultForTest("${provider.mainUrl}/title/${100 + n}") }
                waitFor("the details page") { (find<RecyclerView>(R.id.result_episodes)?.adapter?.itemCount ?: 0) > 5 }
                SystemClock.sleep(1500)
                // The second season, sixth episode
                val model = onMain {
                    ViewModelProvider(navHost.childFragmentManager.primaryNavigationFragment!!)[
                        com.lagradost.cloudstream3.ui.result.ResultViewModel2::class.java]
                }
                onMain { model.changeSeason(2) }
                fun episode() = (model.episodes.value as? com.lagradost.cloudstream3.mvvm.Resource.Success)
                    ?.value?.firstOrNull { it.season == 2 && it.episode == 6 }
                waitFor("S02E06 in the list") { episode() != null }
                for (round in 1..2) {
                    onMain {
                        model.handleAction(
                            com.lagradost.cloudstream3.ui.result.EpisodeClickEvent(
                                com.lagradost.cloudstream3.ui.result.ACTION_PLAY_EPISODE_IN_PLAYER, episode()!!
                            )
                        )
                    }
                    waitFor("the player", 15_000) { player() != null }
                    // A resumed position is there before anything plays: look at the progress after the tracks
                    fun tracks() = player()?.getVideoTracks()
                    val took = waitFor("$kind to have tracks", 30_000) { !tracks()?.allVideoTracks.isNullOrEmpty() }
                    fun plays(what: String) {
                        val from = onMain { player()?.getPosition() ?: 0 }
                        waitFor("$kind to $what", 30_000) {
                            player()?.getIsPlaying() == true && (player()?.getPosition() ?: 0) > from + 1500
                        }
                    }
                    plays("play")
                    onMain { player()?.seekTo(20_000L * round, PlayerEventSource.UI) }
                    SystemClock.sleep(500)
                    plays("play after seeking")
                    val tracks = onMain { tracks() }
                    log("RESULT hls $kind | round $round plays after $took ms, video ${tracks?.allVideoTracks?.size} audio ${tracks?.allAudioTracks?.size} text ${tracks?.allTextTracks?.size}")
                    leave()
                }
            }
            leave()
        }
        log("DONE")
        server.close()
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun MainActivity.loadResultForTest(url: String) {
        com.lagradost.cloudstream3.utils.AppContextUtils.run {
            loadResult(url, "Simulation", "Film with a name 7")
        }
    }
}
