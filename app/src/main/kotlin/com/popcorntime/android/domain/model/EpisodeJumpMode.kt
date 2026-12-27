package com.popcorntime.android.domain.model

/** Which episode a show's detail page opens at. */
enum class EpisodeJumpMode {
    /** The episode after the last watched one. */
    NEXT,

    /** The earliest episode not yet watched, even if later ones were. */
    FIRST_UNWATCHED;

    companion object {
        fun fromKey(key: String?): EpisodeJumpMode = entries.firstOrNull { it.name == key } ?: NEXT
    }
}
