package com.lagradost.cloudstream3.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionGuardTest {
    private fun stack(vararg frames: Pair<String, String>) =
        frames.map { (c, m) -> StackTraceElement(c, m, "File.kt", 1) }.toTypedArray()

    @Test
    fun clicks_count_as_the_user() {
        assertTrue(
            ExtensionPopupGuard.isFromUser(
                stack("com.example.Ext\$load\$1" to "onClick", "android.view.View" to "performClick")
            )
        )
        // Buttons of a dialog answer through a message, without performClick
        assertTrue(
            ExtensionPopupGuard.isFromUser(
                stack(
                    "com.example.Ext\$load\$2" to "onClick",
                    "androidx.appcompat.app.AlertController\$ButtonHandler" to "handleMessage"
                )
            )
        )
        assertFalse(
            ExtensionPopupGuard.isFromUser(
                stack("com.example.Ext" to "load", "com.lagradost.cloudstream3.plugins.PluginManager" to "loadPlugin")
            )
        )
        // An extension can not call its own method performClick to get around it
        assertFalse(ExtensionPopupGuard.isFromUser(stack("com.example.Ext" to "performClick")))
    }

    @Test
    fun only_dialogs_and_popups_make_windows() {
        assertTrue(ExtensionPopupGuard.makesWindow(stack("android.app.Dialog" to "<init>")))
        assertTrue(ExtensionPopupGuard.makesWindow(stack("android.widget.PopupWindow" to "<init>")))
        // Only looks up the size of the screen
        assertFalse(ExtensionPopupGuard.makesWindow(stack("com.example.Ext" to "load")))
    }

    @Test
    fun repository_links_are_unwrapped() {
        val repo = "https://raw.githubusercontent.com/a/b/repo.json"
        assertEquals(repo, RepositoryManager.unwrapRepoLink(repo))
        assertEquals(repo, RepositoryManager.unwrapRepoLink("https://cs.repo/?$repo"))
        assertEquals(repo, RepositoryManager.unwrapRepoLink("cloudstreamrepo://$repo"))
        assertEquals(repo, RepositoryManager.unwrapRepoLink("cloudstreamrepo://" + repo.removePrefix("https://")))
        assertEquals("short", RepositoryManager.unwrapRepoLink("short"))
    }
}
