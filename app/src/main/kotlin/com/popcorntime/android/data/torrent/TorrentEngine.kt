package com.popcorntime.android.data.torrent

import android.system.OsConstants
import com.popcorntime.android.domain.model.StreamState
import com.popcorntime.android.domain.model.Torrent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.ErrorCode
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.swig.settings_pack
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.FileErrorAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.swig.add_torrent_params
import org.libtorrent4j.swig.error_code
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TorrentEngine wraps libtorrent4j's SessionManager and provides a coroutine-friendly
 * StateFlow of [StreamState]. The stream server ([TorrentStreamServer]) serves the
 * largest video file (or [Torrent.file], for a season pack) to ExoPlayer over localhost HTTP
 * once enough of the file is buffered.
 *
 * Flow mirrors popcorn-desktop's streamer.js logic:
 *   magnet/url → metadata → sequential download → buffer → ExoPlayer-ready
 *
 * Thread-safety note
 * ──────────────────
 * The torrent is touched from the monitor coroutine (Dispatchers.IO), the libtorrent alert
 * thread and whichever thread starts or stops it. [TorrentRunState] holds everything they
 * share behind one lock, and refuses writes on behalf of a torrent that has been replaced.
 *
 *   1. Code holding that lock may call into the session: libtorrent's own network thread
 *      never waits for Java, so this cannot deadlock. The monitor's polling and file calls
 *      stay outside the lock, so a stop does not have to wait for them.
 *   2. Check handle.isValid before every libtorrent call.
 *   3. Wrap every handle call in runCatching so a race-window INVALID_TORRENT_HANDLE
 *      (libtorrent error 20) surfaces as a warning, not a crash.
 */
@Singleton
class TorrentEngine @Inject constructor(
    private val cacheDir: File,
    private val streamServer: TorrentStreamServer,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val session = SessionManager()

    private val run = TorrentRunState<TorrentHandle>()
    val state: StateFlow<StreamState> = run.state
    val downloadedBytes: StateFlow<Long> = run.downloadedBytes
    val totalBytes: StateFlow<Long> = run.totalBytes

    private var monitorJob: kotlinx.coroutines.Job? = null

    /** [Torrent.file] of the current torrent. */
    @Volatile private var wantedFile = ""

    // 0.5 % lets ExoPlayer begin decoding quickly; sequential mode ensures in-order delivery.
    private val BUFFER_THRESHOLD = 0.005f

    private fun startSession() {
        session.start()
        session.addListener(torrentListener)
        Timber.d("TorrentEngine: session started")
    }

    // ── Public API ────────────────────────────────────────────────────────────

    fun startStream(torrent: Torrent, saveDir: File = cacheDir) {
        val generation = replaceRun(StreamState.Buffering(0f, 0L, 0L, 0, 0))
        wantedFile = torrent.file

        monitorJob = scope.launch {
            try {
                val params = magnetParams(torrent.magnet.ifBlank { torrent.url }, saveDir)
                val handle = run.attach(generation) { addTorrent(params) } ?: return@launch
                monitorProgress(generation, handle)
            } catch (e: CancellationException) {
                throw e // stopped or replaced, which is not an error
            } catch (e: Exception) {
                Timber.e(e, "TorrentEngine: failed to start stream")
                run.update(generation) { StreamState.Error(e.message ?: "Unknown torrent error") }
            }
        }
    }

    fun setError(message: String) = run.setError(message)

    /** Stops the current torrent, if any. */
    fun stopCurrent() {
        replaceRun(StreamState.Idle)
    }

    /** Removes the current torrent and returns the generation of whatever comes next. */
    private fun replaceRun(initial: StreamState): Long {
        monitorJob?.cancel()
        monitorJob = null
        return run.begin(initial) { previous ->
            previous?.let { handle -> runCatching { session.remove(handle) } }
            streamServer.stop()
        }
    }

    private fun magnetParams(uri: String, saveDir: File): add_torrent_params =
        AddTorrentParams.parseMagnetUri(uri).swig().apply { save_path = saveDir.absolutePath }

    /**
     * Unlike SessionManager.download(), which adds the torrent in the background, this returns
     * its handle straight away, even though a magnet has no metadata yet.
     */
    private fun addTorrent(params: add_torrent_params): TorrentHandle {
        val error = error_code()
        val handle = session.swig().add_torrent(params, error)
        check(error.value() == 0) { error.message() }
        return TorrentHandle(handle)
    }

    fun applySpeedLimits(downloadKbps: Int, uploadKbps: Int) {
        scope.launch {
            runCatching {
                val sp = session.settings()
                sp.setInteger(
                    settings_pack.int_types.download_rate_limit.swigValue(),
                    if (downloadKbps > 0) downloadKbps * 1024 else 0,
                )
                sp.setInteger(
                    settings_pack.int_types.upload_rate_limit.swigValue(),
                    if (uploadKbps > 0) uploadKbps * 1024 else 0,
                )
                session.applySettings(sp)
            }
        }
    }

    /** Returns the absolute path of the video file being played from the current torrent, or null. */
    fun getVideoFilePath(): String? {
        val handle = run.currentHandle() ?: return null
        return findVideo(handle)?.file?.absolutePath
    }

    // ── Internal monitor loop ─────────────────────────────────────────────────

    private suspend fun monitorProgress(generation: Long, handle: TorrentHandle) {
        var needsFileSelection = wantedFile.isNotBlank()
        while (run.isCurrent(generation)) {
            // Narrow a season pack to its episode as soon as the file list is known. Buffering
            // is measured on the files wanted, so waiting would download other episodes first.
            if (needsFileSelection && safeIsValid(handle) &&
                runCatching { handle.torrentFile() }.getOrNull() != null
            ) {
                if (findVideo(handle) == null) {
                    Timber.w("TorrentEngine: \"$wantedFile\" is not in the torrent")
                    runCatching { handle.pause() }
                    run.failTorrent(handle, "This episode is not in the torrent")
                    return
                }
                needsFileSelection = false
                delay(500) // the status takes a moment to reflect the selection
                continue
            }

            // A stop can invalidate the handle at any point, even after isValid() == true.
            val status = if (safeIsValid(handle)) runCatching { handle.status() }.getOrNull() else null
            if (status == null) {
                Timber.w("TorrentEngine: handle invalid during status poll, retrying")
                delay(500)
                continue
            }

            val progress = status.progress()
            val dlSpeed  = status.downloadRate().toLong()
            val ulSpeed  = status.uploadRate().toLong()
            val seeds    = status.numSeeds()
            val peers    = status.numPeers()
            run.updateBytes(
                generation,
                downloaded = runCatching { status.totalWantedDone() }.getOrDefault(0L),
                total = runCatching { status.totalWanted() }.getOrDefault(0L),
            )

            val buffered = state.value is StreamState.Buffering && progress >= BUFFER_THRESHOLD
            val source = if (buffered) findVideo(handle)?.let { streamSource(generation, handle, it) } else null
            source?.prefetchEnds()
            run.update(generation) { current ->
                when {
                    current is StreamState.Buffering && source != null ->
                        StreamState.Ready(streamServer.start(source), dlSpeed, ulSpeed, seeds, peers, progress)
                    current is StreamState.Buffering ->
                        StreamState.Buffering(progress, dlSpeed, ulSpeed, seeds, peers)
                    current is StreamState.Ready -> current.copy(
                        downloadSpeed = dlSpeed,
                        uploadSpeed   = ulSpeed,
                        seeds         = seeds,
                        peers         = peers,
                        progress      = progress,
                    )
                    else -> current
                }
            }
            delay(1000)
        }
    }

    /** isValid() itself can throw if the internal pointer is already freed. */
    private fun safeIsValid(handle: TorrentHandle): Boolean =
        runCatching { handle.isValid }.getOrDefault(false)

    /** The video within the torrent: its place on disk and among the pieces. */
    private class Video(val file: File, val length: Long, val offset: Long, val pieceLength: Int)

    private fun streamSource(generation: Long, handle: TorrentHandle, video: Video) = TorrentStreamSource(
        file = video.file,
        length = video.length,
        fileOffset = video.offset,
        pieceLength = video.pieceLength,
        hasPiece = { piece -> safeIsValid(handle) && runCatching { handle.havePiece(piece) }.getOrDefault(false) },
        requestPiece = { piece, deadlineMs ->
            if (safeIsValid(handle)) runCatching { handle.setPieceDeadline(piece, deadlineMs) }
        },
        isActive = { run.isCurrent(generation) && state.value !is StreamState.Error },
    )

    private fun findVideo(handle: TorrentHandle): Video? {
        if (!safeIsValid(handle)) return null
        val info = runCatching { handle.torrentFile() }.getOrNull() ?: return null
        val files = info.files()
        val videoIndex = selectVideoFile(
            paths = List(info.numFiles()) { files.filePath(it) },
            sizes = List(info.numFiles()) { files.fileSize(it) },
            wanted = wantedFile,
        )
        if (videoIndex < 0) return null
        val priorities = Array(info.numFiles()) {
            if (it == videoIndex) Priority.DEFAULT else Priority.IGNORE
        }
        runCatching { handle.prioritizeFiles(priorities) }
        runCatching { handle.setSequentialRange(0, info.numPieces() - 1) }
        val path = runCatching { handle.savePath() }.getOrNull() ?: return null
        return Video(
            file = File(path + "/" + files.filePath(videoIndex)),
            length = files.fileSize(videoIndex),
            offset = files.fileOffset(videoIndex),
            pieceLength = info.pieceLength(),
        )
    }

    // ── Alert listener ────────────────────────────────────────────────────────

    private val torrentListener = object : AlertListener {
        override fun types() = intArrayOf(
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.TORRENT_ERROR.swig(),
            AlertType.FILE_ERROR.swig(),
        )

        override fun alert(alert: Alert<*>) {
            when (alert) {
                is MetadataReceivedAlert -> {
                    val h = alert.handle()
                    if (h == run.currentHandle() && safeIsValid(h)) {
                        runCatching { val inf = h.torrentFile(); if (inf != null) h.setSequentialRange(0, inf.numPieces() - 1) }
                        Timber.d("TorrentEngine: metadata received — ${runCatching { h.name }.getOrDefault("?")}")
                    }
                }
                is TorrentErrorAlert -> fail(alert.handle(), alert.error())
                // A full disk is only reported this way: libtorrent stops downloading but does
                // not put the torrent in an error state. Running out of memory is the one file
                // error it recovers from by itself.
                is FileErrorAlert ->
                    if (alert.error().value != OsConstants.ENOMEM) fail(alert.handle(), alert.error())
            }
        }

        private fun fail(handle: TorrentHandle, error: ErrorCode) {
            val message = error.message ?: "Unknown torrent error"
            val current = run.failTorrent(handle, message)
            Timber.e("TorrentEngine: torrent error — $message${if (current) "" else " (old torrent, ignored)"}")
        }
    }

    // Must stay below torrentListener: properties are initialized in order, and addListener()
    // silently ignores the null it would get from any earlier position.
    init { startSession() }
}
