package com.popcorntime.android.domain.model

/** The episode a part-watched show opens at. */
data class EpisodeJump(
    val season: Int,
    val episode: Int,
    /** False when the viewer is caught up and this is the last episode they watched. */
    val isUpNext: Boolean,
)

/** Library key under which a single watched episode is stored. */
fun episodeWatchedKey(showImdbId: String, episode: Episode): String =
    "${showImdbId}_s${episode.season}e${episode.episode}"

/**
 * Picks the episode to open the show at, or null if no regular episode has been watched
 * (a new viewer starts at the top of the page, see [openingSeason]).
 *
 * - Specials (season 0) are ignored unless the show has nothing else.
 * - Episodes that haven't aired are never "up next". Aired episodes without a torrent are:
 *   skipping them would make the viewer miss an episode without noticing.
 * - With nothing left to watch, both modes stay at the last watched episode.
 */
fun chooseEpisodeJump(
    showImdbId: String,
    episodes: List<Episode>,
    watchedKeys: Set<String>,
    mode: EpisodeJumpMode,
    nowSeconds: Long,
): EpisodeJump? {
    val ordered = episodes.withoutSpecials()
        .sortedWith(compareBy({ it.season }, { it.episode }))
    val isWatched = ordered.map { episodeWatchedKey(showImdbId, it) in watchedKeys }
    val lastWatched = isWatched.lastIndexOf(true)
    if (lastWatched == -1) return null

    val isReleased = releasedFlags(ordered, nowSeconds)
    val searchFrom = when (mode) {
        EpisodeJumpMode.NEXT -> lastWatched + 1
        EpisodeJumpMode.FIRST_UNWATCHED -> 0
    }
    val upNext = (searchFrom until ordered.size).firstOrNull { !isWatched[it] && isReleased[it] }
    val target = ordered[upNext ?: lastWatched]
    return EpisodeJump(target.season, target.episode, isUpNext = upNext != null)
}

/** Season a new viewer starts at: the first regular one, or specials if that's all there is. */
fun openingSeason(episodes: List<Episode>): Int =
    episodes.withoutSpecials().minOfOrNull { it.season } ?: 1

private fun List<Episode>.withoutSpecials(): List<Episode> =
    filter { it.season > 0 }.ifEmpty { this }

/**
 * An episode is out if it has a torrent or a past air date. One with neither (air date 0) is
 * taken as out only if a later episode is, or if the show carries no release info at all.
 */
private fun releasedFlags(ordered: List<Episode>, nowSeconds: Long): List<Boolean> {
    fun Episode.hasSource() = torrents.keys.any { it != "0" }
    val lastKnownRelease = ordered.indexOfLast { it.hasSource() || it.firstAired in 1..nowSeconds }
    val noReleaseInfo = lastKnownRelease == -1 && ordered.none { it.firstAired > 0 }
    return ordered.mapIndexed { index, episode ->
        when {
            episode.hasSource() -> true
            episode.firstAired > 0 -> episode.firstAired <= nowSeconds
            else -> noReleaseInfo || index < lastKnownRelease
        }
    }
}
