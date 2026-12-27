package com.popcorntime.android.ui.movies

import com.popcorntime.android.data.preferences.BrowserPrefsStore
import com.popcorntime.android.domain.model.ContentRating
import com.popcorntime.android.domain.model.Movie
import com.popcorntime.android.domain.model.MovieFilter
import com.popcorntime.android.domain.model.SortOption
import com.popcorntime.android.domain.model.WatchedDisplay
import com.popcorntime.android.domain.repository.MoviePage
import com.popcorntime.android.domain.repository.MovieRepository
import com.popcorntime.android.testutil.FakeLibraryRepository
import com.popcorntime.android.testutil.InMemoryPreferences
import com.popcorntime.android.testutil.testMovie
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MovieBrowserViewModelTest {

    private class FakeMovieRepository(private val pages: List<List<Movie>>) : MovieRepository {
        val requests = mutableListOf<MovieFilter>()

        override suspend fun getMovies(filter: MovieFilter): Result<MoviePage> {
            requests += filter
            val movies = pages.getOrElse(filter.page - 1) { emptyList() }
            return Result.success(MoviePage(movies, movies.size))
        }

        override suspend fun getMovieDetail(imdbId: String): Result<Movie> = TODO()
        override fun observeWatched(): Flow<Set<String>> = flowOf(emptySet())
        override fun observeBookmarked(): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun toggleWatched(imdbId: String): Unit = TODO()
        override suspend fun toggleBookmarked(imdbId: String): Unit = TODO()
        override suspend fun isWatched(imdbId: String): Boolean = TODO()
        override suspend fun isBookmarked(imdbId: String): Boolean = TODO()
    }

    private val library = FakeLibraryRepository()
    private val prefs = BrowserPrefsStore(InMemoryPreferences())

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(repository: MovieRepository) = MovieBrowserViewModel(repository, library, prefs)

    private val MovieBrowserViewModel.shownIds
        get() = uiState.value.paging.items.map { it.imdbId }

    @Test
    fun `marking a movie watched hides it without reloading`() = runTest {
        prefs.setWatchedDisplayMovies(WatchedDisplay.HIDE)
        val repository = FakeMovieRepository(listOf(listOf(testMovie("tt1"), testMovie("tt2"))))
        val viewModel = viewModel(repository)

        library.setWatched("tt1")
        assertEquals(listOf("tt2"), viewModel.shownIds)
        library.setWatched()
        assertEquals(listOf("tt1", "tt2"), viewModel.shownIds)
        assertEquals(1, repository.requests.size)
    }

    @Test
    fun `watched movies are dimmed only when set to fade`() = runTest {
        library.setWatched("tt1")
        val viewModel = viewModel(FakeMovieRepository(listOf(listOf(testMovie("tt1")))))
        assertEquals(setOf("tt1"), viewModel.uiState.value.fadedIds)

        prefs.setWatchedDisplayMovies(WatchedDisplay.SHOW)
        assertEquals(emptySet<String>(), viewModel.uiState.value.fadedIds)
        assertEquals(listOf("tt1"), viewModel.shownIds)
    }

    @Test
    fun `the age limit applies from the first page and when changed`() = runTest {
        prefs.setMaxContentRating(ContentRating.PG)
        val movies = listOf(testMovie("tt1", certification = "PG"), testMovie("tt2", certification = "R"))
        val viewModel = viewModel(FakeMovieRepository(listOf(movies)))
        assertEquals(listOf("tt1"), viewModel.shownIds)

        prefs.setMaxContentRating(null)
        assertEquals(listOf("tt1", "tt2"), viewModel.shownIds)
    }

    @Test
    fun `picking a filter right after typing searches once with both`() = runTest {
        val repository = FakeMovieRepository(emptyList())
        val viewModel = viewModel(repository)
        repository.requests.clear()

        viewModel.onSearchQueryChange("alien")
        viewModel.onSortSelect(SortOption.YEAR)
        advanceTimeBy(1_000)
        runCurrent()

        val request = repository.requests.single()
        assertEquals("alien", request.queryTerm)
        assertEquals("year", request.sortBy)
    }
}
