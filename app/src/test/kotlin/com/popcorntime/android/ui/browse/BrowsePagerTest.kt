package com.popcorntime.android.ui.browse

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Titles are plain strings here; "x..." ones are the ones the filter hides. */
class BrowsePagerTest {

    private val requestedPages = mutableListOf<Int>()

    // Unconfined: loads run to completion inside the call unless a page is held back.
    private val pager = BrowsePager<String>(CoroutineScope(Dispatchers.Unconfined), keyOf = { it })
    private val state get() = pager.state.value

    private fun serve(vararg pages: List<String>) {
        pager.reset { page ->
            requestedPages += page
            val items = pages.getOrElse(page - 1) { emptyList() }
            Result.success(BrowsePage(items, items.size))
        }
    }

    private fun hideX() = pager.setVisibility { !it.startsWith("x") }
    private fun showAll() = pager.setVisibility { true }

    @Test
    fun `nothing is requested before the settings are known`() {
        serve(listOf("a"))
        assertEquals(emptyList<Int>(), requestedPages)
        assertTrue(state.isLoading)

        showAll()
        assertEquals(listOf("a"), state.items)
        assertFalse(state.isBusy)
    }

    @Test
    fun `settings arriving before the first query do not break it`() {
        showAll()
        assertTrue(state.isLoading)
        serve(listOf("a"))
        assertEquals(listOf("a"), state.items)
    }

    @Test
    fun `pages are appended until the server returns an empty one`() {
        showAll()
        serve(listOf("a"), listOf("b"))
        pager.loadMore()
        assertEquals(listOf("a", "b"), state.items)
        assertTrue(state.hasMore)

        pager.loadMore()
        assertFalse(state.hasMore)
        assertFalse(state.isPaused)

        pager.loadMore()
        assertEquals(listOf(1, 2, 3), requestedPages)
    }

    @Test
    fun `a fully filtered page is not the end of the catalogue`() {
        hideX()
        serve(listOf("x1"), listOf("x2"), listOf("a"))
        assertEquals(listOf("a"), state.items)
        assertEquals(listOf(1, 2, 3), requestedPages)
        assertTrue(state.hasMore)
    }

    @Test
    fun `has more follows the raw count even when a page arrives already filtered`() {
        showAll()
        pager.reset { page ->
            Result.success(BrowsePage(if (page == 1) emptyList() else listOf("a"), rawCount = 50))
        }
        assertEquals(listOf("a"), state.items)
        assertTrue(state.hasMore)
    }

    @Test
    fun `a filtered page while scrolling is skipped too`() {
        hideX()
        serve(listOf("a"), listOf("x1"), listOf("b"))
        pager.loadMore()
        assertEquals(listOf("a", "b"), state.items)
    }

    @Test
    fun `a long run without matches pauses until the user asks`() {
        hideX()
        val pages = List(7) { listOf("x$it") } + listOf(listOf("a"))
        serve(*pages.toTypedArray())
        assertEquals(BrowsePager.MAX_AUTO_FETCH_PAGES, requestedPages.size)
        assertTrue(state.isPaused)
        assertTrue(state.hasMore)

        pager.loadMore()
        assertEquals(BrowsePager.MAX_AUTO_FETCH_PAGES, requestedPages.size)

        pager.resume()
        assertEquals(listOf("a"), state.items)
        assertFalse(state.isPaused)
    }

    @Test
    fun `changing the filter keeps loaded titles and makes no request`() {
        showAll()
        serve(listOf("a", "x1", "b"))
        hideX()
        assertEquals(listOf("a", "b"), state.items)
        showAll()
        assertEquals(listOf("a", "x1", "b"), state.items)
        assertEquals(listOf(1), requestedPages)
    }

    @Test
    fun `a filter that empties the list loads further`() {
        showAll()
        serve(listOf("x1"), listOf("a"))
        hideX()
        assertEquals(listOf("a"), state.items)
    }

    @Test
    fun `a reset replaces a load in progress and its late answer is dropped`() {
        showAll()
        val slow = CompletableDeferred<Unit>()
        pager.reset {
            // Ignores cancellation, like a source that swallows it.
            withContext(NonCancellable) { slow.await() }
            Result.success(BrowsePage(listOf("old"), 1))
        }
        serve(listOf("new"))
        assertEquals(listOf("new"), state.items)

        slow.complete(Unit)
        assertEquals(listOf("new"), state.items)
        assertFalse(state.isBusy)
    }

    @Test
    fun `titles repeated across pages are kept once`() {
        showAll()
        serve(listOf("a", "b", "a"), listOf("b", "c"))
        pager.loadMore()
        assertEquals(listOf("a", "b", "c"), state.items)
    }

    @Test
    fun `a failed page keeps loaded titles and is retried on request only`() {
        showAll()
        var isOnline = true
        pager.reset { page ->
            requestedPages += page
            if (isOnline) Result.success(BrowsePage(listOf("p$page"), 1)) else Result.failure(IOException("down"))
        }
        isOnline = false
        pager.loadMore()
        assertEquals(listOf("p1"), state.items)
        assertNotNull(state.error)

        pager.loadMore()
        hideX()
        assertEquals(listOf(1, 2), requestedPages)

        isOnline = true
        pager.resume()
        assertEquals(listOf("p1", "p2"), state.items)
        assertNull(state.error)
        assertEquals(listOf(1, 2, 2), requestedPages)
    }

    /** "a" is visible, and the pages after it are a paused run without matches. */
    private fun servePaused() {
        hideX()
        serve(listOf("a", "x0"), *Array(20) { listOf("x${it + 1}") })
        pager.loadMore()
        assertTrue(state.isPaused)
        requestedPages.clear()
    }

    @Test
    fun `a filter change that shows nothing more keeps the pause`() {
        servePaused()
        pager.setVisibility { it == "a" }
        assertTrue(state.isPaused)

        pager.resume()
        assertEquals(BrowsePager.MAX_AUTO_FETCH_PAGES, requestedPages.size)
    }

    @Test
    fun `a filter change that shows more ends the pause`() {
        servePaused()
        showAll()
        assertFalse(state.isPaused)
        pager.loadMore()
        assertEquals(1, requestedPages.size)
    }

    @Test
    fun `repeated rule updates do not each load more pages`() {
        hideX()
        serve(*Array(50) { listOf("x$it") })
        assertTrue(state.isPaused)
        requestedPages.clear()

        repeat(5) { hideX() }
        assertEquals(emptyList<Int>(), requestedPages)
        assertTrue(state.isPaused)
    }

    @Test
    fun `nothing is requested after a page marked as last`() {
        hideX()
        pager.reset { page ->
            requestedPages += page
            Result.success(BrowsePage(listOf("x$page"), rawCount = 1, isLast = true))
        }
        pager.loadMore()
        pager.resume()
        assertEquals(listOf(1), requestedPages)
        assertFalse(state.hasMore)
        assertFalse(state.isPaused)
    }
}
