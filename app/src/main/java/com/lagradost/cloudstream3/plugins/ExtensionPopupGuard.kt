package com.lagradost.cloudstream3.plugins

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.util.Log

/**
 * The context an extension is loaded with.
 *
 * Extensions are third-party code running inside this app. When one opens a browser window, the
 * Play Store or another app (ads, "sign in here", popups), that window covers what the user is
 * watching - and on a TV the only way back is the remote. Launches that leave this app are
 * dropped and written to the log; the app's own screens (Cloudflare check, settings, player)
 * still open normally.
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
}
