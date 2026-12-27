package com.popcorntime.android.ui.player

import android.app.Activity
import android.content.pm.ActivityInfo
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Context
import timber.log.Timber
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.popcorntime.android.MainActivity
import com.popcorntime.android.R
import com.popcorntime.android.data.cast.DlnaRenderer
import com.popcorntime.android.data.remote.PlaybackCommand
import com.popcorntime.android.data.remote.PlaybackController
import com.popcorntime.android.data.subtitles.Subtitle
import com.popcorntime.android.data.subtitles.SubtitleStyle
import com.popcorntime.android.domain.model.CastState
import com.popcorntime.android.domain.model.StreamState
import com.popcorntime.android.ui.cast.CastBottomSheet
import com.popcorntime.android.ui.cast.PlayingOnScreen
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    imdbId: String,
    quality: String,
    season: Int = -1,
    episode: Int = -1,
    contentType: String = "movie",
    localUri: String? = null,
    onBack: () -> Unit,
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val streamState by viewModel.streamState.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val subtitleState by viewModel.subtitleState.collectAsStateWithLifecycle()
    val subtitleStyle by viewModel.subtitleStyle.collectAsStateWithLifecycle()
    val countdownSeconds by viewModel.countdownSeconds.collectAsStateWithLifecycle()
    val resizeMode by viewModel.resizeMode.collectAsStateWithLifecycle()
    val brightness by viewModel.brightness.collectAsStateWithLifecycle()

    // Set screen orientation to landscape
    DisposableEffect(Unit) {
        val activity = context as? Activity
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            viewModel.stopStream()
        }
    }

    // Signal PiP visibility to MainActivity + detect PiP mode
    val mainActivity = context as? MainActivity
    val isCasting = uiState.castState is CastState.Connected
    DisposableEffect(isCasting) {
        // Picture-in-picture would only show a paused video.
        mainActivity?.setPlayerVisible(!isCasting)
        onDispose { mainActivity?.setPlayerVisible(false) }
    }

    val isInPip by (mainActivity?.isInPip ?: remember { mutableStateOf(false) })

    // Screen brightness
    val window = (context as Activity).window
    LaunchedEffect(brightness) {
        window.attributes = window.attributes.also {
            it.screenBrightness = if (brightness < 0f)
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            else brightness
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            window.attributes = window.attributes.also {
                it.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }

    val controls = remember { PlayerControls() }
    val isLoading = uiState.streamUrl == null && uiState.error == null &&
        (streamState is StreamState.Idle || streamState is StreamState.Buffering)
    KeepScreenOn(!isCasting && (controls.isPlaying || isLoading))

    var showBrightnessDialog by remember { mutableStateOf(false) }
    // The player's own controls set the pace; without them there is nothing to hide with.
    val showControls = !isInPip && (
        controls.areVisible || isCasting || showBrightnessDialog ||
            uiState.showCastSheet || uiState.showSubtitlePicker
        )

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {

        // Not the localUri argument: the queue may have moved on from it to a torrent.
        val localStreamUrl = uiState.streamUrl
        if (localStreamUrl != null) {
            ExoPlayerView(
                itemKey = uiState.itemKey,
                streamUrl = localStreamUrl,
                subtitle = subtitleState,
                subtitleStyle = subtitleStyle,
                viewModel = viewModel,
                playbackController = viewModel.playbackController,
                nowPlaying = uiState.nowPlaying,
                isCasting = isCasting,
                controls = controls,
                resizeMode = resizeMode,
            )
        } else if (uiState.error != null) {
            // This player started nothing, so streamState may describe a background download.
            ErrorView(uiState.error!!, onBack)
        } else {
            when (val s = streamState) {
                is StreamState.Idle -> LoadingIndicator()
                is StreamState.Buffering -> BufferingOverlay(s.progress, s.downloadSpeed, s.seeds, s.peers)
                is StreamState.Ready -> {
                    ExoPlayerView(
                        itemKey = uiState.itemKey,
                        streamUrl = s.streamUrl,
                        subtitle = subtitleState,
                        subtitleStyle = subtitleStyle,
                        viewModel = viewModel,
                        playbackController = viewModel.playbackController,
                        nowPlaying = uiState.nowPlaying,
                        isCasting = isCasting,
                        controls = controls,
                        resizeMode = resizeMode,
                    )
                    if (showControls && !isCasting) {
                        StreamStatsOverlay(
                            dlSpeed = s.downloadSpeed,
                            ulSpeed = s.uploadSpeed,
                            seeds = s.seeds,
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = 8.dp),
                        )
                    }
                }
                is StreamState.Error -> ErrorView(s.message, onBack)
            }
        }

        (uiState.castState as? CastState.Connected)?.let { casting ->
            PlayingOnScreen(
                target = casting.target,
                title = uiState.nowPlaying.fullTitle,
                onPlayHere = viewModel::playHere,
            )
        }

        if (showControls) {
            // Top controls row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopStart)
                    // Remote control keys: don't hide the button that is being used.
                    .onPreviewKeyEvent { controls.keepVisible(); false }
                    .padding(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text(
                        uiState.nowPlaying.title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    uiState.nowPlaying.subtitle?.let {
                        Text(
                            it,
                            color = Color.White.copy(alpha = 0.7f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row {
                    // Aspect ratio cycle
                    IconButton(onClick = { controls.keepVisible(); viewModel.cycleResizeMode() }) {
                        Icon(Icons.Default.AspectRatio, contentDescription = "Aspect Ratio", tint = Color.White)
                    }
                    // Brightness
                    IconButton(onClick = { showBrightnessDialog = true }) {
                        Icon(Icons.Default.BrightnessHigh, contentDescription = "Brightness", tint = Color.White)
                    }
                    if (showBrightnessDialog) {
                        AlertDialog(
                            onDismissRequest = { showBrightnessDialog = false },
                            title = { Text("Brightness") },
                            text = {
                                Slider(
                                    value = brightness.coerceAtLeast(0f),
                                    onValueChange = viewModel::setBrightness,
                                    valueRange = 0f..1f,
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = { showBrightnessDialog = false }) { Text("OK") }
                            },
                        )
                    }
                    // Audio track picker
                    var showAudioPicker by remember { mutableStateOf(false) }
                    IconButton(onClick = { showAudioPicker = true }) {
                        Icon(Icons.Default.Headset, contentDescription = "Audio Track", tint = Color.White)
                    }
                    // Cast
                    IconButton(onClick = viewModel::openCastSheet) {
                        Icon(
                            imageVector = if (isCasting) Icons.Default.CastConnected else Icons.Default.Cast,
                            contentDescription = "Cast",
                            tint = if (isCasting) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }
                    // Subtitles
                    IconButton(onClick = viewModel::toggleSubtitlePicker) {
                        Icon(
                            imageVector = if (subtitleState.selected != null) Icons.Default.ClosedCaption
                                          else Icons.Default.ClosedCaptionOff,
                            contentDescription = "Subtitles",
                            tint = if (subtitleState.selected != null) MaterialTheme.colorScheme.primary
                                   else Color.White,
                        )
                    }
                }
            }
        }

        if (!isInPip) {
            // Subtitle picker
            if (uiState.showSubtitlePicker) {
                SubtitlePicker(
                    subtitles = subtitleState.subtitles,
                    selectedSubtitle = subtitleState.selected,
                    isOff = subtitleState.selected == null && subtitleState.textTrack == TextTrackChoice.OFF,
                    isLoading = subtitleState.isLoading,
                    onSelect = viewModel::selectSubtitle,
                    onImportFromDevice = viewModel::loadCustomSubtitle,
                    onDismiss = viewModel::toggleSubtitlePicker,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            if (subtitleState.loadFailed) {
                LaunchedEffect(Unit) {
                    delay(5_000)
                    viewModel.dismissSubtitleError()
                }
                Message(
                    stringResource(R.string.subtitle_load_failed),
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp),
                )
            }

            // Cast bottom sheet
            if (uiState.showCastSheet) {
                CastBottomSheet(
                    castState = uiState.castState,
                    kodiAddress = uiState.kodiAddress,
                    dlnaRenderers = uiState.dlnaRenderers,
                    onChromecastClick = viewModel::castToChromecast,
                    onExternalPlayerClick = viewModel::castToExternalPlayer,
                    onKodiConnect = viewModel::castToKodi,
                    onDlnaSelect = viewModel::castToDlna,
                    onDismiss = viewModel::closeCastSheet,
                )
            }

            (uiState.castState as? CastState.Error)?.let { error ->
                LaunchedEffect(error) {
                    delay(5_000)
                    viewModel.dismissCastError()
                }
                Message(
                    stringResource(R.string.cast_failed, error.message),
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp),
                )
            }

            // Auto-play countdown overlay
            if (countdownSeconds != null) {
                CountdownOverlay(
                    seconds = countdownSeconds!!,
                    onCancel = viewModel::cancelCountdown,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                )
            }
        }
    }
}

/**
 * The stream server holds a request until the part it asks for is downloaded, which can take
 * far longer than the default 8 seconds.
 */
@OptIn(UnstableApi::class)
private fun streamMediaSourceFactory(context: Context) = DefaultMediaSourceFactory(
    DefaultDataSource.Factory(context, DefaultHttpDataSource.Factory().setReadTimeoutMs(STREAM_READ_TIMEOUT_MS)),
)

private const val STREAM_READ_TIMEOUT_MS = 120_000

@OptIn(UnstableApi::class)
@Composable
private fun ExoPlayerView(
    itemKey: Int,
    streamUrl: String,
    subtitle: SubtitleSessionState,
    subtitleStyle: SubtitleStyle?,
    viewModel: PlayerViewModel,
    playbackController: PlaybackController,
    nowPlaying: NowPlaying,
    isCasting: Boolean,
    controls: PlayerControls,
    resizeMode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT,
) {
    val context = LocalContext.current
    var playbackStarted by remember { mutableStateOf(false) }
    /** Item key and URL of what the player has loaded. */
    var loadedItem by remember { mutableStateOf<Pair<Int, String>?>(null) }
    val currentStyle by rememberUpdatedState(subtitleStyle)
    val subtitleUrl = subtitle.url
    val exoPlayer = remember {
        ExoPlayer.Builder(context, streamMediaSourceFactory(context)).build().apply {
            playWhenReady = true
            // The torrent's own locks are released once it is fully downloaded.
            setWakeMode(C.WAKE_MODE_LOCAL)
            videoScalingMode = androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            if (viewModel.isCasting()) playWhenReady = false
        }
    }

    DisposableEffect(Unit) {
        onDispose { exoPlayer.release() }
    }

    // Media Session
    DisposableEffect(exoPlayer) {
        val session = MediaSession.Builder(context, exoPlayer).build()
        onDispose { session.release() }
    }

    // Collect playback commands
    LaunchedEffect(playbackController) {
        playbackController.command.collect { cmd ->
            when (cmd) {
                is PlaybackCommand.Play -> exoPlayer.play()
                is PlaybackCommand.Pause -> exoPlayer.pause()
                is PlaybackCommand.SeekTo ->
                    // After a queue advance with the UI stopped, the player still holds the
                    // previous item until it returns; seeking that could restart it.
                    if (loadedItem?.first == viewModel.uiState.value.itemKey) {
                        exoPlayer.seekTo(cmd.positionMs)
                    }
                is PlaybackCommand.Stop -> exoPlayer.stop()
            }
        }
    }

    // Report position/duration/isPlaying
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playbackController.updatePosition(
                    player.currentPosition,
                    player.duration.coerceAtLeast(0),
                    player.isPlaying,
                )
                playbackController.setPaused(!player.playWhenReady)
                controls.isPlaying = player.playWhenReady &&
                    (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Resumed by a headset, the media session or the remote control API.
                if (playWhenReady && viewModel.isCasting()) exoPlayer.pause()
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            playbackController.setPaused(false)
            controls.onPlayerGone()
        }
    }

    val trackChoices = remember { TrackChoices(exoPlayer, viewModel::onTextTrackChosenInPlayer) }
    DisposableEffect(exoPlayer) {
        exoPlayer.addListener(trackChoices)
        onDispose { exoPlayer.removeListener(trackChoices) }
    }

    // Rebuild media item when the item, stream or subtitle changes
    LaunchedEffect(itemKey, streamUrl, subtitleUrl) {
        val isLocalUri = streamUrl.startsWith("content://") || streamUrl.startsWith("file://")
        val mediaItemBuilder = MediaItem.Builder().setUri(streamUrl).setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(nowPlaying.title)
                .setArtist(nowPlaying.subtitle)
                .setSubtitle(nowPlaying.subtitle)
                .build(),
        )
        if (subtitleUrl != null && !isLocalUri) {
            val shown = subtitle.textTrack == TextTrackChoice.EXTERNAL
            val subtitleConfiguration = MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(subtitleUrl))
                .setId(EXTERNAL_SUBTITLE_ID + subtitleUrl)
                .setMimeType(subtitle.mimeType)
                .setSelectionFlags(if (shown) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
            mediaItemBuilder.setSubtitleConfigurations(listOf(subtitleConfiguration))
        }
        val item = itemKey to streamUrl
        if (item != loadedItem) {
            // Suspends, so it comes before loadedItem: a restart of this effect must load again.
            val startPositionMs = viewModel.savedStartPositionMs()
            loadedItem = item
            playbackStarted = false
            trackChoices.onNewItem()
            exoPlayer.setMediaItem(mediaItemBuilder.build(), startPositionMs)
            exoPlayer.prepare()
            viewModel.onItemLoaded()
        } else {
            // Only the subtitle changed: carry on from the same position. playWhenReady is
            // untouched by setMediaItem, so a paused video stays paused.
            val wasStopped = exoPlayer.playbackState == Player.STATE_IDLE && exoPlayer.playerError == null
            trackChoices.onReload()
            exoPlayer.setMediaItem(mediaItemBuilder.build(), exoPlayer.currentPosition)
            if (!wasStopped) exoPlayer.prepare()
        }
    }

    // Follow the choice made in the app. Later choices in the player's own menu win.
    DisposableEffect(trackChoices, itemKey, subtitleUrl, subtitle.revision) {
        trackChoices.applyText(subtitle.textTrack, subtitleUrl)
        onDispose {}
    }

    // Playback completion listener
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        // Changing the subtitle after the end reloads the video at its end;
                        // that must not count as finishing it a second time.
                        val duration = exoPlayer.duration
                        if (duration <= 0 || exoPlayer.currentPosition < duration - 1_000) {
                            playbackStarted = true
                        }
                    }
                    Player.STATE_ENDED -> if (playbackStarted) {
                        playbackStarted = false
                        viewModel.onPlaybackCompleted()
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener) }
    }

    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                controls.attach(this)
                player = exoPlayer
                // Added after the view's own listener, so this replaces the cues it has just set.
                exoPlayer.addListener(object : Player.Listener {
                    override fun onCues(cueGroup: CueGroup) {
                        if (currentStyle != null) {
                            subtitleView?.setCues(cueGroup.cues.map { it.withoutOverriddenStyles() })
                        }
                    }
                })
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                useController = true
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setShowSubtitleButton(true)
                setErrorMessageProvider { error ->
                    Timber.e(error, "Playback failed")
                    android.util.Pair.create(
                        error.errorCode,
                        ctx.getString(R.string.player_playback_failed, error.errorCodeName),
                    )
                }
                this.resizeMode = resizeMode
                showController()
            }
        },
        update = { playerView ->
            playerView.resizeMode = resizeMode
            if (playerView.useController == isCasting) {
                playerView.useController = !isCasting
                if (!isCasting) playerView.showController()
            }
            playerView.subtitleView?.apply {
                applyStyle(subtitleStyle)
                if (subtitleStyle == null) {
                    setUserDefaultTextSize()
                } else {
                    setFractionalTextSize(
                        SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * subtitleStyle.fontSizeMultiplier,
                    )
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/** Keeps the app's own controls in step with those of [PlayerView]. */
@OptIn(UnstableApi::class)
private class PlayerControls {
    var areVisible by mutableStateOf(true)
        private set
    /** Playing, or about to: also true while it waits for data. */
    var isPlaying by mutableStateOf(false)
    private var playerView: PlayerView? = null

    fun attach(view: PlayerView) {
        playerView = view
        // Its animation hides the buttons two seconds before it reports them hidden.
        view.setControllerAnimationEnabled(false)
        view.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { areVisible = it == View.VISIBLE },
        )
    }

    /** Restarts the time after which the controls hide. */
    fun keepVisible() {
        playerView?.takeIf { it.useController }?.showController()
    }

    fun onPlayerGone() {
        playerView = null
        isPlaying = false
        areVisible = true
    }
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun Message(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = Color.Black.copy(alpha = 0.7f),
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun CountdownOverlay(
    seconds: Int,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = Color.Black.copy(alpha = 0.7f),
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CircularProgressIndicator(
                progress = { seconds / 10f },
                modifier = Modifier.size(32.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
            )
            Text(
                text = "Next episode in ${seconds}s",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onCancel) {
                Text("Cancel", color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun SubtitlePicker(
    subtitles: List<Subtitle>,
    selectedSubtitle: Subtitle?,
    isOff: Boolean,
    isLoading: Boolean,
    onSelect: (Subtitle?) -> Unit,
    onImportFromDevice: (android.net.Uri) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { onImportFromDevice(it) }
    }

    Surface(
        modifier = modifier.fillMaxWidth().heightIn(max = 320.dp),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Subtitles", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            LazyColumn {
                item {
                    SubtitleRow(
                        label = "None",
                        isSelected = isOff,
                        onClick = { onSelect(null) },
                    )
                }
                item {
                    // Import from device
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { launcher.launch(arrayOf("*/*")) }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.FileCopy, contentDescription = null,
                            modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Import from device",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (isLoading) {
                    item {
                        Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        }
                    }
                }
                items(subtitles) { sub ->
                    SubtitleRow(
                        label = sub.label,
                        isSelected = selectedSubtitle?.fileId == sub.fileId,
                        onClick = { onSelect(sub) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SubtitleRow(label: String, isSelected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = isSelected, onClick = onClick)
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun LoadingIndicator() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun BufferingOverlay(progress: Float, dlSpeed: Long, seeds: Int, peers: Int) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            progress = { progress },
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 6.dp,
            modifier = Modifier.size(80.dp),
        )
        Spacer(Modifier.height(20.dp))
        Text("Buffering ${(progress * 100).toInt()}%", color = Color.White,
            style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text("${dlSpeed.toHumanSpeed()} ↓   $seeds seeds   $peers peers",
            color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun StreamStatsOverlay(dlSpeed: Long, ulSpeed: Long, seeds: Int, modifier: Modifier) {
    Surface(modifier = modifier, color = Color.Black.copy(alpha = 0.55f),
        shape = MaterialTheme.shapes.small) {
        Text(
            "↓${dlSpeed.toHumanSpeed()}  ↑${ulSpeed.toHumanSpeed()}  $seeds seeds",
            color = Color.White, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ErrorView(message: String, onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Text(message, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onBack) { Text("Go back") }
    }
}

private fun Long.toHumanSpeed(): String = when {
    this < 1024 -> "${this}B/s"
    this < 1024 * 1024 -> "${"%.1f".format(this / 1024.0)}KB/s"
    else -> "${"%.1f".format(this / (1024.0 * 1024))}MB/s"
}
