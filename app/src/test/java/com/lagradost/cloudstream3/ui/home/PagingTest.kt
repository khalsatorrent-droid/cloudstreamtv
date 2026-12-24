package com.lagradost.cloudstream3.ui.home

import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.ui.search.ExpandableSearchList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PagingTest {
    private class Item(override val url: String) : SearchResponse {
        override val name = url
        override val apiName = "Test"
        override var type: TvType? = TvType.Movie
        override var posterUrl: String? = null
        override var posterHeaders: Map<String, String>? = null
        override var id: Int? = null
        override var quality: com.lagradost.cloudstream3.SearchQuality? = null
        override var score: com.lagradost.cloudstream3.Score? = null
    }

    private fun items(range: IntRange) = range.map { Item("https://example.com/$it") }

    private fun row(range: IntRange) =
        HomeViewModel.ExpandableHomepageList(HomePageList("Row", items(range)), 1, true)

    @Test
    fun home_page_adds_only_new_items() {
        val before = row(1..10)
        val page = items(8..15)
        val after = before.withPage(page, page, 2, true)
        assertEquals((1..15).map { "https://example.com/$it" }, after.list.list.map { it.url })
        assertEquals(2, after.currentPage)
        assertTrue(after.hasNext)
        // The row on screen is not changed behind the adapter
        assertNotSame(before.list, after.list)
        assertEquals(10, before.list.list.size)
    }

    @Test
    fun home_row_ends_when_a_page_brings_nothing_new() {
        val page = items(1..10)
        assertFalse(row(1..10).withPage(page, page, 2, true).hasNext)
        // All of the page hidden by the quality filter: there may still be more after it
        assertTrue(row(1..10).withPage(items(11..20), emptyList(), 2, true).hasNext)
        assertFalse(row(1..10).withPage(items(11..20), items(11..20), 2, false).hasNext)
    }

    @Test
    fun search_ends_when_a_page_brings_nothing_new() {
        val results = ExpandableSearchList(items(1..10), 1, true)
        assertFalse(results.withPage(items(1..10), 2, true).hasNext)
        val more = results.withPage(items(9..12), 2, true)
        assertTrue(more.hasNext)
        assertEquals(12, more.list.size)
        assertEquals(10, results.list.size)
    }
}
