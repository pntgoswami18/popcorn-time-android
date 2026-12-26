package com.popcorntime.android.ui.player

import com.popcorntime.android.data.subtitles.Subtitle
import com.popcorntime.android.data.subtitles.chooseSubtitle
import com.popcorntime.android.data.subtitles.subtitleMimeType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SubtitleSessionState(
    val subtitles: List<Subtitle> = emptyList(),
    val isLoading: Boolean = false,
    /** What the user sees as chosen; its [url] may still be on the way. */
    val selected: Subtitle? = null,
    /** The subtitle file the player should show, or null for none. */
    val url: String? = null,
    val mimeType: String? = null,
    /** Incremented each time a subtitle is applied, including re-applying the current one. */
    val revision: Int = 0,
    val loadFailed: Boolean = false,
)

/**
 * Subtitle state for the item being played: search results, the selected subtitle and the
 * file to show. Free of Android types so the races between searching, auto-selecting and the
 * user choosing can be unit-tested. Not thread-safe: call it from [scope]'s (main) thread.
 *
 * @param autoSelectLanguages preferred languages in order, or null when auto-select is off.
 */
class SubtitleSession(
    private val scope: CoroutineScope,
    private val search: suspend (imdbId: String, season: Int?, episode: Int?) -> List<Subtitle>,
    private val fetchUrl: suspend (fileId: Int) -> String?,
    private val autoSelectLanguages: suspend () -> List<String>?,
) {
    private val _state = MutableStateFlow(SubtitleSessionState())
    val state: StateFlow<SubtitleSessionState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var applyJob: Job? = null

    /** The subtitle that [SubtitleSessionState.url] belongs to. */
    private var applied: Subtitle? = null

    /** Once the user has chosen anything, "none" included, auto-select stays out of the way. */
    private var userHasChosen = false

    /** Starts over for a new item, dropping whatever was selected or in flight for the last one. */
    fun load(imdbId: String, season: Int?, episode: Int?) {
        searchJob?.cancel()
        applyJob?.cancel()
        applied = null
        userHasChosen = false
        _state.value = SubtitleSessionState(isLoading = true)
        searchJob = scope.launch {
            val results = search(imdbId, season, episode)
            ensureActive()
            _state.update { it.copy(subtitles = results, isLoading = false) }

            if (userHasChosen) return@launch
            val languages = autoSelectLanguages() ?: return@launch
            ensureActive()
            if (userHasChosen) return@launch
            chooseSubtitle(results, languages)?.let(::applyOnline)
        }
    }

    /** The user picked a search result, or "none" when [subtitle] is null. */
    fun select(subtitle: Subtitle?) {
        userHasChosen = true
        if (subtitle != null) {
            applyOnline(subtitle)
        } else {
            applyJob?.cancel()
            applied = null
            _state.update { it.copy(selected = null, url = null, mimeType = null, loadFailed = false) }
        }
    }

    /** The user picked a file; [subtitle]'s downloadUrl is its location. */
    fun selectFile(subtitle: Subtitle, resolveFileName: suspend () -> String?) {
        userHasChosen = true
        apply(subtitle) {
            val url = subtitle.downloadUrl
            url to subtitleMimeType(resolveFileName(), url)
        }
    }

    /** The user chose a track (or turned text off) in the player's own menu. */
    fun onTrackChosenInPlayer() {
        userHasChosen = true
        applyJob?.cancel()
        _state.update { it.copy(selected = applied) }
    }

    fun dismissError() {
        _state.update { it.copy(loadFailed = false) }
    }

    private fun applyOnline(subtitle: Subtitle) = apply(subtitle) {
        // Every download counts towards the user's daily quota, so don't repeat one.
        if (subtitle == applied) {
            _state.value.url?.let { it to _state.value.mimeType }
        } else {
            fetchUrl(subtitle.fileId)?.let { it to subtitleMimeType(it, subtitle.fileName) }
        }
    }

    /**
     * Resolves and shows [subtitle]. The previous one stays on screen until then, and stays
     * selected when resolving fails.
     */
    private fun apply(subtitle: Subtitle, resolve: suspend () -> Pair<String, String?>?) {
        applyJob?.cancel()
        _state.update { it.copy(selected = subtitle, loadFailed = false) }
        applyJob = scope.launch {
            val resolved = resolve()
            ensureActive()
            if (resolved == null) {
                _state.update { it.copy(selected = applied, loadFailed = true) }
                return@launch
            }
            applied = subtitle
            _state.update {
                it.copy(url = resolved.first, mimeType = resolved.second, revision = it.revision + 1)
            }
        }
    }
}
