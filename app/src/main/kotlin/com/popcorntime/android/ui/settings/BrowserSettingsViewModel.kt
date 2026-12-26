package com.popcorntime.android.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.popcorntime.android.data.preferences.BrowserPrefsStore
import com.popcorntime.android.domain.model.ContentRating
import com.popcorntime.android.domain.model.EpisodeJumpMode
import com.popcorntime.android.domain.model.WatchedDisplay
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BrowserSettingsUiState(
    val watchedMovies: WatchedDisplay,
    val watchedShows: WatchedDisplay,
    /** Null means no limit. */
    val maxContentRating: ContentRating?,
    val episodeJumpMode: EpisodeJumpMode,
)

@HiltViewModel
class BrowserSettingsViewModel @Inject constructor(
    private val prefs: BrowserPrefsStore,
) : ViewModel() {

    /** Null until the stored settings are read. */
    val uiState: StateFlow<BrowserSettingsUiState?> = combine(
        prefs.watchedDisplayMovies,
        prefs.watchedDisplayShows,
        prefs.maxContentRating,
        prefs.episodeJumpMode,
        ::BrowserSettingsUiState,
    ).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setWatchedMovies(display: WatchedDisplay) {
        viewModelScope.launch { prefs.setWatchedDisplayMovies(display) }
    }

    fun setWatchedShows(display: WatchedDisplay) {
        viewModelScope.launch { prefs.setWatchedDisplayShows(display) }
    }

    fun setMaxContentRating(rating: ContentRating?) {
        viewModelScope.launch { prefs.setMaxContentRating(rating) }
    }

    fun setEpisodeJumpMode(mode: EpisodeJumpMode) {
        viewModelScope.launch { prefs.setEpisodeJumpMode(mode) }
    }
}
