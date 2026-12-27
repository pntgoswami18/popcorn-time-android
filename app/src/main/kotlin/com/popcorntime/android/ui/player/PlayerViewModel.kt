package com.popcorntime.android.ui.player

import android.content.Context
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.ui.AspectRatioFrameLayout
import com.popcorntime.android.R
import com.popcorntime.android.data.cast.CastManager
import com.popcorntime.android.data.cast.DlnaRenderer
import com.popcorntime.android.data.cast.KodiPrefsStore
import com.popcorntime.android.data.player.PlaybackPositionStore
import com.popcorntime.android.data.remote.PlaybackCommand
import com.popcorntime.android.data.remote.PlaybackController
import com.popcorntime.android.data.remote.PlaybackQueue
import com.popcorntime.android.data.subtitles.OsTokenStore
import com.popcorntime.android.data.subtitles.Subtitle
import com.popcorntime.android.data.subtitles.SubtitleService
import com.popcorntime.android.data.subtitles.SubtitleStyle
import com.popcorntime.android.data.subtitles.SubtitleStyleStore
import com.popcorntime.android.data.torrent.TorrentEngine
import com.popcorntime.android.data.torrent.TorrentOwner
import com.popcorntime.android.data.torrent.TorrentSession
import com.popcorntime.android.data.trakt.TraktScrobbleService
import com.popcorntime.android.domain.model.CastState
import com.popcorntime.android.domain.model.ContentType
import com.popcorntime.android.domain.model.LibraryContentType
import com.popcorntime.android.domain.model.LibraryItem
import com.popcorntime.android.domain.model.StreamState
import com.popcorntime.android.domain.model.Torrent
import com.popcorntime.android.domain.repository.LibraryRepository
import com.popcorntime.android.ui.movies.MovieCache
import com.popcorntime.android.ui.shows.ShowCache
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class PlayerUiState(
    val showSubtitlePicker: Boolean = false,
    val showCastSheet: Boolean = false,
    val castState: CastState = CastState.Idle,
    val dlnaRenderers: List<DlnaRenderer> = emptyList(),
    val kodiAddress: Pair<String, Int> = Pair("", 8080),
    val error: String? = null,
    val nowPlaying: NowPlaying = NowPlaying(""),
    /** The local file being played, or null when playing the torrent stream. */
    val streamUrl: String? = null,
    /** Changes when another item starts. Torrent streams all have the same URL, so that can't tell. */
    val itemKey: Int = 0,
)

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val torrentEngine: TorrentEngine,
    private val subtitleService: SubtitleService,
    private val osTokenStore: OsTokenStore,
    subtitleStyleStore: SubtitleStyleStore,
    private val libraryRepository: LibraryRepository,
    private val castManager: CastManager,
    private val kodiPrefsStore: KodiPrefsStore,
    private val playbackPositionStore: PlaybackPositionStore,
    private val traktScrobbleService: TraktScrobbleService,
    val playbackController: PlaybackController,
    val playbackQueue: PlaybackQueue,
    private val torrentSession: TorrentSession,
    @ApplicationContext private val context: Context,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val imdbId: String = savedStateHandle["imdbId"] ?: ""
    val quality: String = savedStateHandle["quality"] ?: ""
    val season: Int = savedStateHandle["season"] ?: -1
    val episode: Int = savedStateHandle["episode"] ?: -1
    val contentTypeStr: String = savedStateHandle["contentType"] ?: "movie"
    val localUri: String? = savedStateHandle["localUri"]

    // Mutable backing fields for the currently playing item (updated on queue advance)
    private var currentImdbId: String = imdbId
    private var currentQuality: String = quality
    private var currentSeason: Int? = if (season == -1) null else season
    private var currentEpisode: Int? = if (episode == -1) null else episode
    private var currentContentType: LibraryContentType = when (contentTypeStr) {
        "show" -> LibraryContentType.SHOW
        "anime" -> LibraryContentType.ANIME
        else -> LibraryContentType.MOVIE
    }

    val streamState: StateFlow<StreamState> = torrentEngine.state

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val subtitleSession = SubtitleSession(
        scope = viewModelScope,
        search = { id, season, episode -> subtitleService.searchSubtitles(id, season, episode) },
        fetchUrl = subtitleService::getDownloadUrl,
        autoSelectLanguages = {
            if (osTokenStore.isAutoSelectEnabled()) osTokenStore.getPreferredLanguages() else null
        },
    )
    val subtitleState: StateFlow<SubtitleSessionState> = subtitleSession.state

    val subtitleStyle: StateFlow<SubtitleStyle?> = subtitleStyleStore.observeStyle()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Auto-play countdown
    private val _countdownSeconds = MutableStateFlow<Int?>(null)
    val countdownSeconds: StateFlow<Int?> = _countdownSeconds.asStateFlow()
    private var countdownJob: Job? = null
    private var pendingNextItem: com.popcorntime.android.data.remote.QueueItem? = null

    // Aspect ratio / resize mode
    private val _resizeMode = MutableStateFlow(AspectRatioFrameLayout.RESIZE_MODE_FIT)
    val resizeMode: StateFlow<Int> = _resizeMode.asStateFlow()

    // Brightness
    private val _brightness = MutableStateFlow(-1f)
    val brightness: StateFlow<Float> = _brightness.asStateFlow()

    // Position save job
    private var positionSaveJob: Job? = null

    /** The torrent this player started, if any. Stays null when playing a local file. */
    private var torrentOwner: TorrentOwner? = null

    init {
        castManager.chromeCaster.registerSessionListener()
        if (localUri != null) {
            _uiState.update { it.copy(streamUrl = localUri) }
            showLocalFileName(android.net.Uri.parse(localUri))
        } else if (imdbId.isBlank()) {
            showError("Missing content identifier")
        } else {
            _uiState.update { it.copy(nowPlaying = nowPlaying(currentImdbId)) }
            playbackController.updatePosition(0L, 0L, false) // still holds the last player's
            startStream()
        }
        if (currentImdbId.isNotBlank()) loadSubtitles()
        viewModelScope.launch {
            kodiPrefsStore.observeAddress().collect { addr ->
                _uiState.update { it.copy(kodiAddress = addr) }
            }
        }
        viewModelScope.launch {
            castManager.castState.collect { cs ->
                _uiState.update { it.copy(castState = cs) }
                if (cs is CastState.Connected) {
                    // The other player needs the current stream, and only one of them may play.
                    cancelCountdown()
                    playbackController.sendCommand(PlaybackCommand.Pause)
                }
            }
        }
        // Stopped from the notification, or failed: the other player has nothing left to play.
        viewModelScope.launch {
            streamState.collect { if (it is StreamState.Error && isCasting()) castManager.disconnect() }
        }
        viewModelScope.launch {
            castManager.dlnaDiscovery.renderers.collect { renderers ->
                _uiState.update { it.copy(dlnaRenderers = renderers) }
            }
        }
        // Observe isPlaying for Trakt scrobbling
        viewModelScope.launch {
            playbackController.isPlaying
                .debounce(2_000L)
                .collect { playing ->
                    if (currentImdbId.isNotBlank()) {
                        val progress = currentProgress()
                        if (playing) {
                            runCatching { traktScrobbleService.scrobbleStart(currentImdbId, currentContentType, progress) }
                        } else {
                            runCatching { traktScrobbleService.scrobblePause(currentImdbId, currentContentType, progress) }
                        }
                    }
                }
        }
    }

    /** For errors of this player only; the engine may be busy with someone else's torrent. */
    private fun showError(message: String) {
        _uiState.update { it.copy(error = message) }
    }

    /** [queuedTitle] is only used for a title that was not opened in this app. */
    private fun nowPlaying(queuedTitle: String): NowPlaying {
        MovieCache.get(currentImdbId)?.let { return NowPlaying(it.title) }
        ShowCache.get(currentImdbId)?.let { return episodeNowPlaying(it, currentSeason, currentEpisode) }
        return queuedNowPlaying(queuedTitle, currentImdbId, currentSeason, currentEpisode)
    }

    private fun showLocalFileName(uri: android.net.Uri) {
        _uiState.update { it.copy(nowPlaying = NowPlaying(uri.lastPathSegment?.substringAfterLast('/').orEmpty())) }
        if (uri.scheme != "content") return
        viewModelScope.launch {
            val name = displayName(uri) ?: return@launch
            // The queue may have moved on in the meantime.
            _uiState.update { if (it.streamUrl == uri.toString()) it.copy(nowPlaying = NowPlaying(name)) else it }
        }
    }

    private fun startStream() {
        val movie = MovieCache.get(currentImdbId)
        if (movie != null) {
            currentContentType = LibraryContentType.MOVIE
            val torrent = movie.torrents[currentQuality]
                ?: movie.torrents.values.maxByOrNull { it.seeds }
                ?: run {
                    showError("No torrent found for quality: $currentQuality")
                    return
                }
            torrentOwner = torrentSession.startStream(torrent, movie.title)
            return
        }

        val show = ShowCache.get(currentImdbId)
        if (show == null) {
            showError("Content not found in cache")
            return
        }
        currentContentType = if (contentTypeStr == "anime") LibraryContentType.ANIME else LibraryContentType.SHOW
        val ep = show.episodes.firstOrNull { it.season == currentSeason && it.episode == currentEpisode }
        if (ep == null) {
            showError("Episode S${currentSeason}E${currentEpisode} not found")
            return
        }
        val episodeTorrent = ep.torrents[currentQuality] ?: ep.torrents.values.firstOrNull()
        if (episodeTorrent == null) {
            showError("No torrent for this episode")
            return
        }
        val torrent = Torrent(
            url = episodeTorrent.url,
            magnet = "",
            quality = currentQuality,
            type = "show",
            size = 0L,
            fileSize = "",
            seeds = episodeTorrent.seeds,
            peers = episodeTorrent.peers,
            hash = "",
            file = episodeTorrent.file,
        )
        torrentOwner = torrentSession.startStream(torrent, "${show.title} S${currentSeason}E${currentEpisode}")
    }

    /**
     * Where the player should start the current item. The player asks when it loads the item,
     * because a seek command sent earlier would be lost while no player is on screen.
     */
    suspend fun savedStartPositionMs(): Long {
        if (_uiState.value.streamUrl != null) return 0L // local files don't resume
        return playbackPositionStore.getPosition(positionKey()).takeIf { it > 30_000L } ?: 0L
    }

    /** Saving starts only now, so nothing overwrites the saved position before it was used. */
    fun onItemLoaded() {
        if (_uiState.value.streamUrl == null) startPositionSaveLoop()
    }

    private fun startPositionSaveLoop() {
        val key = positionKey()   // capture ONCE at loop start
        positionSaveJob?.cancel()
        positionSaveJob = viewModelScope.launch {
            while (isActive) {
                delay(10_000)
                playbackPositionStore.savePosition(key, playbackController.playerPositionMs.value)
            }
        }
    }

    fun positionKey(): String {
        val s = currentSeason
        val e = currentEpisode
        return if (s != null && s > 0) "pos_${currentImdbId}_s${s}e${e}" else "pos_${currentImdbId}"
    }

    fun playLocalFile(uriString: String) {
        _uiState.update { it.copy(streamUrl = uriString) }
        showLocalFileName(android.net.Uri.parse(uriString))
    }

    private fun loadSubtitles() {
        subtitleSession.load(currentImdbId, currentSeason, currentEpisode)
    }

    fun selectSubtitle(subtitle: Subtitle?) {
        subtitleSession.select(subtitle)
        _uiState.update { it.copy(showSubtitlePicker = false) }
    }

    fun loadCustomSubtitle(uri: android.net.Uri) {
        val subtitle = Subtitle(
            language = "Custom",
            fileName = "custom.srt",
            downloadUrl = uri.toString(),
            fileId = 0,
            label = "Custom",
        )
        subtitleSession.selectFile(subtitle) { displayName(uri) }
        _uiState.update { it.copy(showSubtitlePicker = false) }
    }

    /** File name of a picked document; its URI often has no extension to tell the format from. */
    private suspend fun displayName(uri: android.net.Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
    }

    fun onTextTrackChosenInPlayer(choice: TextTrackChoice) = subtitleSession.onTrackChosenInPlayer(choice)

    fun dismissSubtitleError() = subtitleSession.dismissError()

    fun toggleSubtitlePicker() {
        _uiState.update { it.copy(showSubtitlePicker = !it.showSubtitlePicker) }
    }

    fun openCastSheet() {
        _uiState.update { it.copy(showCastSheet = true) }
        castManager.dlnaDiscovery.startDiscovery()
    }

    /** Not a toggle: the sheet also calls this after a choice, which has closed it already. */
    fun closeCastSheet() {
        _uiState.update { it.copy(showCastSheet = false) }
        castManager.dlnaDiscovery.stopDiscovery()
    }

    /**
     * The stream this player started, once it is ready. The engine's stream is not enough: next
     * to a local file, that is a background download.
     */
    private fun castableStreamUrl(): String? {
        if (_uiState.value.streamUrl != null) { // not localUri: the queue may have moved on
            // The stream server only serves torrents.
            Toast.makeText(context, R.string.player_cast_local_unsupported, Toast.LENGTH_LONG).show()
            return null
        }
        val owner = torrentOwner ?: return null
        return torrentSession.ifOwnedBy(owner) { (streamState.value as? StreamState.Ready)?.streamUrl }
    }

    fun castToChromecast() {
        val streamUrl = castableStreamUrl() ?: return
        castManager.castToChromecast(streamUrl, castTitle())
        _uiState.update { it.copy(showCastSheet = false) }
    }

    fun castToExternalPlayer() {
        val streamUrl = castableStreamUrl() ?: return
        castManager.castToExternalPlayer(streamUrl, castTitle())
        _uiState.update { it.copy(showCastSheet = false) }
    }

    fun castToKodi(host: String, port: Int) {
        val streamUrl = castableStreamUrl() ?: return
        viewModelScope.launch { kodiPrefsStore.saveAddress(host, port) }
        castManager.castToKodi(streamUrl, castTitle(), host, port)
        _uiState.update { it.copy(showCastSheet = false) }
    }

    fun castToDlna(renderer: DlnaRenderer) {
        val streamUrl = castableStreamUrl() ?: return
        castManager.castToDlna(streamUrl, castTitle(), renderer)
        _uiState.update { it.copy(showCastSheet = false) }
    }

    private fun castTitle() = _uiState.value.nowPlaying.fullTitle

    /** Read directly, not from the UI state, so it is never behind. */
    fun isCasting(): Boolean = castManager.castState.value is CastState.Connected

    fun dismissCastError() = castManager.dismissError()

    /** Ends casting and carries on where this player was paused. */
    fun playHere() {
        castManager.disconnect()
        viewModelScope.launch { playbackController.sendCommand(PlaybackCommand.Play) }
    }

    fun stopStream() {
        positionSaveJob?.cancel()
        positionSaveJob = null
        countdownJob?.cancel()
        countdownJob = null
        pendingNextItem = null
        // Only stops what this player started: a background download keeps running.
        torrentOwner?.let { torrentSession.release(it) }
        torrentOwner = null
        castManager.disconnect()
        castManager.dlnaDiscovery.stopDiscovery()
    }

    fun cycleResizeMode() {
        val modes = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT,
            AspectRatioFrameLayout.RESIZE_MODE_FILL,
            AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH,
            AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        )
        val currentIndex = modes.indexOf(_resizeMode.value)
        _resizeMode.value = modes[(currentIndex + 1) % modes.size]
    }

    fun setBrightness(v: Float) {
        _brightness.value = v
    }

    fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        _countdownSeconds.value = null
        pendingNextItem = null
    }

    fun onPlaybackCompleted() {
        val completedImdbId = currentImdbId
        val completedSeason = currentSeason
        val completedEpisode = currentEpisode
        val completedQuality = currentQuality
        val completedContentType = currentContentType

        positionSaveJob?.cancel()
        positionSaveJob = null
        viewModelScope.launch {
            val completedKey = if ((completedSeason ?: 0) > 0)
                "pos_${completedImdbId}_s${completedSeason}e${completedEpisode}"
            else "pos_${completedImdbId}"
            playbackPositionStore.clearPosition(completedKey)
        }

        viewModelScope.launch {
            val metadata = buildLibraryMetadata(completedImdbId, completedSeason, completedEpisode, completedQuality, completedContentType)
            if (metadata != null) {
                val watchKey = if ((completedSeason ?: 0) > 0)
                    "${completedImdbId}_s${completedSeason}e${completedEpisode}"
                else completedImdbId
                // Ensure the LibraryItem's imdbId matches the watch key so lookups are consistent.
                val item = if ((completedSeason ?: 0) > 0) metadata.copy(imdbId = watchKey) else metadata
                libraryRepository.markWatched(watchKey, item)
            }
        }

        // Trakt scrobble stop
        if (completedImdbId.isNotBlank()) {
            viewModelScope.launch {
                runCatching { traktScrobbleService.scrobbleStop(completedImdbId, completedContentType, 100f) }
            }
        }

        // Auto-play with countdown
        val next = playbackQueue.peek()
        if (next != null) {
            pendingNextItem = next
            _countdownSeconds.value = 10
            countdownJob = viewModelScope.launch {
                for (i in 9 downTo 0) {
                    delay(1_000)
                    _countdownSeconds.value = i
                }
                // Do NOT self-null countdownJob here — a new countdown may have been assigned
                // before this coroutine body executes; nulling here would orphan the new reference.
                _countdownSeconds.value = null
                val item = pendingNextItem ?: return@launch
                pendingNextItem = null
                playbackQueue.dequeue()
                advanceToItem(item)
            }
        }
    }

    private fun advanceToItem(next: com.popcorntime.android.data.remote.QueueItem) {
        if (next.magnet.isBlank()) {
            showError("Queue item has no playable URL")
            return
        }
        currentImdbId = next.imdbId
        currentQuality = next.quality
        currentSeason = next.season
        currentEpisode = next.episode
        currentContentType = next.contentType
        loadSubtitles()
        val torrent = Torrent(
            url = next.magnet,
            magnet = next.magnet,
            quality = next.quality,
            type = when (next.contentType) {
                LibraryContentType.MOVIE -> "bluray"
                else -> "show"
            },
            size = 0L,
            fileSize = "",
            seeds = 0,
            peers = 0,
            hash = "",
        )
        torrentOwner = torrentSession.startStream(torrent, next.title)
        // Only now has the stream state left the previous item's Ready, so the UI can't load the
        // old file for the new key. The position would otherwise be saved for the new item.
        _uiState.update { it.copy(itemKey = it.itemKey + 1, streamUrl = null, error = null, nowPlaying = nowPlaying(next.title)) }
        playbackController.updatePosition(0L, 0L, false)
    }

    private fun currentProgress(): Float {
        val dur = playbackController.playerDurationMs.value
        val pos = playbackController.playerPositionMs.value
        return if (dur > 0) (pos.toFloat() / dur * 100f) else 0f
    }

    private fun buildLibraryMetadata(
        imdbId: String = currentImdbId,
        season: Int? = currentSeason,
        episode: Int? = currentEpisode,
        quality: String = currentQuality,
        contentType: LibraryContentType = currentContentType,
    ): LibraryItem? {
        val movie = MovieCache.get(imdbId)
        if (movie != null) {
            return LibraryItem(
                imdbId = imdbId,
                title = movie.title,
                posterUrl = movie.posterUrl,
                year = movie.year.toString(),
                contentType = LibraryContentType.MOVIE,
                addedAt = System.currentTimeMillis(),
            )
        }
        val show = ShowCache.get(imdbId)
        if (show != null) {
            return LibraryItem(
                imdbId = imdbId,
                title = show.title,
                posterUrl = show.posterUrl,
                year = show.year,
                contentType = contentType,
                addedAt = System.currentTimeMillis(),
            )
        }
        return null
    }

    override fun onCleared() {
        super.onCleared()
        positionSaveJob?.cancel()
        countdownJob?.cancel()
        torrentOwner?.let { torrentSession.release(it) }
        castManager.chromeCaster.unregisterSessionListener()
        castManager.dlnaDiscovery.stopDiscovery()
        castManager.disconnect()
    }
}
