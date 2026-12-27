package com.popcorntime.android.data.api

import com.popcorntime.android.data.api.dto.EztvResponse
import com.popcorntime.android.data.api.dto.EztvTorrentDto
import com.popcorntime.android.data.api.dto.ShowDto
import com.popcorntime.android.data.api.dto.TvMazeShowDto
import com.popcorntime.android.data.sources.TorrentSourcePrefs
import com.popcorntime.android.domain.model.ContentType
import com.popcorntime.android.domain.model.ShowFilter
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Show/anime provider.
 *
 * **Browse** speaks the Butter / popcorn-ru API against the same mirror domains
 * popcorn-desktop uses, so both apps see identical catalogs and server-side
 * trending/sort/genre ordering:
 *
 *  - GET {base}shows/{page}?sort=..&order=-1&limit=50[&genre=..][&keywords=..][&anime=1]
 *    → JSON array of show summaries (~50/page, [] = end)
 *  - GET {base}show/{imdbId} → full show incl. episodes with embedded torrents
 *    (also the detail fallback when TVMaze doesn't know the show)
 *
 * **Detail** takes its metadata from TVMaze, which has richer episode data (thumbnails,
 * airstamps). Torrents come from the mirrors' own show detail and from EZTV, so that
 * episodes keep their sources when either is unreachable.
 *
 *  - **TVMaze** (https://api.tvmaze.com) — show/episode metadata, free, no auth.
 *  - **EZTV** (https://eztv.re/api) — episode torrent magnet links indexed by IMDB ID.
 */
@Singleton
class ShowApiService @Inject constructor(
    private val client: HttpClient,
    private val sourcePrefs: TorrentSourcePrefs,
) {

    companion object {
        private const val TVMAZE = "https://api.tvmaze.com"
        private const val EZTV   = "https://eztv.re"
        private const val EZTV_PAGE_LIMIT = 100
        private const val EZTV_MAX_PAGES  = 3  // up to 300 torrents per show
        private const val PAGE_SIZE = 50
        /** Without it, one mirror that never answers would use up the whole lookup. */
        private const val DETAIL_SERVER_TIMEOUT_MS = 8_000L

        /**
         * Maps a UI sort value to a Butter shows sort. Mirrors popcorn-desktop's
         * tv.js: "popularity" is deliberately sent as the API default "seeds"
         * (verified live: both produce identical ordering).
         */
        fun toButterShowSort(sortBy: String): String = when (sortBy.lowercase()) {
            "trending"   -> "trending"
            "popularity" -> "seeds"
            "updated"    -> "updated"
            "rating"     -> "rating"
            "year"       -> "year"
            else         -> "trending"
        }
    }

    // Rotate through mirrors on failure — same semantics as popcorn-desktop. The server list is
    // read live from user prefs (with built-in defaults) so dead mirrors can be swapped in-app;
    // the rotation is rebuilt only when the list changes, preserving sticky-server behaviour.
    private var cachedServers: List<String>? = null
    private var cachedRotation: ServerRotation? = null
    private val rotationMutex = Mutex()

    private suspend fun rotation(): ServerRotation {
        val servers = sourcePrefs.getShowServers()
        return rotationMutex.withLock {
            if (servers != cachedServers || cachedRotation == null) {
                cachedServers = servers
                cachedRotation = ServerRotation(servers)
            }
            cachedRotation!!
        }
    }

    // ── Browse (popcorn-ru mirrors) ───────────────────────────────────────────

    /**
     * Returns a page of shows (or anime) from the popcorn-ru mirrors.
     *
     * Genre is only meaningful for shows — the anime catalog has no genre
     * filter (matching popcorn-desktop). Search uses the same endpoint via
     * the `keywords` param.
     */
    suspend fun listShows(filter: ShowFilter): List<ShowDto> = rotation().withRotation { base ->
        client.get("${base}shows/${filter.page}") {
            expectSuccess = true
            parameter("sort", toButterShowSort(filter.sortBy))
            parameter("order", filter.order)
            parameter("limit", PAGE_SIZE)
            if (filter.type == ContentType.ANIME) {
                parameter("anime", 1)
            } else if (filter.genre != "All Genre") {
                parameter("genre", filter.genre.lowercase())
            }
            if (filter.keywords.isNotBlank()) parameter("keywords", filter.keywords.trim())
        }.body()
    }

    /**
     * Full show detail (episodes + embedded torrents) from the popcorn-ru
     * mirrors, or null if they don't have the show.
     */
    suspend fun getButterShowDetail(imdbId: String): ShowDto? = rotation().withRotation { base ->
        withTimeoutOrNull(DETAIL_SERVER_TIMEOUT_MS) {
            val response = client.get("${base}show/$imdbId")
            when {
                // The mirrors share one catalogue, so this answer needs no second opinion.
                response.status == HttpStatusCode.NotFound -> ServerAnswer(null)
                response.status.isSuccess() -> ServerAnswer(response.body())
                else -> throw IOException("$base answered ${response.status}")
            }
        } ?: throw IOException("$base timed out")
    }.show

    private class ServerAnswer(val show: ShowDto?)

    // ── Detail (TVMaze + EZTV) ────────────────────────────────────────────────

    /** The full show record from TVMaze, with episodes embedded. */
    suspend fun getShowDetail(imdbId: String): TvMazeShowDto = lookupShow(imdbId)

    /**
     * Passes a show's EZTV torrents to [onPage] page by page, as later pages may fail.
     * Throws if EZTV can't be reached.
     */
    suspend fun fetchEztvTorrents(imdbId: String, onPage: (List<EztvTorrentDto>) -> Unit) {
        // EZTV expects a numeric IMDB ID without leading zeros
        val numericId = imdbId.removePrefix("tt").trimStart('0').ifBlank { "0" }
        for (page in 1..EZTV_MAX_PAGES) {
            val torrents = client.get("$EZTV/api/get-torrents") {
                expectSuccess = true
                parameter("imdb_id", numericId)
                parameter("limit",   EZTV_PAGE_LIMIT)
                parameter("page",    page)
            }.body<EztvResponse>().torrents
            onPage(torrents)
            if (torrents.size < EZTV_PAGE_LIMIT) break
        }
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private suspend fun lookupShow(imdbId: String): TvMazeShowDto {
        val base: TvMazeShowDto = if (imdbId.startsWith("tvmaze:")) {
            // Synthetic ID from an old build's TVMaze browse (kept for legacy library items)
            val tvId = imdbId.removePrefix("tvmaze:")
            client.get("$TVMAZE/shows/$tvId").body()
        } else {
            client.get("$TVMAZE/lookup/shows") { parameter("imdb", imdbId) }.body()
        }
        // Re-fetch with episodes embedded (the lookup endpoint doesn't embed them)
        return client.get("$TVMAZE/shows/${base.id}") {
            parameter("embed", "episodes")
        }.body()
    }
}
