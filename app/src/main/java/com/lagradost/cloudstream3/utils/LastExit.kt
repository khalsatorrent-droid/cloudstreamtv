package com.lagradost.cloudstream3.utils

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import java.util.Date

/**
 * Writes to the log why the app closed the last time. When the system runs out of memory, or a
 * decoder crashes in native code, the app is gone without any exception of its own.
 */
object LastExit {
    private const val TAG = "LastExit"
    private const val SEEN_KEY = "last_exit_seen"

    fun log(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val manager = context.getSystemService(ActivityManager::class.java) ?: return
            val preferences = PreferenceManager.getDefaultSharedPreferences(context)
            val seen = preferences.getLong(SEEN_KEY, 0L)
            val exits = manager.getHistoricalProcessExitReasons(null, 0, 5)
                .filter { it.timestamp > seen }
            if (exits.isEmpty()) return
            for (exit in exits) {
                val name = problem(exit.reason) ?: continue
                Log.w(
                    TAG,
                    "${Date(exit.timestamp)}: $name, ${exit.pss / 1024} MB in use. ${exit.description.orEmpty()}"
                )
            }
            preferences.edit { putLong(SEEN_KEY, exits.maxOf { it.timestamp }) }
        } catch (t: Throwable) {
            Log.e(TAG, "Could not read why the app closed", t)
        }
    }

    /** Null for the normal ways to close an app */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun problem(reason: Int): String? = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Closed by the system, out of memory"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Crashed in native code"
        ApplicationExitInfo.REASON_CRASH -> "Crashed"
        ApplicationExitInfo.REASON_ANR -> "Did not respond"
        ApplicationExitInfo.REASON_SIGNALED -> "Killed by a signal, often out of memory"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Closed by the system, too much in use"
        else -> null
    }
}