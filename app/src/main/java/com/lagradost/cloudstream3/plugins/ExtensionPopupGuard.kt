package com.lagradost.cloudstream3.plugins

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.annotation.RequiresApi

/**
 * Keeps extensions from opening things by themselves.
 *
 * Extensions are third-party code running inside this app. When one opens a browser window, the
 * Play Store or another app (ads, "sign in here", popups), that window covers what the user is
 * watching - and on a TV the only way back is the remote. The same goes for the dialogs some
 * extensions show by themselves ("support the project", channel links...).
 *
 * The activity asks here before it starts another app and when a dialog is made. Extension code
 * is recognized by its class loader on the call stack, so extensions still get the real activity.
 * They were given a wrapped context before: `context as AppCompatActivity`, which many extensions
 * do for their settings, then failed and the extension did not load at all, and Android itself
 * crashed on the replaced window manager as soon as a dialog was made with it.
 *
 * What the user opened stays allowed: anything out of a click, and for a while everything after
 * [userOpened]. The app's own screens (Cloudflare check, settings, player) are never touched.
 */
object ExtensionPopupGuard {
    private const val TAG = "ExtensionPopupGuard"

    /** Time to use the settings of an extension, which can open more dialogs or a web page */
    const val SETTINGS_ALLOWED_MS = 10 * 60 * 1000L

    /** "Open in another app" actions can load for a while before they launch it */
    const val ACTION_ALLOWED_MS = 2 * 60 * 1000L

    @Volatile
    private var allowedUntil = 0L

    /** Nothing to check until the first extension is loaded */
    @Volatile
    internal var hasExtensions = false

    fun allowFor(ms: Long) {
        allowedUntil = maxOf(allowedUntil, SystemClock.elapsedRealtime() + ms)
    }

    /** Opens something of an extension because the user asked for it */
    fun <T> userOpened(open: () -> T): T {
        allowFor(SETTINGS_ALLOWED_MS)
        return open()
    }

    /** true when [intent] leaves the app and an extension launches it by itself */
    fun blocksLaunch(context: Context, intent: Intent): Boolean {
        if (!hasExtensions || !leavesApp(intent, context.packageName)) return false
        val extension = callingExtension(Thread.currentThread().stackTrace) ?: return false
        Log.w(
            TAG,
            "Blocked a popup from '$extension': ${intent.action} ${intent.data ?: intent.component ?: ""}"
        )
        return true
    }

    private fun leavesApp(intent: Intent, ownPackage: String): Boolean {
        val target = intent.component?.packageName ?: intent.`package`
        if (target != null) return target != ownPackage
        // implicit intents: a web page, the market, a share sheet...
        return intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_SEND
    }

    /**
     * Call when the window manager of [activity] is asked for, which every dialog does while it
     * is made. If an extension makes the dialog by itself, its window is closed once it shows.
     */
    fun onWindowManagerRequested(activity: Activity) {
        if (!hasExtensions || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (Looper.myLooper() != Looper.getMainLooper()) return
        val stack = Thread.currentThread().stackTrace
        if (!makesWindow(stack)) return
        val extension = callingExtension(stack) ?: return

        val before = WindowInspector.getGlobalWindowViews().toSet()
        val handler = Handler(Looper.getMainLooper())
        // It is shown in the message that is running now, or in one that is already waiting
        handler.post {
            if (!closeNewWindow(activity, before, extension)) {
                handler.postDelayed({ closeNewWindow(activity, before, extension) }, 100)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun closeNewWindow(activity: Activity, before: Set<View>, extension: String): Boolean {
        val window = WindowInspector.getGlobalWindowViews().firstOrNull { it !in before } ?: return false
        Log.w(TAG, "Closed a popup window from '$extension'")
        try {
            // Like the user pressing back, so the extension sees a normally cancelled dialog
            window.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            window.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            Handler(Looper.getMainLooper()).post { hideIfOpen(activity, window) }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not close the window", t)
        }
        return true
    }

    /**
     * For a dialog that can not be cancelled. It is hidden and gives the remote back, but stays
     * attached: the extension crashes when it later closes a window that is gone.
     */
    private fun hideIfOpen(activity: Activity, window: View) {
        try {
            if (!window.isAttachedToWindow) return
            val params = window.layoutParams as? WindowManager.LayoutParams ?: return
            params.flags = (params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) and
                    WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
            window.visibility = View.GONE
            activity.windowManager.updateViewLayout(window, params)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not hide the window", t)
        }
    }

    /** Name of the extension that is running, null when there is none or the user started it */
    private fun callingExtension(stack: Array<StackTraceElement>): String? {
        if (SystemClock.elapsedRealtime() < allowedUntil || isFromUser(stack)) return null
        return PluginManager.findExtensionName(stack)
    }

    /** A dialog or popup is being made, and not only the size of the screen looked up */
    internal fun makesWindow(stack: Array<StackTraceElement>): Boolean = stack.any {
        it.className == "android.app.Dialog" || it.className == "android.widget.PopupWindow"
    }

    /** Runs because of a click: on a view, a list item, or a button of a dialog */
    internal fun isFromUser(stack: Array<StackTraceElement>): Boolean = stack.any {
        it.className.startsWith("android.") && it.methodName in CLICK_METHODS ||
                it.className.contains(".AlertController")
    }

    private val CLICK_METHODS =
        setOf("performClick", "performLongClick", "performItemClick", "performContextClick")
}
