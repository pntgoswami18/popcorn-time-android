package com.popcorntime.android.domain.model

data class Show(
    val imdbId: String,
    val tvdbId: String,
    val title: String,
    val year: String,
    val slug: String,
    val synopsis: String,
    val runtime: String,
    val country: String,
    val network: String,
    val airDay: String,
    val airTime: String,
    val status: String,
    val numSeasons: Int,
    val rating: Double,
    val genres: List<String>,
    val posterUrl: String,
    val backdropUrl: String,
    val bannerUrl: String,
    val episodes: List<Episode>,
    val isWatched: Boolean = false,
    val isBookmarked: Boolean = false,
    val sourceStatus: SourceStatus = SourceStatus.LOADED,
)

/** Whether the places that list a show's torrents could be asked. */
enum class SourceStatus {
    /** All answered: an episode without torrents has none. */
    LOADED,
    /** Some answered: an episode without torrents may still have some. */
    PARTIAL,
    /** None answered. */
    FAILED,
}

data class Episode(
    val tvdbId: Int,
    val season: Int,
    val episode: Int,
    val title: String,
    val overview: String,
    val firstAired: Long,
    val thumbnailUrl: String,
    val torrents: Map<String, EpisodeTorrent>,  // quality -> torrent
)

data class EpisodeTorrent(
    val url: String,
    val seeds: Int,
    val peers: Int,
    val provider: String,
    /** The episode's file when [url] is a season pack, otherwise blank. */
    val file: String = "",
)

/** Groups episodes into seasons for the UI. */
data class Season(
    val number: Int,
    val episodes: List<Episode>,
)

fun Show.seasons(): List<Season> =
    episodes
        .groupBy { it.season }
        .map { (num, eps) -> Season(num, eps.sortedBy { it.episode }) }
        .sortedBy { it.number }

data class ShowFilter(
    val page: Int = 1,
    val genre: String = "All Genre",
    val sort: ShowSort = ShowSort.TRENDING,
    val direction: SortDirection = SortDirection.DESCENDING,
    val keywords: String = "",
    val type: ContentType = ContentType.SHOW,
)

/**
 * Sort options for shows and anime. [apiValue] is the Butter API's name for it;
 * like popcorn-desktop, popularity is sent as the API's default "seeds".
 */
enum class ShowSort(
    val apiValue: String,
    val defaultDirection: SortDirection = SortDirection.DESCENDING,
) {
    TRENDING("trending"),
    POPULARITY("seeds"),
    UPDATED("updated"),
    RATING("rating"),
    YEAR("year"),
    NAME("name", SortDirection.ASCENDING),
}

enum class ContentType { SHOW, ANIME }

/**
 * TV genres served by the popcorn-ru shows API (from its shows/stat endpoint).
 * Sent lowercase as the `genre=` param; the API matches case-insensitively.
 */
val SHOW_GENRES = listOf(
    "All Genre", "Action & Adventure", "Animation", "Comedy", "Crime",
    "Documentary", "Drama", "Family", "Kids", "Mystery", "News", "Reality",
    "Sci-Fi & Fantasy", "Soap", "Talk", "War & Politics", "Western",
)
