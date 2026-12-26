package com.popcorntime.android.ui.player

import com.popcorntime.android.data.subtitles.Subtitle
import com.popcorntime.android.data.subtitles.chooseSubtitle
import com.popcorntime.android.data.subtitles.subtitleMimeType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What kind of text track the player should show. */
enum class TextTrackChoice {
    /** Nothing chosen yet: the player falls back to the video's default text track, if any. */
    UNSET,

    /** The user turned subtitles off, default tracks of the video included. */
    OFF,

    /** A track of the video, picked in the player's own menu. */
    EMBEDDED,

    /** The file at [SubtitleSessionState.url]. */
    EXTERNAL,
}

data class SubtitleSessionState(
    val subtitles: List<Subtitle> = emptyList(),
    val isLoading: Boolean = false,
    /** What the user sees as chosen; its [url] may still be on the way. */
    val selected: Subtitle? = null,
    /**
     * The subtitle file the player should load, or null for none. It stays loaded when the user
     * picks another track in the player's own menu; [textTrack] says whether it is shown.
     */
    val url: String? = null,
    val mimeType: String? = null,
    val textTrack: TextTrackChoice = TextTrackChoice.UNSET,
    /** Incremented each time a choice made in the app (a subtitle or "none") is applied. */
    val revision: Int = 0,
    val loadFailed: Boolean = false,
)

/**
 * Subtitle state for the item being played: search results, the selected subtitle and the
 * file to show. Free of Android types so the races between searching, auto-selecting and the
 * user choosing can be unit-tested. Not thread-safe: call it from [scope]'s (main) thread.
 *
 * @param now current time in milliseconds.
 * @param autoSelectLanguages preferred languages in order, or null when auto-select is off.
 */
class SubtitleSession(
    private val scope: CoroutineScope,
    private val search: suspend (imdbId: String, season: Int?, episode: Int?) -> List<Subtitle>,
    private val fetchUrl: suspend (fileId: Int) -> String?,
    private val autoSelectLanguages: suspend () -> List<String>?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Download(val url: String, val mimeType: String, val expiresAt: Long)

    private val _state = MutableStateFlow(SubtitleSessionState())
    val state: StateFlow<SubtitleSessionState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var applyJob: Job? = null

    /** The subtitle that [SubtitleSessionState.url] belongs to. */
    private var applied: Subtitle? = null

    /**
     * Downloads of this item by file ID, finished or in flight. Each one counts towards the
     * user's daily quota as soon as it is requested, so they outlive a change of selection.
     */
    private val downloads = mutableMapOf<Int, Deferred<Download?>>()

    /** Once the user has chosen anything, "none" included, auto-select stays out of the way. */
    private var userHasChosen = false

    /** Starts over for a new item, dropping whatever was selected or in flight for the last one. */
    fun load(imdbId: String, season: Int?, episode: Int?) {
        searchJob?.cancel()
        applyJob?.cancel()
        downloads.values.forEach { it.cancel() }
        downloads.clear()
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
            _state.update {
                it.copy(
                    selected = null,
                    url = null,
                    mimeType = null,
                    textTrack = TextTrackChoice.OFF,
                    revision = it.revision + 1,
                    loadFailed = false,
                )
            }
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

    /**
     * The user chose a track (or turned text off) in the player's own menu. A subtitle file that
     * is no longer shown stays loaded, so that picking it again needs no download.
     */
    fun onTrackChosenInPlayer(choice: TextTrackChoice) {
        userHasChosen = true
        applyJob?.cancel()
        _state.update { it.copy(textTrack = choice, selected = shownWith(choice)) }
    }

    fun dismissError() {
        _state.update { it.copy(loadFailed = false) }
    }

    private fun applyOnline(subtitle: Subtitle) = apply(subtitle) {
        if (subtitle == applied) {
            // Already loaded by the player, so it doesn't matter whether the link has expired.
            _state.value.url?.let { it to _state.value.mimeType }
        } else {
            download(subtitle)?.let { it.url to it.mimeType }
        }
    }

    private suspend fun download(subtitle: Subtitle): Download? {
        downloads[subtitle.fileId]?.let { earlier ->
            val inFlight = earlier.isActive
            val result = earlier.await()
            if (inFlight || (result != null && now() < result.expiresAt)) return result
        }
        val download = scope.async {
            val url = fetchUrl(subtitle.fileId) ?: return@async null
            Download(url, subtitleMimeType(url, subtitle.fileName), now() + LINK_LIFETIME_MS)
        }
        downloads[subtitle.fileId] = download
        return download.await()
    }

    private fun shownWith(choice: TextTrackChoice): Subtitle? =
        applied.takeIf { choice == TextTrackChoice.EXTERNAL }

    /**
     * Resolves and shows [subtitle]. What was shown before stays on screen until then, and is
     * selected again when resolving fails.
     */
    private fun apply(subtitle: Subtitle, resolve: suspend () -> Pair<String, String?>?) {
        applyJob?.cancel()
        _state.update { it.copy(selected = subtitle, loadFailed = false) }
        applyJob = scope.launch {
            val resolved = resolve()
            ensureActive()
            if (resolved == null) {
                _state.update { it.copy(selected = shownWith(it.textTrack), loadFailed = true) }
                return@launch
            }
            applied = subtitle
            _state.update {
                it.copy(
                    url = resolved.first,
                    mimeType = resolved.second,
                    textTrack = TextTrackChoice.EXTERNAL,
                    revision = it.revision + 1,
                )
            }
        }
    }

    private companion object {
        /** OpenSubtitles download links work for three hours; leave a margin. */
        const val LINK_LIFETIME_MS = 2 * 60 * 60 * 1000L
    }
}
