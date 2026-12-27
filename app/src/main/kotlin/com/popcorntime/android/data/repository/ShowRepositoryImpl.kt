package com.popcorntime.android.data.repository

import com.popcorntime.android.data.api.JackettApiService
import com.popcorntime.android.data.api.NyaaApiService
import com.popcorntime.android.data.api.ShowApiService
import com.popcorntime.android.data.api.dto.EztvTorrentDto
import com.popcorntime.android.data.api.dto.JackettResultDto
import com.popcorntime.android.data.api.dto.TvMazeEpisodeDto
import com.popcorntime.android.data.api.dto.TvMazeShowDto
import com.popcorntime.android.data.api.isNotFound
import com.popcorntime.android.data.api.toDetailDomain
import com.popcorntime.android.data.api.toEpisodeTorrent
import com.popcorntime.android.data.api.toSummaryDomain
import com.popcorntime.android.data.api.toTorrentIndex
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
import com.popcorntime.android.domain.model.SourceStatus
import com.popcorntime.android.domain.model.TorrentSource
import com.popcorntime.android.domain.repository.ShowRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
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

    private companion object {
        const val SERVERS_TIMEOUT_MS = 24_000L  // enough to get past two dead mirrors
        const val EZTV_TIMEOUT_MS = 15_000L
        const val NYAA_TIMEOUT_MS = 20_000L
        const val JACKETT_TIMEOUT_MS = 15_000L
        /** How long to wait for the other sources once one has delivered torrents. */
        const val SLOW_SOURCE_GRACE_MS = 3_000L
    }

    override suspend fun getShows(filter: ShowFilter): Result<List<Show>> {
        return try {
            val isAnime = filter.type == ContentType.ANIME
            Result.success(api.listShows(filter).map { it.toSummaryDomain(isAnime) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (filter.page > 1 && e.isNotFound()) Result.success(emptyList())
            else Result.failure(e)
        }
    }

    override suspend fun getShowDetail(imdbId: String, type: ContentType): Result<Show> {
        return try {
            val show = api.getShowDetail(imdbId)
            Result.success(show.toDomain(findShowTorrents(show, show.externals?.imdb ?: imdbId, type)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // TVMaze doesn't know this show (mostly deep-catalog anime from the
            // popcorn browse) — fall back to the mirrors' own detail endpoint,
            // which carries episodes with embedded torrents (no thumbnails).
            Timber.w(e, "ShowRepositoryImpl: TVMaze detail failed for $imdbId, trying popcorn mirrors")
            try {
                val show = api.getButterShowDetail(imdbId) ?: throw NoSuchElementException("Show not found")
                Result.success(show.toDetailDomain(type == ContentType.ANIME))
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                Result.failure(e2)
            }
        }
    }

    private suspend fun findShowTorrents(show: TvMazeShowDto, imdbId: String, type: ContentType): FoundTorrents {
        // Nyaa covers anime fansubs that the other sources lack.
        val nyaa = if (type == ContentType.ANIME) nyaaLookup(show.name) else null

        // Jackett, when it has results, replaces the built-in sources.
        val jackett = jackettLookup(show.name)
        if (jackett != null) {
            jackett.run()
            if (jackett.index.isNotEmpty()) {
                val anime = findTorrents(listOfNotNull(nyaa), NYAA_TIMEOUT_MS)
                return FoundTorrents(
                    index = mergeTorrentIndexes(jackett.index, anime.index),
                    status = if (anime.status == SourceStatus.LOADED) SourceStatus.LOADED else SourceStatus.PARTIAL,
                )
            }
        }

        val found = findTorrents(
            listOfNotNull(serverLookup(imdbId), eztvLookup(imdbId), nyaa),
            SLOW_SOURCE_GRACE_MS,
        )
        val isJackettMissing = jackett != null && jackett.isFailed
        return if (isJackettMissing && found.status == SourceStatus.LOADED) {
            found.copy(status = SourceStatus.PARTIAL)
        } else {
            found
        }
    }

    private fun serverLookup(imdbId: String) = imdbId.takeIf { it.startsWith("tt") }?.let {
        TorrentLookup("show servers", SERVERS_TIMEOUT_MS) { found ->
            found(api.getButterShowDetail(imdbId)?.toTorrentIndex().orEmpty())
        }
    }

    private fun eztvLookup(imdbId: String) = imdbId.takeIf { it.startsWith("tt") }?.let {
        TorrentLookup("EZTV", EZTV_TIMEOUT_MS) { found ->
            api.fetchEztvTorrents(imdbId) { page -> found(buildTorrentIndex(page)) }
        }
    }

    private fun nyaaLookup(title: String) = TorrentLookup("Nyaa", NYAA_TIMEOUT_MS) { found ->
        found(nyaaApi.fetchTorrentIndex(title))
    }

    /** Null unless Jackett is the chosen show source and is set up. */
    private suspend fun jackettLookup(title: String): TorrentLookup? {
        if (sourcePrefs.getShowSource() != TorrentSource.JACKETT) return null
        val baseUrl = sourcePrefs.getJackettUrl()
        val apiKey = sourcePrefs.getJackettApiKey()
        if (baseUrl.isBlank() || apiKey.isBlank()) return null
        return TorrentLookup("Jackett", JACKETT_TIMEOUT_MS) { found ->
            found(
                buildJackettIndex(
                    jackettApi.searchShows(
                        query = title,
                        season = null,
                        episode = null,
                        apiKey = apiKey,
                        baseUrl = baseUrl,
                    )
                )
            )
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

/** Full detail mapping: TVMaze metadata with the torrents found for its episodes. */
private fun TvMazeShowDto.toDomain(torrents: FoundTorrents): Show {
    val tvMazeShow = this
    val imdbId = tvMazeShow.externals?.imdb ?: "tvmaze:${tvMazeShow.id}"

    val episodes = tvMazeShow.embedded?.episodes.orEmpty()
        .filter { it.number != null }           // skip unnumbered specials
        .map { ep -> ep.toDomain(torrents.index) }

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
        sourceStatus = torrents.status,
    )
}

private fun TvMazeEpisodeDto.toDomain(
    torrentIndex: TorrentIndex,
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
): TorrentIndex {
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

/** Same index from Jackett results; season packs and unnumbered releases are skipped. */
private fun buildJackettIndex(results: List<JackettResultDto>): TorrentIndex {
    val sePattern = Regex("S(\\d{2})E(\\d{2})", RegexOption.IGNORE_CASE)
    val index = mutableMapOf<Int, MutableMap<Int, MutableMap<String, EpisodeTorrent>>>()
    for (dto in results) {
        val match = sePattern.find(dto.title) ?: continue
        val season = match.groupValues[1].toIntOrNull() ?: continue
        val episode = match.groupValues[2].toIntOrNull() ?: continue
        val quality = dto.title.detectQuality()
        val torrent = dto.toEpisodeTorrent()
        val byQuality = index.getOrPut(season) { mutableMapOf() }.getOrPut(episode) { mutableMapOf() }
        val existing = byQuality[quality]
        if (existing == null || torrent.seeds > existing.seeds) byQuality[quality] = torrent
    }
    return index
}

// ── String utilities ──────────────────────────────────────────────────────────

private fun String.stripHtml(): String =
    replace(Regex("<[^>]*>"), "").trim()

private fun String.slugify(): String =
    lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

/** Infer video quality from an EZTV filename or Jackett title. Matches Nyaa's quality keys. */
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
