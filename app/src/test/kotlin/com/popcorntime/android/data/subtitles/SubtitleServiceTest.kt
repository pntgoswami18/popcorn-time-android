package com.popcorntime.android.data.subtitles

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleServiceTest {

    private class FakeDataStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    private val tokenStore = OsTokenStore(FakeDataStore())
    private val requests = mutableListOf<Parameters>()

    private fun service(respondTo: (Parameters) -> String?): SubtitleService {
        val engine = MockEngine { request ->
            requests += request.url.parameters
            val body = respondTo(request.url.parameters)
            if (body == null) {
                respondError(HttpStatusCode.InternalServerError)
            } else {
                respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        return SubtitleService(client, tokenStore)
    }

    private fun page(totalPages: Int, vararg items: Pair<String, Int>) = items.joinToString(
        prefix = """{"total_pages":$totalPages,"data":[""", postfix = "]}",
    ) { (language, id) ->
        """{"id":"$id","attributes":{"language":"$language","files":[{"file_id":$id,"file_name":"f"}]}}"""
    }

    @Test
    fun `episode numbers are sent to the API`() = runTest {
        service { page(1, "en" to 1) }.searchSubtitles("tt0903747", season = 2, episode = 3)
        val sent = requests.single()
        assertEquals("903747", sent["parent_imdb_id"])
        assertEquals("2", sent["season_number"])
        assertEquals("3", sent["episode_number"])
        assertNull(sent["imdb_id"])
    }

    @Test
    fun `languages missing from the first page are asked for separately`() = runTest {
        val service = service { params ->
            if (params["languages"] == "en,fr") page(3, "en" to 1, "en" to 2) else page(1, "fr" to 3)
        }
        val result = service.searchSubtitles("tt1", languages = listOf("fr", "en"))
        assertEquals(listOf("en,fr", "fr"), requests.map { it["languages"] })
        assertEquals(listOf(3, 1, 2), result.map { it.fileId })
    }

    @Test
    fun `no second request when the first page is everything`() = runTest {
        service { page(1, "en" to 1) }.searchSubtitles("tt1", languages = listOf("fr", "en"))
        assertEquals(1, requests.size)
    }

    @Test
    fun `failed follow-up request keeps the first page`() = runTest {
        val service = service { if (it["languages"] == "en,fr") page(3, "en" to 1) else null }
        val result = service.searchSubtitles("tt1", languages = listOf("fr", "en"))
        assertEquals(listOf(1), result.map { it.fileId })
    }

    @Test
    fun `download url is null when the quota is used up`() = runTest {
        assertNull(service { """{"remaining":0,"message":"quota exceeded"}""" }.getDownloadUrl(1))
        assertNull(service { null }.getDownloadUrl(1))
        assertEquals("https://x/a.srt", service { """{"link":"https://x/a.srt"}""" }.getDownloadUrl(1))
    }

    @Test
    fun `auto-select is off until enabled`() = runTest {
        assertFalse(tokenStore.isAutoSelectEnabled())
        tokenStore.saveAutoSelectEnabled(true)
        assertTrue(tokenStore.isAutoSelectEnabled())
    }
}
