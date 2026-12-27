package com.popcorntime.android.ui.player

import com.popcorntime.android.domain.model.Show

/** What the player shows about the current video, and tells other players. */
data class NowPlaying(val title: String, val subtitle: String? = null) {
    val fullTitle: String get() = listOfNotNull(title, subtitle).joinToString(" - ")
}

internal fun episodeNowPlaying(show: Show, season: Int?, episode: Int?): NowPlaying {
    val episodeTitle = show.episodes.firstOrNull { it.season == season && it.episode == episode }?.title
    val parts = listOfNotNull(episodeCode(season, episode), episodeTitle?.takeIf { it.isNotBlank() })
    return NowPlaying(show.title, parts.joinToString(" · ").ifEmpty { null })
}

/** For a queued item whose details this app has not loaded; its sender chose the title. */
internal fun queuedNowPlaying(title: String, imdbId: String, season: Int?, episode: Int?): NowPlaying {
    val code = episodeCode(season, episode)?.takeUnless { EPISODE_CODE.containsMatchIn(title) }
    return NowPlaying(title.ifBlank { imdbId }, code)
}

private fun episodeCode(season: Int?, episode: Int?): String? =
    if (season == null || episode == null) null
    else "S${season.toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"

private val EPISODE_CODE = Regex("""\bS\d+\s*E\d+""", RegexOption.IGNORE_CASE)
