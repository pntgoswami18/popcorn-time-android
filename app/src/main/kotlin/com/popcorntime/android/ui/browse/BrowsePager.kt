package com.popcorntime.android.ui.browse

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One server page.
 *
 * @param rawCount how many titles the server returned, before any client-side
 *   filtering. Zero is what marks the end of the catalogue.
 * @param isLast the source already knows nothing follows this page.
 */
data class BrowsePage<out T>(val items: List<T>, val rawCount: Int, val isLast: Boolean = false)

data class BrowsePagerState<out T>(
    /** Loaded titles that pass the current visibility rule. */
    val items: List<T> = emptyList(),
    val isBusy: Boolean = false,
    /** Why the last load failed. Titles loaded before it stay in [items]. */
    val error: Throwable? = null,
    val hasMore: Boolean = true,
    /**
     * Loading has stopped until the user asks for more: either it failed, or several
     * pages in a row had nothing visible in them.
     */
    val isPaused: Boolean = false,
) {
    val isLoading: Boolean get() = isBusy && items.isEmpty()
    val isLoadingMore: Boolean get() = isBusy && items.isNotEmpty()
}

/**
 * Pages through a catalogue and filters it on the device.
 *
 * Everything loaded is kept, so a visibility change re-filters in place without a
 * request and without losing the scroll position. When filtering leaves nothing new
 * to show, following pages are fetched too, up to [MAX_AUTO_FETCH_PAGES] at a time.
 *
 * Not thread-safe: call it from the thread [scope] dispatches to.
 */
class BrowsePager<T>(
    private val scope: CoroutineScope,
    private val keyOf: (T) -> String,
) {
    // Busy from the start, so nothing looks empty before the first reset().
    private val _state = MutableStateFlow(BrowsePagerState<T>(isBusy = true))
    val state: StateFlow<BrowsePagerState<T>> = _state.asStateFlow()

    private var fetchPage: (suspend (page: Int) -> Result<BrowsePage<T>>)? = null

    /** Null until the user's settings are read. Nothing loads before that. */
    private var visibility: ((T) -> Boolean)? = null

    // Keyed because pages can overlap when the server's order shifts between requests,
    // and duplicate keys crash a lazy grid.
    private val loaded = LinkedHashMap<String, T>()
    private var nextPage = 1
    private var job: Job? = null

    /** Starts over with a new query. Replaces any load in progress. */
    fun reset(fetchPage: suspend (page: Int) -> Result<BrowsePage<T>>) {
        job?.cancel()
        this.fetchPage = fetchPage
        loaded.clear()
        nextPage = 1
        _state.value = BrowsePagerState(isBusy = true)
        startLoad()
    }

    /** For scroll position to call: does nothing while busy, paused or at the end. */
    fun loadMore() {
        if (!_state.value.isPaused) resume()
    }

    /** For an explicit user request: like [loadMore], but also continues after a pause. */
    fun resume() {
        val current = _state.value
        if (current.isBusy || !current.hasMore) return
        startLoad()
    }

    /**
     * Re-filters what is loaded. A pause ends only when this brings up more titles:
     * otherwise nothing would restart loading from the grid, and rules that change on
     * their own (the watched list) would each set off another run of requests.
     */
    fun setVisibility(isVisible: (T) -> Boolean) {
        val isFirst = visibility == null
        visibility = isVisible
        _state.update {
            val items = visibleItems()
            // A failure stays a failure.
            it.copy(items = items, isPaused = it.isPaused && (it.error != null || items.size <= it.items.size))
        }
        when {
            isFirst && _state.value.isBusy -> startLoad()
            _state.value.items.isEmpty() -> loadMore()
        }
    }

    private fun startLoad() {
        val fetch = fetchPage ?: return
        if (visibility == null) return
        _state.update { it.copy(isBusy = true, error = null, isPaused = false) }
        job = scope.launch {
            var attempts = 0
            while (true) {
                attempts++
                val result = fetch(nextPage)
                // A reset may have replaced this load while the request was running.
                ensureActive()
                val page = result.getOrElse { e ->
                    _state.update { it.copy(isBusy = false, error = e, isPaused = true) }
                    return@launch
                }
                nextPage++
                val newItems = page.items.filter { loaded.putIfAbsent(keyOf(it), it) == null }
                val nothingNew = newItems.none(::isVisible)
                val hasMore = page.rawCount > 0 && !page.isLast
                if (hasMore && shouldAutoFetchNextPage(nothingNew, page.rawCount, attempts)) continue

                _state.update {
                    it.copy(
                        items = visibleItems(),
                        isBusy = false,
                        hasMore = hasMore,
                        isPaused = hasMore && nothingNew,
                    )
                }
                return@launch
            }
        }
    }

    private fun isVisible(item: T): Boolean = visibility?.invoke(item) == true

    private fun visibleItems(): List<T> = loaded.values.filter(::isVisible)

    companion object {
        /** Bound on consecutive fetches when client-side filters empty out pages. */
        internal const val MAX_AUTO_FETCH_PAGES = 5
    }
}

/**
 * Decides whether to fetch the next server page during a single load. True while
 * client-side filters have emptied everything the load fetched so far, the server
 * still returned a non-empty raw page, and we're under the fetch bound.
 */
internal fun shouldAutoFetchNextPage(
    filteredPageEmpty: Boolean,
    rawPageCount: Int,
    attempts: Int,
    maxAttempts: Int = BrowsePager.MAX_AUTO_FETCH_PAGES,
): Boolean = filteredPageEmpty && rawPageCount > 0 && attempts < maxAttempts
