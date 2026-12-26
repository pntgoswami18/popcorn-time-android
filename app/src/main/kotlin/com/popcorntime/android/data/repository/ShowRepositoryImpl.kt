package com.popcorntime.android.data.repository

import com.popcorntime.android.data.api.JackettApiService
import com.popcorntime.android.data.api.NyaaApiService
import com.popcorntime.android.data.api.ShowApiService
import com.popcorntime.android.data.api.ShowDetailResult
import com.popcorntime.android.data.api.dto.EztvTorrentDto
import com.popcorntime.android.data.api.dto.TvMazeEpisodeDto
import com.popcorntime.android.data.api.toDetailDomain
import com.popcorntime.android.data.api.toEpisodeTorrent
import com.popcorntime.android.data.api.toSummaryDomain
import com.popcorntime.android.data.db.dao.BookmarkedDao
import com.popcorntime.android.data.db.dao.WatchedDao
import com.popcorntime.android.data.db.entity.BookmarkedEntity
import com.popcorntime.android.data.db.entity.WatchedEntity
import com.popcorntime.android.data.sources.TorrentSourcePrefs
import com.popcorntime.android.domain.model.ContentType
import com.popcorntime.android.domain.model.Episode
import com.popcorntime.android.domain.model.EpisodeTorrent
import com.popcorntime.android.domain.model.Show
import com.popcorntime.android.domain.model.ShowFilter
import com.popcorntime.android.domain.model.TorrentSource
import com.popcorntime.android.domain.repository.ShowRepository
import io.ktor.client.plugins.ClientRequestException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ShowRepositoryImpl @Inject constructor(
    private val api: ShowApiService,
    private val watchedDao: WatchedDao,
    private val bookmarkedDao: BookmarkedDao,
    private val sourcePrefs: TorrentSourcePrefs,
    private val jackettApi: JackettApiService,
    private val nyaaApi: NyaaApiService,
) : ShowRepository {

    override suspend fun getShows(filter: ShowFilter): Result<List<Show>> {
        return try {
            val isAnime = filter.type == ContentType.ANIME
            Result.success(api.listShows(filter).map { it.toSummaryDomain(isAnime) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: ClientRequestException) {
            // Mirrors answer 404 for a page past the end of the catalogue.
            if (e.response.status == HttpStatusCode.NotFound) Result.success(emptyList())
            else Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getShowDetail(imdbId: String, type: ContentType): Result<Show> {
        return try {
            val result = api.getShowDetail(imdbId)
            if (sourcePrefs.getShowSource() == TorrentSource.JACKETT) {
                val baseUrl = sourcePrefs.getJackettUrl()
                val apiKey = sourcePrefs.getJackettApiKey()
                if (baseUrl.isNotBlank() && apiKey.isNotBlank()) {
                    val jackettResults = try {
                        withTimeout(15_000L) {
                            jackettApi.searchShows(
                                query = result.show.name,
                                season = null,
                                episode = null,
                                apiKey = apiKey,
                                baseUrl = baseUrl,
                            )
                        }
                    } catch (e: TimeoutCancellationException) {
                        Timber.w("ShowRepositoryImpl: Jackett show search timed out, falling back to EZTV")
                        emptyList()
                    }
                    if (jackettResults.isNotEmpty()) {
                        val sePattern = Regex("S(\\d{2})E(\\d{2})", RegexOption.IGNORE_CASE)
                        val jackettIndex = mutableMapOf<Int, MutableMap<Int, MutableMap<String, EpisodeTorrent>>>()
                        for (dto in jackettResults) {
                            val match = sePattern.find(dto.title) ?: continue
                            val season = match.groupValues[1].toIntOrNull() ?: continue
                            val episode = match.groupValues[2].toIntOrNull() ?: continue
                            val quality = dto.title.lowercase().let { t ->
                                when {
                                    "2160p" in t || "4k" in t || "uhd" in t -> "2160p"
                                    "1080p" in t -> "1080p"
                                    "720p" in t -> "720p"
                                    "480p" in t -> "480p"
                                    else -> "720p"
                                }
                            }
                            val ep = dto.toEpisodeTorrent()
                            val byQuality = jackettIndex.getOrPut(season) { mutableMapOf() }.getOrPut(episode) { mutableMapOf() }
                            val existing = byQuality[quality]
                            if (existing == null || ep.seeds > existing.seeds) {
                                byQuality[quality] = ep
                            }
                        }
                        // For non-anime shows, Jackett is sufficient; return early.
                        if (type != ContentType.ANIME) {
                            return Result.success(result.toDomain(jackettIndex))
                        }
                        // For anime, also run Nyaa and merge (Jackett may miss fansubs).
                        val nyaaIndex = try {
                            withTimeout(20_000L) { nyaaApi.fetchTorrentIndex(result.show.name) }
                        } catch (e: TimeoutCancellationException) {
                            Timber.w("ShowRepositoryImpl: Nyaa fetch timed out for ${result.show.name}")
                            emptyMap()
                        }
                        val merged = if (nyaaIndex.isNotEmpty()) mergeTorrentIndexes(jackettIndex, nyaaIndex) else jackettIndex
                        return Result.success(result.toDomain(merged))
                    }
                }
            }
            // For anime, supplement EZTV (which has poor anime coverage) with Nyaa.
            if (type == ContentType.ANIME) {
                val nyaaIndex = try {
                    withTimeout(20_000L) { nyaaApi.fetchTorrentIndex(result.show.name) }
                } catch (e: TimeoutCancellationException) {
                    Timber.w("ShowRepositoryImpl: Nyaa fetch timed out for ${result.show.name}")
                    emptyMap()
                }
                if (nyaaIndex.isNotEmpty()) {
                    // Merge Nyaa on top of EZTV: prefer whichever has more seeds per slot.
                    val eztvIndex = buildTorrentIndex(result.eztvTorrents)
                    val merged = mergeTorrentIndexes(eztvIndex, nyaaIndex)
                    return Result.success(result.toDomain(merged))
                }
            }
            Result.success(result.toDomain())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // TVMaze doesn't know this show (mostly deep-catalog anime from the
            // popcorn browse) — fall back to the mirrors' own detail endpoint,
            // which carries episodes with embedded torrents (no thumbnails).
            Timber.w(e, "ShowRepositoryImpl: TVMaze detail failed for $imdbId, trying popcorn mirrors")
            try {
                Result.success(api.getButterShowDetail(imdbId).toDetailDomain(type == ContentType.ANIME))
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                Result.failure(e2)
            }
        }
    }

    override fun observeWatched(): Flow<Set<String>> =
        watchedDao.observeAll().map { it.toSet() }

    override fun observeBookmarked(): Flow<Set<String>> =
        bookmarkedDao.observeAll().map { it.toSet() }

    override suspend fun toggleWatched(imdbId: String) {
        if (watchedDao.isWatched(imdbId)) watchedDao.delete(imdbId)
        else watchedDao.insert(WatchedEntity(imdbId))
    }

    override suspend fun toggleBookmarked(imdbId: String) {
        if (bookmarkedDao.isBookmarked(imdbId)) bookmarkedDao.delete(imdbId)
        else bookmarkedDao.insert(BookmarkedEntity(imdbId))
    }
}

// ── Mappers ───────────────────────────────────────────────────────────────────

/** Full detail mapping including EZTV episode torrents (or a pre-built index from Jackett). */
private fun ShowDetailResult.toDomain(
    overrideTorrentIndex: Map<Int, Map<Int, Map<String, EpisodeTorrent>>>? = null,
): Show {
    val tvMazeShow = show
    val imdbId = tvMazeShow.externals?.imdb ?: "tvmaze:${tvMazeShow.id}"

    // season → episode → quality → best-seed EztvTorrentDto
    val torrentIndex = overrideTorrentIndex ?: buildTorrentIndex(eztvTorrents)

    val episodes = tvMazeShow.embedded?.episodes.orEmpty()
        .filter { it.number != null }           // skip unnumbered specials
        .map { ep -> ep.toDomain(torrentIndex) }

    return Show(
        imdbId     = imdbId,
        tvdbId     = tvMazeShow.externals?.thetvdb?.toString() ?: "",
        title      = tvMazeShow.name,
        year       = tvMazeShow.premiered?.take(4) ?: "",
        slug       = tvMazeShow.name.slugify(),
        synopsis   = tvMazeShow.summary?.stripHtml() ?: "",
        runtime    = tvMazeShow.runtime?.toString() ?: tvMazeShow.averageRuntime?.toString() ?: "",
        country    = tvMazeShow.network?.country?.name ?: tvMazeShow.webChannel?.country?.name ?: "",
        network    = tvMazeShow.network?.name ?: tvMazeShow.webChannel?.name ?: "",
        airDay     = "",
        airTime    = "",
        status     = tvMazeShow.status,
        numSeasons = episodes.maxOfOrNull { it.season } ?: 0,
        rating     = tvMazeShow.rating.average ?: 0.0,
        genres     = tvMazeShow.genres,
        posterUrl  = tvMazeShow.image?.original ?: tvMazeShow.image?.medium ?: "",
        backdropUrl = tvMazeShow.image?.original ?: "",
        bannerUrl  = tvMazeShow.image?.medium ?: "",
        episodes   = episodes,
    )
}

private fun TvMazeEpisodeDto.toDomain(
    torrentIndex: Map<Int, Map<Int, Map<String, EpisodeTorrent>>>,
): Episode {
    val epNum = number ?: 0
    val epTorrents = torrentIndex[season]?.get(epNum) ?: emptyMap()
    return Episode(
        tvdbId       = id,
        season       = season,
        episode      = epNum,
        title        = name,
        overview     = summary?.stripHtml() ?: "",
        firstAired   = airdate.toUnixSeconds(),
        thumbnailUrl = image?.medium ?: image?.original ?: "",
        torrents     = epTorrents,
    )
}

/**
 * Builds a 3-level index: season → episode → quality → best-seeded EpisodeTorrent.
 * Quality is inferred from the EZTV filename (4K / 1080p / 720p / 480p / SD).
 */
private fun buildTorrentIndex(
    eztvTorrents: List<EztvTorrentDto>,
): Map<Int, Map<Int, Map<String, EpisodeTorrent>>> {
    // Accumulate best torrent per (season, episode, quality)
    val best = mutableMapOf<Triple<Int, Int, String>, EztvTorrentDto>()

    for (t in eztvTorrents) {
        val season  = t.season.toIntOrNull()  ?: continue
        val episode = t.episode.toIntOrNull() ?: continue
        val quality = t.filename.detectQuality()
        val key = Triple(season, episode, quality)
        if ((best[key]?.seeds ?: -1) < t.seeds) best[key] = t
    }

    // Restructure to season → episode → quality → EpisodeTorrent
    val result = mutableMapOf<Int, MutableMap<Int, MutableMap<String, EpisodeTorrent>>>()
    for ((key, t) in best) {
        val (season, episode, quality) = key
        result
            .getOrPut(season)  { mutableMapOf() }
            .getOrPut(episode) { mutableMapOf() }[quality] = EpisodeTorrent(
                url      = t.magnetUrl,
                seeds    = t.seeds,
                peers    = t.peers,
                provider = "EZTV",
            )
    }
    return result
}

/**
 * Merges two torrent indexes, keeping the higher-seeded entry per
 * (season, episode, quality) slot.
 */
private fun mergeTorrentIndexes(
    base: Map<Int, Map<Int, Map<String, EpisodeTorrent>>>,
    overlay: Map<Int, Map<Int, Map<String, EpisodeTorrent>>>,
): Map<Int, Map<Int, Map<String, EpisodeTorrent>>> {
    val result = mutableMapOf<Int, MutableMap<Int, MutableMap<String, EpisodeTorrent>>>()
    for ((season, byEp) in base) {
        for ((ep, byQ) in byEp) {
            for ((q, t) in byQ) {
                result.getOrPut(season) { mutableMapOf() }.getOrPut(ep) { mutableMapOf() }[q] = t
            }
        }
    }
    for ((season, byEp) in overlay) {
        for ((ep, byQ) in byEp) {
            for ((q, t) in byQ) {
                val existing = result.getOrPut(season) { mutableMapOf() }.getOrPut(ep) { mutableMapOf() }[q]
                if (existing == null || t.seeds > existing.seeds) {
                    result.getOrPut(season) { mutableMapOf() }.getOrPut(ep) { mutableMapOf() }[q] = t
                }
            }
        }
    }
    return result
}

// ── String utilities ──────────────────────────────────────────────────────────

private fun String.stripHtml(): String =
    replace(Regex("<[^>]*>"), "").trim()

private fun String.slugify(): String =
    lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

/** Infer video quality from an EZTV filename. Matches Nyaa/Jackett quality keys. */
private fun String.detectQuality(): String {
    val fn = this.lowercase()
    return when {
        "2160p" in fn || "4k" in fn || "uhd" in fn -> "2160p"
        "1080p" in fn                               -> "1080p"
        "720p"  in fn                               -> "720p"
        "480p"  in fn                               -> "480p"
        else                                        -> "720p"
    }
}

private val AIRDATE_FORMAT = ThreadLocal.withInitial {
    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).also {
        it.timeZone = java.util.TimeZone.getTimeZone("UTC")
    }
}

/** Parse "YYYY-MM-DD" → Unix timestamp in seconds (0 on failure), always UTC. */
private fun String.toUnixSeconds(): Long {
    if (isBlank()) return 0L
    return try {
        AIRDATE_FORMAT.get()!!.parse(this)?.time?.div(1000) ?: 0L
    } catch (_: Exception) { 0L }
}
