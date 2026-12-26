package com.popcorntime.android.ui.shows

import com.popcorntime.android.data.preferences.BrowserPrefsStore
import com.popcorntime.android.domain.model.ContentType
import com.popcorntime.android.domain.model.Show
import com.popcorntime.android.domain.model.ShowFilter
import com.popcorntime.android.domain.model.ShowSort
import com.popcorntime.android.domain.model.SortDirection
import com.popcorntime.android.domain.repository.ShowRepository
import com.popcorntime.android.testutil.FakeLibraryRepository
import com.popcorntime.android.testutil.InMemoryPreferences
import com.popcorntime.android.testutil.testShow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ShowBrowserViewModelTest {

    private class FakeShowRepository(
        private val answer: suspend (ShowFilter) -> List<Show>,
    ) : ShowRepository {
        val requests = mutableListOf<ShowFilter>()

        override suspend fun getShows(filter: ShowFilter): Result<List<Show>> {
            requests += filter
            return runCatching { answer(filter) }
        }

        override suspend fun getShowDetail(imdbId: String, type: ContentType): Result<Show> = TODO()
        override fun observeWatched(): Flow<Set<String>> = flowOf(emptySet())
        override fun observeBookmarked(): Flow<Set<String>> = flowOf(emptySet())
        override suspend fun toggleWatched(imdbId: String): Unit = TODO()
        override suspend fun toggleBookmarked(imdbId: String): Unit = TODO()
    }

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(repository: ShowRepository) =
        ShowBrowserViewModel(repository, FakeLibraryRepository(), BrowserPrefsStore(InMemoryPreferences()))

    private val ShowBrowserViewModel.shownIds
        get() = uiState.value.paging.items.map { it.imdbId }

    @Test
    fun `nothing looks empty before the first load`() = runTest {
        val repository = FakeShowRepository { emptyList() }
        assertTrue(viewModel(repository).uiState.value.paging.isLoading)
        assertEquals(0, repository.requests.size)
    }

    @Test
    fun `returning to the screen keeps the list`() = runTest {
        val repository = FakeShowRepository { listOf(testShow("tt1")) }
        val viewModel = viewModel(repository)
        viewModel.init(ContentType.ANIME)
        viewModel.init(ContentType.ANIME)
        assertEquals(ContentType.ANIME, repository.requests.single().type)
    }

    @Test
    fun `picking a sort uses its natural direction and the toggle reverses it`() = runTest {
        val repository = FakeShowRepository { emptyList() }
        val viewModel = viewModel(repository)
        viewModel.init(ContentType.SHOW)

        viewModel.onSortSelect(ShowSort.NAME)
        viewModel.onSortDirectionToggle()
        viewModel.onSortSelect(ShowSort.YEAR)

        assertEquals(
            listOf(
                ShowSort.TRENDING to SortDirection.DESCENDING,
                ShowSort.NAME to SortDirection.ASCENDING,
                ShowSort.NAME to SortDirection.DESCENDING,
                ShowSort.YEAR to SortDirection.DESCENDING,
            ),
            repository.requests.map { it.sort to it.direction },
        )
    }

    @Test
    fun `changing the sort during a load is not dropped`() = runTest {
        val never = CompletableDeferred<List<Show>>()
        val repository = FakeShowRepository { filter ->
            if (filter.sort == ShowSort.TRENDING) never.await() else listOf(testShow("tt1"))
        }
        val viewModel = viewModel(repository)
        viewModel.init(ContentType.SHOW)
        viewModel.onSortSelect(ShowSort.NAME)
        assertEquals(listOf("tt1"), viewModel.shownIds)
    }

    @Test
    fun `the minimum rating looks through further pages without restarting`() = runTest {
        val repository = FakeShowRepository { filter ->
            when (filter.page) {
                1 -> listOf(testShow("tt1", rating = 5.0))
                2 -> listOf(testShow("tt2", rating = 8.0))
                else -> emptyList()
            }
        }
        val viewModel = viewModel(repository)
        viewModel.init(ContentType.SHOW)
        viewModel.onMinimumRatingSelect(8)

        assertEquals(8, viewModel.uiState.value.minimumRating)
        assertEquals(listOf("tt2"), viewModel.shownIds)
        assertEquals(listOf(1, 2), repository.requests.map { it.page })

        viewModel.onMinimumRatingSelect(0)
        assertEquals(listOf("tt1", "tt2"), viewModel.shownIds)
    }

    @Test
    fun `returning to an empty grid does not start over`() = runTest {
        val repository = FakeShowRepository { filter ->
            if (filter.page == 1) listOf(testShow("tt1", rating = 5.0)) else emptyList()
        }
        val viewModel = viewModel(repository)
        viewModel.onMinimumRatingSelect(8)
        viewModel.init(ContentType.SHOW)
        viewModel.init(ContentType.SHOW)
        assertEquals(emptyList<String>(), viewModel.shownIds)
        assertEquals(listOf(1, 2), repository.requests.map { it.page })
    }

    @Test
    fun `returning after a failed load or for another type loads again`() = runTest {
        var isOnline = false
        val repository = FakeShowRepository {
            if (isOnline) listOf(testShow("tt1")) else throw IOException("down")
        }
        val viewModel = viewModel(repository)
        viewModel.init(ContentType.SHOW)
        isOnline = true
        viewModel.init(ContentType.SHOW)
        assertEquals(listOf("tt1"), viewModel.shownIds)

        viewModel.init(ContentType.ANIME)
        assertEquals(
            listOf(ContentType.SHOW, ContentType.SHOW, ContentType.ANIME),
            repository.requests.map { it.type },
        )
    }
}
