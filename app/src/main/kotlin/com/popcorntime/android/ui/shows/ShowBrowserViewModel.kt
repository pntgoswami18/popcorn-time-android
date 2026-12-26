package com.popcorntime.android.ui.shows

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.popcorntime.android.data.preferences.BrowserPrefsStore
import com.popcorntime.android.domain.model.BrowseVisibility
import com.popcorntime.android.domain.model.ContentType
import com.popcorntime.android.domain.model.LibraryContentType
import com.popcorntime.android.domain.model.LibraryItem
import com.popcorntime.android.domain.model.Show
import com.popcorntime.android.domain.model.ShowFilter
import com.popcorntime.android.domain.model.ShowSort
import com.popcorntime.android.domain.model.SortDirection
import com.popcorntime.android.domain.repository.LibraryRepository
import com.popcorntime.android.domain.repository.ShowRepository
import com.popcorntime.android.ui.browse.BrowsePage
import com.popcorntime.android.ui.browse.BrowsePager
import com.popcorntime.android.ui.browse.BrowsePagerState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ShowBrowserUiState(
    val paging: BrowsePagerState<Show> = BrowsePagerState(isBusy = true),
    val searchQuery: String = "",
    val selectedGenre: String = "All Genre",
    val selectedSort: ShowSort = ShowSort.TRENDING,
    val sortDirection: SortDirection = ShowSort.TRENDING.defaultDirection,
    /** On the 0-10 scale; 0 means any. */
    val minimumRating: Int = 0,
    /** Watched titles to dim. */
    val fadedIds: Set<String> = emptySet(),
    val bookmarkedIds: Set<String> = emptySet(),
)

@HiltViewModel
class ShowBrowserViewModel @Inject constructor(
    private val repository: ShowRepository,
    private val libraryRepository: LibraryRepository,
    private val browserPrefsStore: BrowserPrefsStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ShowBrowserUiState())
    val uiState: StateFlow<ShowBrowserUiState> = _uiState.asStateFlow()

    private val pager = BrowsePager<Show>(viewModelScope, keyOf = { it.imdbId })
    /** Null until the screen says which catalogue it shows. */
    private var contentType: ContentType? = null
    private val minimumRating = MutableStateFlow(0)
    private var searchDebounceJob: Job? = null

    init {
        observePager()
        observeVisibility()
        observeBookmarked()
    }

    /** Runs each time the screen appears; only loads on a new [type] or to retry a failed first load. */
    fun init(type: ContentType) {
        val paging = pager.state.value
        val hasFailed = paging.error != null && paging.items.isEmpty()
        if (contentType == type && !hasFailed) return
        contentType = type
        reload()
    }

    /** The grid's end is near. */
    fun loadMore() = pager.loadMore()

    /** The user asked to continue after an error or a run of pages without matches. */
    fun resumeLoading() = pager.resume()

    private fun reload() {
        val type = contentType ?: return
        searchDebounceJob?.cancel()
        val state = _uiState.value
        val filter = ShowFilter(
            genre = state.selectedGenre,
            sort = state.selectedSort,
            direction = state.sortDirection,
            keywords = state.searchQuery,
            type = type,
        )
        pager.reset { page ->
            repository.getShows(filter.copy(page = page)).map { BrowsePage(it, rawCount = it.size) }
        }
    }

    fun onSearchQueryChange(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchDebounceJob?.cancel()
        searchDebounceJob = viewModelScope.launch {
            delay(300)
            reload()
        }
    }

    fun onGenreSelect(genre: String) {
        _uiState.update { it.copy(selectedGenre = genre) }
        reload()
    }

    fun onSortSelect(sort: ShowSort) {
        _uiState.update { it.copy(selectedSort = sort, sortDirection = sort.defaultDirection) }
        reload()
    }

    fun onSortDirectionToggle() {
        _uiState.update { it.copy(sortDirection = it.sortDirection.reversed()) }
        reload()
    }

    fun onMinimumRatingSelect(rating: Int) {
        minimumRating.value = rating
    }

    fun toggleBookmark(imdbId: String) {
        viewModelScope.launch {
            val show = _uiState.value.paging.items.find { it.imdbId == imdbId }
                ?: return@launch  // can't build metadata without the show
            val metadata = LibraryItem(
                imdbId = show.imdbId,
                title = show.title,
                posterUrl = show.posterUrl,
                year = show.year,
                contentType = if (contentType == ContentType.ANIME) LibraryContentType.ANIME else LibraryContentType.SHOW,
                addedAt = System.currentTimeMillis(),
            )
            libraryRepository.toggleFavourite(imdbId, metadata)
        }
    }

    private fun observePager() {
        viewModelScope.launch {
            pager.state.collect { paging -> _uiState.update { it.copy(paging = paging) } }
        }
    }

    private fun observeVisibility() {
        viewModelScope.launch {
            combine(
                libraryRepository.observeWatched(),
                browserPrefsStore.watchedDisplayShows,
                minimumRating,
            ) { watched, display, minRating ->
                BrowseVisibility(
                    watchedIds = watched.map { it.imdbId }.toSet(),
                    watchedDisplay = display,
                    minimumRating = minRating,
                )
            }.distinctUntilChanged().collect { visibility ->
                _uiState.update { it.copy(fadedIds = visibility.fadedIds, minimumRating = visibility.minimumRating) }
                pager.setVisibility(visibility::allows)
            }
        }
    }

    private fun observeBookmarked() {
        viewModelScope.launch {
            libraryRepository.observeFavourites().collect { items ->
                _uiState.update { it.copy(bookmarkedIds = items.map { item -> item.imdbId }.toSet()) }
            }
        }
    }
}
