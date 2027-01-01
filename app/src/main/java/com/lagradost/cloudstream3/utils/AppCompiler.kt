package com.lagradost.cloudstream3.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.profileinstaller.ProfileInstaller
import com.lagradost.cloudstream3.BuildConfig
import kotlin.concurrent.thread

/**
 * Has Android compile the app once after every install or update.
 *
 * An app that does not come from a store is not compiled when it is installed. Android does it
 * in a daily job that only runs on an idle device, and until then the first use of every screen
 * is slower. This asks for the same compilation (the code in baseline-prof.txt) as soon as the
 * user leaves the app. Android can refuse, then its own job still does it.
 */
object AppCompiler {
    private const val TAG = "AppCompiler"
    private const val INSTALL_KEY = "app_compiled_install"
    private const val TRIES_LEFT_KEY = "app_compile_tries_left"
    private const val MAX_TRIES = 3

    /** Not for somebody who comes right back: compiling keeps the CPU of a stick busy */
    private const val DELAY_MS = 5_000L

    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var running = false

    fun compileSoon(context: Context) {
        if (BuildConfig.DEBUG) return
        val appContext = context.applicationContext
        cancel()
        handler.postDelayed({ compile(appContext) }, DELAY_MS)
    }

    fun cancel() = handler.removeCallbacksAndMessages(null)

    private fun compile(context: Context) {
        if (running) return
        running = true
        thread(name = TAG, priority = Thread.MIN_PRIORITY) {
            try {
                compileOnce(context)
            } catch (t: Throwable) {
                Log.w(TAG, "Could not compile the app", t)
            } finally {
                running = false
            }
        }
    }

    private fun compileOnce(context: Context) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val install = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val sameInstall = preferences.getLong(INSTALL_KEY, 0L) == install
        val triesLeft = if (sameInstall) preferences.getInt(TRIES_LEFT_KEY, 0) else MAX_TRIES
        if (triesLeft <= 0) return
        preferences.edit(commit = true) {
            putLong(INSTALL_KEY, install)
            putInt(TRIES_LEFT_KEY, triesLeft - 1)
        }

        // The list of code to compile. Otherwise written some seconds after the first start
        ProfileInstaller.writeProfile(context)

        val started = System.currentTimeMillis()
        // -f: after the install it is marked as compiled, but without the list nothing was
        val process = ProcessBuilder(
            "/system/bin/cmd", "package", "compile", "-m", "speed-profile", "-f", context.packageName
        ).redirectErrorStream(true).start()
        val answer = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val code = process.waitFor()
        Log.i(TAG, "Compiled in ${System.currentTimeMillis() - started} ms, exit $code: $answer")
        if (code == 0 && answer.contains("Success")) {
            preferences.edit { putInt(TRIES_LEFT_KEY, 0) }
        }
    }
}