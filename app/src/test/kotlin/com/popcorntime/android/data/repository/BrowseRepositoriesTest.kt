package com.popcorntime.android.data.repository

import com.popcorntime.android.data.api.JackettApiService
import com.popcorntime.android.data.api.MovieApiService
import com.popcorntime.android.data.api.NyaaApiService
import com.popcorntime.android.data.api.ShowApiService
import com.popcorntime.android.data.db.dao.BookmarkedDao
import com.popcorntime.android.data.db.dao.WatchedDao
import com.popcorntime.android.data.db.entity.BookmarkedEntity
import com.popcorntime.android.data.db.entity.WatchedEntity
import com.popcorntime.android.data.sources.TorrentSourcePrefs
import com.popcorntime.android.domain.model.MovieFilter
import com.popcorntime.android.domain.model.ShowFilter
import com.popcorntime.android.domain.model.TorrentSource
import com.popcorntime.android.testutil.InMemoryPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** How mirror and Jackett answers turn into catalogue pages. */
class BrowseRepositoriesTest {

    private object NoWatched : WatchedDao {
        override fun observeAll(): Flow<List<String>> = TODO()
        override suspend fun isWatched(imdbId: String): Boolean = TODO()
        override suspend fun insert(entity: WatchedEntity): Unit = TODO()
        override suspend fun delete(imdbId: String): Unit = TODO()
    }

    private object NoBookmarks : BookmarkedDao {
        override fun observeAll(): Flow<List<String>> = TODO()
        override suspend fun isBookmarked(imdbId: String): Boolean = TODO()
        override suspend fun insert(entity: BookmarkedEntity): Unit = TODO()
        override suspend fun delete(imdbId: String): Unit = TODO()
    }

    private val requests = mutableListOf<Url>()
    private val sourcePrefs = TorrentSourcePrefs(InMemoryPreferences())

    private fun client(answer: suspend MockRequestHandleScope.(Url) -> HttpResponseData) = HttpClient(
        MockEngine { request ->
            requests += request.url
            answer(request.url)
        }
    ) {
        install(ContentNegotiation) { json() }
    }

    private fun MockRequestHandleScope.json(body: String) =
        respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))

    private fun movies(client: HttpClient) = MovieRepositoryImpl(
        MovieApiService(client, sourcePrefs), NoWatched, NoBookmarks, sourcePrefs, JackettApiService(client),
    )

    private fun shows(client: HttpClient) = ShowRepositoryImpl(
        ShowApiService(client, sourcePrefs), NoWatched, NoBookmarks, sourcePrefs,
        JackettApiService(client), NyaaApiService(client),
    )

    private suspend fun useJackett() {
        sourcePrefs.setMovieSource(TorrentSource.JACKETT)
        sourcePrefs.saveJackettConfig("http://jackett", "key")
    }

    // The queue is shuffled, so every position of the live mirror gets its turn.
    @Test
    fun `one mirror's 404 ends the list after page 1 wherever it is in the queue`() = runTest {
        val servers = TorrentSourcePrefs.DEFAULT_SHOW_SERVERS
        for (live in servers.map { Url(it).host }) {
            val client = client { url ->
                if (url.host == live) respondError(HttpStatusCode.NotFound) else throw IOException("down")
            }
            assertEquals(emptyList<Any>(), shows(client).getShows(ShowFilter(page = 2)).getOrThrow())
            assertEquals(0, movies(client).getMovies(MovieFilter(page = 2)).getOrThrow().rawCount)
        }
    }

    @Test
    fun `a 404 for page 1 is an error`() = runTest {
        val client = client { respondError(HttpStatusCode.NotFound) }
        assertTrue(shows(client).getShows(ShowFilter(page = 1)).isFailure)
        assertTrue(movies(client).getMovies(MovieFilter(page = 1)).isFailure)
    }

    @Test
    fun `other failures after page 1 stay errors`() = runTest {
        val client = client { respondError(HttpStatusCode.InternalServerError) }
        assertTrue(shows(client).getShows(ShowFilter(page = 2)).isFailure)
        assertTrue(movies(client).getMovies(MovieFilter(page = 2)).isFailure)
    }

    @Test
    fun `jackett results are a single page`() = runTest {
        useJackett()
        val client = client { json("""{"Results":[{"Title":"Film","InfoHash":"abc"}]}""") }
        val page = movies(client).getMovies(MovieFilter(page = 1)).getOrThrow()
        assertTrue(page.isLast)
        assertTrue(page.movies.single().isFromJackett)
    }

    @Test
    fun `when jackett finds nothing the mirrors serve every page`() = runTest {
        useJackett()
        val client = client { url -> json(if (url.host == "jackett") """{"Results":[]}""" else "[]") }
        val repository = movies(client)
        assertFalse(repository.getMovies(MovieFilter(page = 1)).getOrThrow().isLast)
        repository.getMovies(MovieFilter(page = 2)).getOrThrow()
        assertEquals(1, requests.count { it.host == "jackett" })
        assertEquals("/movies/2", requests.last().encodedPath)
    }

    @Test
    fun `cancelling a jackett search does not fall back to the mirrors`() = runTest {
        useJackett()
        val searching = CompletableDeferred<Unit>()
        val client = client {
            searching.complete(Unit)
            awaitCancellation()
        }
        val job = launch { movies(client).getMovies(MovieFilter(page = 1)) }
        searching.await()
        job.cancel()
        job.join()
        assertEquals(listOf("jackett"), requests.map { it.host })
    }

    @Test
    fun `a cancelled jackett search throws instead of finding nothing`() = runTest {
        val searching = CompletableDeferred<Unit>()
        val jackett = JackettApiService(client {
            searching.complete(Unit)
            awaitCancellation()
        })
        var returned = false
        val job = launch {
            jackett.searchMovies("film", "key", "http://jackett")
            returned = true
        }
        searching.await()
        job.cancel()
        job.join()
        assertFalse(returned)
    }
}
