package com.popcorntime.android.ui.movies

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.popcorntime.android.data.preferences.BrowserPrefsStore
import com.popcorntime.android.domain.model.BrowseVisibility
import com.popcorntime.android.domain.model.LibraryContentType
import com.popcorntime.android.domain.model.LibraryItem
import com.popcorntime.android.domain.model.Movie
import com.popcorntime.android.domain.model.MovieFilter
import com.popcorntime.android.domain.model.SortDirection
import com.popcorntime.android.domain.model.SortOption
import com.popcorntime.android.domain.repository.LibraryRepository
import com.popcorntime.android.domain.repository.MovieRepository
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

data class MovieBrowserUiState(
    val paging: BrowsePagerState<Movie> = BrowsePagerState(isBusy = true),
    val searchQuery: String = "",
    val selectedGenre: String = "All Genre",
    val selectedSort: SortOption = SortOption.TRENDING,
    val sortDirection: SortDirection = SortOption.TRENDING.defaultDirection,
    /** On the 0-10 scale; 0 means any. */
    val minimumRating: Int = 0,
    val selectedQuality: String = "All Quality",
    /** Watched titles to dim. */
    val fadedIds: Set<String> = emptySet(),
    val bookmarkedIds: Set<String> = emptySet(),
)

@HiltViewModel
class MovieBrowserViewModel @Inject constructor(
    private val repository: MovieRepository,
    private val libraryRepository: LibraryRepository,
    private val browserPrefsStore: BrowserPrefsStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MovieBrowserUiState())
    val uiState: StateFlow<MovieBrowserUiState> = _uiState.asStateFlow()

    private val pager = BrowsePager<Movie>(viewModelScope, keyOf = { it.imdbId })
    private val minimumRating = MutableStateFlow(0)
    private var searchDebounceJob: Job? = null

    init {
        observePager()
        observeVisibility()
        observeBookmarked()
        reload()
    }

    /** The grid's end is near. */
    fun loadMore() = pager.loadMore()

    /** The user asked to continue after an error or a run of pages without matches. */
    fun resumeLoading() = pager.resume()

    private fun reload() {
        searchDebounceJob?.cancel()
        val state = _uiState.value
        val filter = MovieFilter(
            genre = state.selectedGenre,
            sortBy = state.selectedSort.apiValue,
            direction = state.sortDirection,
            quality = state.selectedQuality,
            queryTerm = state.searchQuery,
        )
        pager.reset { page ->
            repository.getMovies(filter.copy(page = page)).map { BrowsePage(it.movies, it.rawCount, it.isLast) }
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

    fun onSortSelect(sort: SortOption) {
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

    fun onQualitySelect(quality: String) {
        _uiState.update { it.copy(selectedQuality = quality) }
        reload()
    }

    fun toggleBookmark(imdbId: String) {
        viewModelScope.launch {
            val movie = _uiState.value.paging.items.find { it.imdbId == imdbId }
                ?: return@launch  // can't build metadata without the movie
            val metadata = LibraryItem(
                imdbId = movie.imdbId,
                title = movie.title,
                posterUrl = movie.posterUrl,
                year = movie.year.toString(),
                contentType = LibraryContentType.MOVIE,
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
                browserPrefsStore.watchedDisplayMovies,
                browserPrefsStore.maxContentRating,
                minimumRating,
            ) { watched, display, maxRating, minRating ->
                BrowseVisibility(
                    watchedIds = watched.map { it.imdbId }.toSet(),
                    watchedDisplay = display,
                    minimumRating = minRating,
                    maxContentRating = maxRating,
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
