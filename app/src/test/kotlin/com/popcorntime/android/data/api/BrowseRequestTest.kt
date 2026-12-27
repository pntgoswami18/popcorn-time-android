package com.popcorntime.android.data.api

import com.popcorntime.android.data.sources.TorrentSourcePrefs
import com.popcorntime.android.domain.model.ContentType
import com.popcorntime.android.domain.model.MovieFilter
import com.popcorntime.android.domain.model.ShowFilter
import com.popcorntime.android.domain.model.ShowSort
import com.popcorntime.android.domain.model.SortDirection
import com.popcorntime.android.testutil.InMemoryPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the browse calls actually send to the Butter API. */
class BrowseRequestTest {

    private val requests = mutableListOf<Url>()
    private val client = HttpClient(
        MockEngine { request ->
            requests += request.url
            respond("[]", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
    ) {
        install(ContentNegotiation) { json() }
    }
    private val sourcePrefs = TorrentSourcePrefs(InMemoryPreferences())

    private suspend fun showRequest(filter: ShowFilter): Url {
        ShowApiService(client, sourcePrefs).listShows(filter)
        return requests.last()
    }

    private suspend fun movieRequest(filter: MovieFilter): Url {
        MovieApiService(client, sourcePrefs).listMovies(filter)
        return requests.last()
    }

    @Test
    fun `shows sorted by name are requested ascending by default`() = runTest {
        val url = showRequest(
            ShowFilter(page = 2, sort = ShowSort.NAME, direction = ShowSort.NAME.defaultDirection)
        )
        assertEquals("/shows/2", url.encodedPath)
        assertEquals("name", url.parameters["sort"])
        assertEquals("1", url.parameters["order"])
    }

    @Test
    fun `every show sort sends the name the api knows`() = runTest {
        val sent = ShowSort.entries.map { showRequest(ShowFilter(sort = it)).parameters["sort"] }
        assertEquals(listOf("trending", "seeds", "updated", "rating", "year", "name"), sent)
    }

    @Test
    fun `movie direction is sent as 1 or -1`() = runTest {
        val ascending = movieRequest(MovieFilter(sortBy = "year", direction = SortDirection.ASCENDING))
        assertEquals("year", ascending.parameters["sort"])
        assertEquals("1", ascending.parameters["order"])
        assertEquals("-1", movieRequest(MovieFilter()).parameters["order"])
    }

    @Test
    fun `anime requests carry the direction but no genre`() = runTest {
        val url = showRequest(
            ShowFilter(genre = "Drama", direction = SortDirection.ASCENDING, type = ContentType.ANIME)
        )
        assertEquals("1", url.parameters["anime"])
        assertEquals("1", url.parameters["order"])
        assertNull(url.parameters["genre"])
    }
}
