package com.popcorntime.android.testutil

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.popcorntime.android.domain.model.LibraryContentType
import com.popcorntime.android.domain.model.LibraryItem
import com.popcorntime.android.domain.model.Movie
import com.popcorntime.android.domain.model.Show
import com.popcorntime.android.domain.repository.LibraryRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** DataStore kept in memory. Not safe for concurrent updates, which these tests don't make. */
class InMemoryPreferences(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
    private val current = MutableStateFlow(initial)
    override val data: Flow<Preferences> = current

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(current.value).also { current.value = it }
}

/** Only what the browsers observe; the rest is unused by them. */
class FakeLibraryRepository : LibraryRepository {
    val watched = MutableStateFlow<List<LibraryItem>>(emptyList())

    fun setWatched(vararg ids: String) {
        watched.value = ids.map { LibraryItem(it, "", "", "", LibraryContentType.MOVIE, 0L) }
    }

    override fun observeFavourites(): Flow<List<LibraryItem>> = flowOf(emptyList())
    override fun observeWatched(): Flow<List<LibraryItem>> = watched
    override fun observeWatchlist(): Flow<List<LibraryItem>> = flowOf(emptyList())
    override fun isTraktConnected(): Flow<Boolean> = flowOf(false)

    override suspend fun isFavourited(imdbId: String): Boolean = TODO()
    override suspend fun toggleFavourite(imdbId: String, metadata: LibraryItem): Unit = TODO()
    override suspend fun isInWatchlist(imdbId: String): Boolean = TODO()
    override suspend fun addToWatchlist(imdbId: String, metadata: LibraryItem): Unit = TODO()
    override suspend fun removeFromWatchlist(imdbId: String): Unit = TODO()
    override suspend fun isWatched(imdbId: String): Boolean = TODO()
    override suspend fun markWatched(imdbId: String, metadata: LibraryItem): Unit = TODO()
    override suspend fun unmarkWatched(imdbId: String): Unit = TODO()
    override suspend fun syncFromTrakt(): Unit = TODO()
}

fun testMovie(id: String, rating: Double = 7.0, certification: String = "PG") = Movie(
    id = id.hashCode(), imdbId = id, title = id, year = 2020, rating = rating,
    runtime = 100, genres = emptyList(), synopsis = "", posterUrl = "",
    coverUrl = "", backdropUrl = "", trailerUrl = null, certification = certification,
    language = "en", torrents = emptyMap(),
)

fun testShow(id: String, rating: Double = 7.0) = Show(
    imdbId = id, tvdbId = "", title = id, year = "2020", slug = id, synopsis = "",
    runtime = "", country = "", network = "", airDay = "", airTime = "", status = "",
    numSeasons = 1, rating = rating, genres = emptyList(), posterUrl = "",
    backdropUrl = "", bannerUrl = "", episodes = emptyList(),
)
