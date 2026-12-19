package com.lagradost.cloudstream3.plugins

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import java.util.Collections
import java.util.WeakHashMap

/**
 * The context an extension is loaded with.
 *
 * Extensions are third-party code running inside this app. When one opens a browser window, the
 * Play Store or another app (ads, "sign in here", popups), that window covers what the user is
 * watching - and on a TV the only way back is the remote. The same goes for the dialogs some
 * extensions show by themselves ("support the project", channel links...): they are drawn as
 * windows through this context.
 *
 * Launches that leave this app are dropped, and so are windows the extension adds through this
 * context. Everything is written to the log. The app's own screens (Cloudflare check, settings,
 * player) do not go through this context and still open normally.
 */
class ExtensionPopupGuard private constructor(
    base: Context,
    private val extension: String,
) : ContextWrapper(base) {
    companion object {
        private const val TAG = "ExtensionPopupGuard"

        fun wrap(base: Context, extension: String): Context = ExtensionPopupGuard(base, extension)
    }

    override fun startActivity(intent: Intent) {
        if (!blocked(intent)) super.startActivity(intent)
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        if (!blocked(intent)) super.startActivity(intent, options)
    }

    override fun getSystemService(name: String): Any? {
        val service = super.getSystemService(name)
        if (name == Context.WINDOW_SERVICE && service is WindowManager) {
            return GuardedWindowManager(service, extension)
        }
        return service
    }

    /** true when the launch was blocked. */
    private fun blocked(intent: Intent): Boolean {
        val component = intent.component
        val leavesApp = when {
            component != null -> component.packageName != packageName
            // implicit intents: a web page, the market, a share sheet...
            intent.action == Intent.ACTION_VIEW -> true
            intent.action == Intent.ACTION_SEND -> true
            else -> false
        }
        if (!leavesApp) return false
        Log.w(TAG, "Blocked a popup from '$extension': ${intent.action} ${intent.data ?: component ?: ""}")
        return true
    }

    /** A WindowManager that refuses new windows (dialogs, overlays) but lets the extension remove them cleanly. */
    private class GuardedWindowManager(
        private val base: WindowManager,
        private val extension: String,
    ) : WindowManager {
        private val blockedViews: MutableSet<View> =
            Collections.newSetFromMap(WeakHashMap<View, Boolean>())

        @Suppress("DEPRECATION")
        override fun getDefaultDisplay(): Display = base.defaultDisplay

        override fun addView(view: View?, params: ViewGroup.LayoutParams?) {
            if (view != null) blockedViews.add(view)
            Log.w(TAG, "Blocked a popup window from '$extension'")
        }

        override fun updateViewLayout(view: View?, params: ViewGroup.LayoutParams?) {
            if (view != null && blockedViews.contains(view)) return
            base.updateViewLayout(view, params)
        }

        override fun removeView(view: View?) {
            if (view != null && blockedViews.remove(view)) return
            runCatching { base.removeView(view) }
        }

        override fun removeViewImmediate(view: View?) {
            if (view != null && blockedViews.remove(view)) return
            runCatching { base.removeViewImmediate(view) }
        }
    }
}
