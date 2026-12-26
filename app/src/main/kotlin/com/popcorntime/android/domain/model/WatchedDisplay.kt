package com.popcorntime.android.domain.model

/** How titles the user has watched appear in the browse grids. */
enum class WatchedDisplay {
    /** No different from any other title. */
    SHOW,

    /** Visible but dimmed. */
    FADE,

    /** Left out of the grid. */
    HIDE;

    companion object {
        /**
         * Resolves the stored choice. Before this setting existed there was only a
         * "hide watched" boolean and watched titles were always dimmed, so without a
         * valid stored choice a legacy `true` means [HIDE] and anything else [FADE].
         */
        fun resolve(storedKey: String?, legacyHide: Boolean?): WatchedDisplay =
            entries.firstOrNull { it.name == storedKey }
                ?: if (legacyHide == true) HIDE else FADE
    }
}
