package com.popcorntime.android.data.subtitles

private val IMDB_ID = Regex("tt0*(\\d+)")

/** Base codes that OpenSubtitles only knows by their regional variants. */
private val REGIONAL_VARIANTS = mapOf(
    "pt" to listOf("pt-br", "pt-pt"),
    "zh" to listOf("zh-cn", "zh-tw"),
)

/** True when [language] is [preferred] or one of its regional variants ("pt-BR" matches "pt"). */
internal fun matchesLanguage(language: String, preferred: String): Boolean =
    language.equals(preferred, ignoreCase = true) ||
        language.startsWith("$preferred-", ignoreCase = true)

/**
 * Query parameters for the OpenSubtitles REST v1 `/subtitles` search, or null when [imdbId]
 * is not a real IMDb ID (`jackett:`/`tvmaze:` prefixed, or a mirror's own numeric anime ID,
 * which would match an unrelated title).
 *
 * [imdbId] is the show's ID for episodes. An episode needs both a season and an episode number;
 * null or negative values mean "not an episode", while season 0 (specials) is valid.
 *
 * OpenSubtitles redirects requests that are not in its canonical form, so IDs have no leading
 * zeros, codes are lowercase and everything is in alphabetical order.
 */
internal fun subtitleSearchParameters(
    imdbId: String,
    season: Int?,
    episode: Int?,
    languages: List<String>,
): Map<String, String>? {
    val numericId = IMDB_ID.matchEntire(imdbId)?.groupValues?.get(1) ?: return null
    val params = sortedMapOf(
        "order_by" to "download_count",
        "order_direction" to "desc",
    )
    if (season != null && season >= 0 && episode != null && episode >= 0) {
        params["parent_imdb_id"] = numericId
        params["season_number"] = season.toString()
        params["episode_number"] = episode.toString()
    } else {
        params["imdb_id"] = numericId
    }
    val codes = languages
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .flatMap { listOf(it) + REGIONAL_VARIANTS[it].orEmpty() }
        .distinct()
        .sorted()
    if (codes.isNotEmpty()) params["languages"] = codes.joinToString(",")
    return params
}
