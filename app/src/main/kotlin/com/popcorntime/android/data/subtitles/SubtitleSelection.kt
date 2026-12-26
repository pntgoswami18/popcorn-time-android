package com.popcorntime.android.data.subtitles

import androidx.media3.common.MimeTypes

/**
 * Picks at most [max] of [subtitles] (sorted best first), sharing the slots between
 * [preferredLanguages] so that a popular language cannot crowd out a rarer one. The result is
 * grouped in preference order; within a language the incoming order is kept.
 */
internal fun limitSubtitles(
    subtitles: List<Subtitle>,
    preferredLanguages: List<String>,
    max: Int,
): List<Subtitle> {
    val groups = subtitles
        .groupBy { sub ->
            preferredLanguages.indexOfFirst { matchesLanguage(sub.language, it) }
                .let { if (it == -1) preferredLanguages.size else it }
        }
        .toSortedMap()
        .values
    val quota = IntArray(groups.size)
    var left = minOf(max, subtitles.size)
    while (left > 0) {
        groups.forEachIndexed { i, group ->
            if (left > 0 && quota[i] < group.size) {
                quota[i]++
                left--
            }
        }
    }
    return groups.flatMapIndexed { i, group -> group.take(quota[i]) }
}

/** The first subtitle in the user's most preferred available language, or null when none match. */
internal fun chooseSubtitle(
    subtitles: List<Subtitle>,
    preferredLanguages: List<String>,
): Subtitle? = preferredLanguages.firstNotNullOfOrNull { language ->
    subtitles.firstOrNull { matchesLanguage(it.language, language) }
}

/**
 * Subtitle MIME type from the first of [names] (file names or URLs) with a known extension.
 * Falls back to SubRip, which is what OpenSubtitles serves by default.
 */
internal fun subtitleMimeType(vararg names: String?): String =
    names.firstNotNullOfOrNull { name ->
        when (name?.substringBefore('?')?.substringBefore('#')?.substringAfterLast('.', "")?.lowercase()) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "vtt", "webvtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
            else -> null
        }
    } ?: MimeTypes.APPLICATION_SUBRIP
