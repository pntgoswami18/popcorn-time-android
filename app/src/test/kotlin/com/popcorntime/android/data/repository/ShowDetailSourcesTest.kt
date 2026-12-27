package com.popcorntime.android.data.repository

import com.popcorntime.android.data.api.JackettApiService
import com.popcorntime.android.data.api.NyaaApiService
import com.popcorntime.android.data.api.ShowApiService
import com.popcorntime.android.data.db.dao.BookmarkedDao
import com.popcorntime.android.data.db.dao.WatchedDao
import com.popcorntime.android.data.db.entity.BookmarkedEntity
import com.popcorntime.android.data.db.entity.WatchedEntity
import com.popcorntime.android.data.sources.TorrentSourcePrefs
import com.popcorntime.android.di.NetworkModule
import com.popcorntime.android.domain.model.ContentType
import com.popcorntime.android.domain.model.Show
import com.popcorntime.android.domain.model.SourceStatus
import com.popcorntime.android.domain.model.TorrentSource
import com.popcorntime.android.testutil.InMemoryPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections

private typealias Answer = MockRequestHandleScope.() -> HttpResponseData

/** Show detail against fake TVMaze, show servers, EZTV, Nyaa and Jackett. */
class ShowDetailSourcesTest {

    private val requestedHosts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val down: Answer = { throw IOException("unreachable") }
    private val notFound: Answer = { respondError(HttpStatusCode.NotFound, """{"message":"Not Found","code":404}""", JSON) }

    private var tvMaze: Answer = json(
        """{"id":1,"name":"Show","externals":{"imdb":"tt0000123"},"_embedded":{"episodes":[
            {"id":11,"name":"One","season":1,"number":1},{"id":12,"name":"Two","season":1,"number":2}]}}""")
    private var servers: Answer = down
    private var eztv: Answer = down
    private var nyaa: Answer = down
    private var jackett: Answer = down
    private val prefs = TorrentSourcePrefs(InMemoryPreferences())

    private fun load(type: ContentType = ContentType.SHOW): Result<Show> = runBlocking {
        val client = HttpClient(MockEngine { request ->
            requestedHosts += request.url.host
            when (request.url.host) {
                "api.tvmaze.com" -> tvMaze()
                "eztv.re" -> eztv()
                "nyaa.si" -> nyaa()
                "jackett.test" -> jackett()
                else -> servers()
            }
        }) {
            install(ContentNegotiation) { json(NetworkModule.provideJson()) }
        }
        ShowRepositoryImpl(
            ShowApiService(client, prefs), UnusedWatchedDao, UnusedBookmarkedDao, prefs,
            JackettApiService(client), NyaaApiService(client),
        ).getShowDetail("tt0000123", type)
    }

    private fun Show.torrents(episode: Int) = episodes.single { it.episode == episode }.torrents

    @Test
    fun `server torrents are used when EZTV is unreachable`() {
        servers = json(serverShow("""{"0":$PACK,"1080p":$PACK}"""))
        val show = load().getOrThrow()

        val torrent = show.torrents(1).getValue("1080p")
        assertEquals("magnet:?xt=urn:btih:pack&tr=x", torrent.url)
        assertEquals("Show S01E01.mkv", torrent.file)
        assertEquals("the duplicate quality 0 is dropped", setOf("1080p"), show.torrents(1).keys)
        assertEquals("One", show.episodes.first().title)
        assertEquals(SourceStatus.PARTIAL, show.sourceStatus)
    }

    @Test
    fun `episodes of one season pack share the magnet but keep their own file`() {
        fun episode(number: Int) = """{"season":1,"episode":$number,"torrents":{"1080p":
            {"url":"magnet:pack","seeds":5,"file":"Show S01E0$number.mkv"}}}"""
        servers = json("""{"imdb_id":"tt0000123","episodes":[${episode(1)},${episode(2)}]}""")
        val torrents = load().getOrThrow().episodes.map { it.torrents.getValue("1080p") }

        assertEquals(listOf("magnet:pack", "magnet:pack"), torrents.map { it.url })
        assertEquals(listOf("Show S01E01.mkv", "Show S01E02.mkv"), torrents.map { it.file })
    }

    @Test
    fun `EZTV torrents are used when every server fails`() {
        eztv = json(eztvShow(seeds = 3))
        val show = load().getOrThrow()

        assertEquals("magnet:eztv", show.torrents(1).getValue("1080p").url)
        assertEquals(SourceStatus.PARTIAL, show.sourceStatus)
    }

    @Test
    fun `episodes still load, marked as failed, when both fail`() {
        eztv = { respond("<html>blocked</html>", headers = headersOf("Content-Type", "text/html")) }
        val show = load().getOrThrow()

        assertEquals(2, show.episodes.size)
        assertTrue(show.episodes.all { it.torrents.isEmpty() })
        assertEquals(SourceStatus.FAILED, show.sourceStatus)
    }

    @Test
    fun `both sources are merged by seeds`() {
        servers = json(serverShow("""{"720p":{"url":"magnet:server720","seeds":1},"1080p":{"url":"magnet:server","seeds":2}}"""))
        eztv = json(eztvShow(seeds = 3))
        val show = load().getOrThrow()

        assertEquals("magnet:eztv", show.torrents(1).getValue("1080p").url)
        assertEquals("magnet:server720", show.torrents(1).getValue("720p").url)
        assertEquals(SourceStatus.LOADED, show.sourceStatus)
    }

    @Test
    fun `a show the servers and EZTV don't have simply has no torrents`() {
        servers = notFound
        eztv = json("""{"torrents_count":0}""")
        val show = load().getOrThrow()

        assertTrue(show.torrents(1).isEmpty())
        assertEquals(SourceStatus.LOADED, show.sourceStatus)
        assertEquals("one server's 404 is enough", 1, requestedHosts.count { it.endsWith(".link") })
    }

    @Test
    fun `a failing server is followed by the next`() {
        var calls = 0
        val working = json(serverShow("""{"720p":{"url":"magnet:server","seeds":1}}"""))
        servers = { if (++calls < 3) respondError(HttpStatusCode.BadGateway) else working() }

        assertEquals("magnet:server", load().getOrThrow().torrents(1).getValue("720p").url)
    }

    @Test
    fun `a show unknown to TVMaze comes from the servers`() {
        tvMaze = down
        servers = json(serverShow("""{"720p":{"url":"magnet:server","seeds":1}}"""))
        assertEquals("magnet:server", load().getOrThrow().torrents(1).getValue("720p").url)

        servers = notFound
        assertTrue(load().isFailure)
    }

    @Test
    fun `anime also gets Nyaa torrents`() {
        eztv = json("""{"torrents_count":0}""")
        servers = notFound
        nyaa = {
            respond("<item><title>Show S01E02 1080p</title><link>l</link>" +
                "<nyaa:infoHash>abc</nyaa:infoHash><nyaa:seeders>4</nyaa:seeders></item>")
        }
        val show = load(ContentType.ANIME).getOrThrow()

        assertEquals("Nyaa", show.torrents(2).getValue("1080p").provider)
        assertEquals(SourceStatus.LOADED, show.sourceStatus)
    }

    @Test
    fun `Jackett results replace the built-in sources`() {
        useJackett()
        jackett = json("""{"Results":[{"Title":"Show S01E01 1080p","MagnetUri":"magnet:jackett","Seeders":1}]}""")
        eztv = json(eztvShow(seeds = 3))
        val show = load().getOrThrow()

        assertEquals("magnet:jackett", show.torrents(1).getValue("1080p").url)
        assertEquals(SourceStatus.LOADED, show.sourceStatus)
        assertTrue("eztv.re" !in requestedHosts)
    }

    @Test
    fun `an unreachable Jackett falls back to the built-in sources`() {
        useJackett()
        eztv = json(eztvShow(seeds = 3))
        servers = notFound
        val show = load().getOrThrow()

        assertEquals("magnet:eztv", show.torrents(1).getValue("1080p").url)
        assertEquals(SourceStatus.PARTIAL, show.sourceStatus)
    }

    private fun useJackett() = runBlocking {
        prefs.setShowSource(TorrentSource.JACKETT)
        prefs.saveJackettConfig("http://jackett.test", "key")
    }

    private companion object {
        val JSON = headersOf("Content-Type", "application/json")

        /** As the servers send it: HTML-escaped magnet, and the episode's file within the pack. */
        const val PACK = """{"url":"magnet:?xt=urn:btih:pack&amp;tr=x","provider":"p","source":"s","title":"t",
            "quality":"1080p","seeds":5,"peers":6,"file":"Show S01E01.mkv"}"""

        fun json(body: String): Answer = { respond(body, headers = JSON) }

        fun serverShow(torrents: String) = """{"_id":"tt0000123","imdb_id":"tt0000123","tvdb_id":"9","title":"Show",
            "episodes":[{"tvdb_id":1,"season":1,"episode":1,"title":"One","torrents":$torrents}]}"""

        fun eztvShow(seeds: Int) = """{"torrents_count":1,"torrents":[{"magnet_url":"magnet:eztv",
            "filename":"Show.S01E01.1080p.mkv","season":"1","episode":"1","seeds":$seeds}]}"""
    }
}

private object UnusedWatchedDao : WatchedDao {
    override fun observeAll(): Flow<List<String>> = flowOf(emptyList())
    override suspend fun isWatched(imdbId: String) = false
    override suspend fun insert(entity: WatchedEntity) = Unit
    override suspend fun delete(imdbId: String) = Unit
}

private object UnusedBookmarkedDao : BookmarkedDao {
    override fun observeAll(): Flow<List<String>> = flowOf(emptyList())
    override suspend fun isBookmarked(imdbId: String) = false
    override suspend fun insert(entity: BookmarkedEntity) = Unit
    override suspend fun delete(imdbId: String) = Unit
}
