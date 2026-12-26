package com.popcorntime.android.domain.model

/** The user's display rules, applied on the device to titles that are already loaded. */
data class BrowseVisibility(
    val watchedIds: Set<String> = emptySet(),
    val watchedDisplay: WatchedDisplay = WatchedDisplay.FADE,
    /** Null means no limit. */
    val maxContentRating: ContentRating? = null,
    /** On the 0-10 scale; 0 means any. The Butter API has no parameter for it. */
    val minimumRating: Int = 0,
) {
    /** Watched titles that stay visible but dimmed. */
    val fadedIds: Set<String>
        get() = if (watchedDisplay == WatchedDisplay.FADE) watchedIds else emptySet()

    fun allows(movie: Movie): Boolean =
        allowsWatched(movie.imdbId) && allowsRating(movie) && allowsCertification(movie.certification)

    /** Show data has no age rating, so [maxContentRating] does not apply. */
    fun allows(show: Show): Boolean =
        allowsWatched(show.imdbId) && show.rating >= minimumRating

    /** Jackett never supplies a rating, so filtering on it would hide every result. */
    private fun allowsRating(movie: Movie): Boolean =
        movie.isFromJackett || movie.rating >= minimumRating

    private fun allowsWatched(imdbId: String): Boolean =
        watchedDisplay != WatchedDisplay.HIDE || imdbId !in watchedIds

    /** With a limit set, a movie of unknown rating is left out: it could be anything. */
    private fun allowsCertification(certification: String): Boolean {
        val max = maxContentRating ?: return true
        val rating = ContentRating.parse(certification) ?: return false
        return rating <= max
    }
}
