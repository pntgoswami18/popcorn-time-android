package com.popcorntime.android.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.popcorntime.android.data.subtitles.OsAuthService
import com.popcorntime.android.data.subtitles.OsLoginResult
import com.popcorntime.android.data.subtitles.OsTokenStore
import com.popcorntime.android.data.subtitles.SubtitleStyle
import com.popcorntime.android.data.subtitles.SubtitleStyleStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SubtitleSettingsUiState(
    val isLoggedIn: Boolean = false,
    val username: String = "",
    val allowedDownloads: Int = 0,
    val isLoading: Boolean = false,
    val error: String? = null,
    val preferredLanguages: List<String> = listOf("en"),
    val autoSelect: Boolean = false,
    /** Null until the user customises it: the system's caption style applies. */
    val style: SubtitleStyle? = null,
    /** The user's custom API key as stored in DataStore (empty = using build-time default). */
    val customApiKey: String = "",
)

@HiltViewModel
class SubtitleSettingsViewModel @Inject constructor(
    private val osAuthService: OsAuthService,
    private val osTokenStore: OsTokenStore,
    private val subtitleStyleStore: SubtitleStyleStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SubtitleSettingsUiState())
    val uiState: StateFlow<SubtitleSettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            // One-shot reads first to populate state before the Flow starts emitting
            val languages = osTokenStore.getPreferredLanguages()
            val autoSelect = osTokenStore.isAutoSelectEnabled()
            val style = subtitleStyleStore.observeStyle().first()
            val username = osTokenStore.getUsername() ?: ""
            val allowedDownloads = osTokenStore.getAllowedDownloads()
            val customApiKey = osTokenStore.getCustomApiKey() ?: ""
            _uiState.update {
                it.copy(
                    preferredLanguages = languages,
                    autoSelect = autoSelect,
                    style = style,
                    username = username,
                    allowedDownloads = allowedDownloads,
                    customApiKey = customApiKey,
                )
            }
            // Then collect the Flow — keeps this coroutine alive
            osTokenStore.isLoggedIn().collect { loggedIn ->
                _uiState.update { it.copy(isLoggedIn = loggedIn) }
            }
        }
    }

    fun login(username: String, password: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            when (val result = osAuthService.login(username.trim(), password)) {
                is OsLoginResult.Success -> {
                    osTokenStore.saveToken(
                        username = username.trim(),
                        token = result.token,
                        baseUrl = result.baseUrl,
                    )
                    osTokenStore.saveAllowedDownloads(result.allowedDownloads)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            username = username.trim(),
                            allowedDownloads = result.allowedDownloads,
                            error = null,
                        )
                    }
                }
                is OsLoginResult.Failure -> {
                    _uiState.update { it.copy(isLoading = false, error = result.reason) }
                }
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val token = osTokenStore.getToken()
            if (!token.isNullOrBlank()) {
                osAuthService.logout(token)
            }
            osTokenStore.clearToken()
            _uiState.update { it.copy(isLoading = false, username = "", allowedDownloads = 0) }
        }
    }

    fun saveLanguages(languages: List<String>) {
        // State first: the next tap builds on it and must not wait for the write.
        _uiState.update { it.copy(preferredLanguages = languages) }
        viewModelScope.launch { osTokenStore.savePreferredLanguages(languages) }
    }

    fun setAutoSelect(enabled: Boolean) {
        _uiState.update { it.copy(autoSelect = enabled) }
        viewModelScope.launch { osTokenStore.saveAutoSelectEnabled(enabled) }
    }

    fun setStyle(style: SubtitleStyle) {
        _uiState.update { it.copy(style = style) }
        viewModelScope.launch { subtitleStyleStore.saveStyle(style) }
    }

    fun saveCustomApiKey(key: String) {
        viewModelScope.launch {
            osTokenStore.saveCustomApiKey(key)
            _uiState.update { it.copy(customApiKey = key.trim()) }
        }
    }

    fun clearCustomApiKey() {
        viewModelScope.launch {
            osTokenStore.clearCustomApiKey()
            _uiState.update { it.copy(customApiKey = "") }
        }
    }
}
