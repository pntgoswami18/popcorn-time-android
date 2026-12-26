package com.popcorntime.android.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.popcorntime.android.data.sources.TorrentSourcePrefs
import com.popcorntime.android.domain.model.TorrentSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SourceSettingsUiState(
    val movieSource: TorrentSource = TorrentSource.YTS,
    val showSource: TorrentSource = TorrentSource.EZTV,
    val jackettUrl: String = "",
    val jackettApiKey: String = "",
    // Butter / popcorn-ru mirror overrides (empty = using built-in defaults).
    val movieServers: String = "",
    val showServers: String = "",
    val defaultMovieServers: String =
        TorrentSourcePrefs.formatServers(TorrentSourcePrefs.DEFAULT_MOVIE_SERVERS),
    val defaultShowServers: String =
        TorrentSourcePrefs.formatServers(TorrentSourcePrefs.DEFAULT_SHOW_SERVERS),
    val isSaved: Boolean = false,
)

@HiltViewModel
class SourceSettingsViewModel @Inject constructor(
    private val sourcePrefs: TorrentSourcePrefs,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SourceSettingsUiState())
    val uiState: StateFlow<SourceSettingsUiState> = _uiState.asStateFlow()

    private var savedResetJob: Job? = null

    init {
        viewModelScope.launch {
            val movieSource = sourcePrefs.getMovieSource()
            val showSource = sourcePrefs.getShowSource()
            val jackettUrl = sourcePrefs.getJackettUrl()
            val jackettApiKey = sourcePrefs.getJackettApiKey()
            val movieServers = sourcePrefs.getMovieServersRaw()
            val showServers = sourcePrefs.getShowServersRaw()
            _uiState.update {
                it.copy(
                    movieSource = movieSource,
                    showSource = showSource,
                    jackettUrl = jackettUrl,
                    jackettApiKey = jackettApiKey,
                    movieServers = movieServers,
                    showServers = showServers,
                )
            }
        }
    }

    fun setMovieSource(source: TorrentSource) {
        viewModelScope.launch {
            sourcePrefs.setMovieSource(source)
            _uiState.update { it.copy(movieSource = source, isSaved = false) }
        }
    }

    fun setShowSource(source: TorrentSource) {
        viewModelScope.launch {
            sourcePrefs.setShowSource(source)
            _uiState.update { it.copy(showSource = source, isSaved = false) }
        }
    }

    private fun flashSaved() {
        _uiState.update { it.copy(isSaved = true) }
        savedResetJob?.cancel()
        savedResetJob = viewModelScope.launch {
            delay(2_000)
            _uiState.update { it.copy(isSaved = false) }
        }
    }

    /** Save the Butter movie-mirror override (blank clears it → back to defaults). */
    fun saveMovieServers(raw: String) {
        viewModelScope.launch {
            sourcePrefs.saveMovieServers(raw)
            _uiState.update { it.copy(movieServers = sourcePrefs.getMovieServersRaw()) }
            flashSaved()
        }
    }

    /** Save the Butter show/anime-mirror override (blank clears it → back to defaults). */
    fun saveShowServers(raw: String) {
        viewModelScope.launch {
            sourcePrefs.saveShowServers(raw)
            _uiState.update { it.copy(showServers = sourcePrefs.getShowServersRaw()) }
            flashSaved()
        }
    }

    fun saveJackettConfig(url: String, apiKey: String) {
        viewModelScope.launch {
            sourcePrefs.saveJackettConfig(url, apiKey)
            _uiState.update { it.copy(jackettUrl = url, jackettApiKey = apiKey, isSaved = true) }
            savedResetJob?.cancel()
            savedResetJob = viewModelScope.launch {
                delay(2_000)
                _uiState.update { it.copy(isSaved = false) }
            }
        }
    }
}
