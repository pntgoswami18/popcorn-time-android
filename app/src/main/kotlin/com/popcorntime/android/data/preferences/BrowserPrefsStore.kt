package com.popcorntime.android.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.popcorntime.android.domain.model.ContentRating
import com.popcorntime.android.domain.model.EpisodeJumpMode
import com.popcorntime.android.domain.model.WatchedDisplay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class BrowserPrefsStore @Inject constructor(
    @Named("browserPrefsDataStore") private val prefs: DataStore<Preferences>,
) {
    // Legacy booleans, replaced by the WATCHED_DISPLAY_* keys. Only read as a fallback.
    private val HIDE_WATCHED_MOVIES = booleanPreferencesKey("hide_watched_movies")
    private val HIDE_WATCHED_SHOWS = booleanPreferencesKey("hide_watched_shows")

    private val WATCHED_DISPLAY_MOVIES = stringPreferencesKey("watched_display_movies")
    private val WATCHED_DISPLAY_SHOWS = stringPreferencesKey("watched_display_shows")
    private val MAX_CONTENT_RATING = stringPreferencesKey("max_content_rating")
    private val EPISODE_JUMP_MODE = stringPreferencesKey("episode_jump_mode")

    val watchedDisplayMovies: Flow<WatchedDisplay> =
        prefs.data.map { WatchedDisplay.resolve(it[WATCHED_DISPLAY_MOVIES], it[HIDE_WATCHED_MOVIES]) }

    /** Applies to both series and anime. */
    val watchedDisplayShows: Flow<WatchedDisplay> =
        prefs.data.map { WatchedDisplay.resolve(it[WATCHED_DISPLAY_SHOWS], it[HIDE_WATCHED_SHOWS]) }

    /** Highest movie age rating to show; null means no limit. */
    val maxContentRating: Flow<ContentRating?> =
        prefs.data.map { ContentRating.parse(it[MAX_CONTENT_RATING]) }

    val episodeJumpMode: Flow<EpisodeJumpMode> =
        prefs.data.map { EpisodeJumpMode.fromKey(it[EPISODE_JUMP_MODE]) }

    suspend fun setWatchedDisplayMovies(display: WatchedDisplay) {
        prefs.edit {
            it[WATCHED_DISPLAY_MOVIES] = display.name
            it.remove(HIDE_WATCHED_MOVIES)
        }
    }

    suspend fun setWatchedDisplayShows(display: WatchedDisplay) {
        prefs.edit {
            it[WATCHED_DISPLAY_SHOWS] = display.name
            it.remove(HIDE_WATCHED_SHOWS)
        }
    }

    suspend fun setMaxContentRating(rating: ContentRating?) {
        prefs.edit {
            if (rating == null) it.remove(MAX_CONTENT_RATING)
            else it[MAX_CONTENT_RATING] = rating.label
        }
    }

    suspend fun setEpisodeJumpMode(mode: EpisodeJumpMode) { prefs.edit { it[EPISODE_JUMP_MODE] = mode.name } }
}
