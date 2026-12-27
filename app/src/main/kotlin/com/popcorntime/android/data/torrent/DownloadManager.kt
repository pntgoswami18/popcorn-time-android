package com.popcorntime.android.data.torrent

import android.content.Context
import com.popcorntime.android.data.db.dao.DownloadDao
import com.popcorntime.android.data.db.entity.DownloadEntity
import com.popcorntime.android.domain.model.StreamState
import com.popcorntime.android.domain.model.Torrent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

data class DownloadStats(
    val imdbId: String,
    val progress: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val downloadSpeedBps: Long,
)

@Singleton
class DownloadManager @Inject constructor(
    private val torrentEngine: TorrentEngine,
    private val torrentSession: TorrentSession,
    private val downloadDao: DownloadDao,
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val downloads: StateFlow<List<DownloadEntity>> = downloadDao.observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val activeDownloadImdbId: AtomicReference<String?> = AtomicReference(null)
    private val inFlightIds = Collections.synchronizedSet(mutableSetOf<String>())

    /** The engine slot each started download holds. Releasing it stops the torrent, but only
     *  if the download still owns it, so we never stop one that belongs to a stream. */
    private val torrentOwners = ConcurrentHashMap<String, TorrentOwner>()

    /** Observable mirror of [activeDownloadImdbId] so the UI can tell which incomplete
     *  entity is the actively-downloading one even before stats start arriving. */
    private val _activeImdbId = MutableStateFlow<String?>(null)
    val activeImdbId: StateFlow<String?> = _activeImdbId.asStateFlow()

    private val _activeDownloadStats = MutableStateFlow<DownloadStats?>(null)
    val activeDownloadStats: StateFlow<DownloadStats?> = _activeDownloadStats.asStateFlow()

    init {
        // Clean up any in-progress rows from a previous session
        scope.launch {
            downloadDao.deleteIncomplete()
        }
    }

    /**
     * Starts downloading [imdbId]. Only ONE download may run at a time: the torrent
     * engine has a single slot, so a second concurrent download would preempt (and
     * corrupt the bookkeeping of) the first.
     *
     * @param file the file to download when the torrent is a season pack; blank for the largest.
     * @return false if another download is already in progress (nothing was started);
     *   the caller should surface this to the user.
     */
    fun startDownload(
        imdbId: String,
        title: String,
        magnetUrl: String,
        quality: String = "",
        file: String = "",
    ): Boolean {
        // Claim the single download slot synchronously so two rapid calls can't both start.
        synchronized(inFlightIds) {
            if (inFlightIds.isNotEmpty()) return false // a download is already in progress
            inFlightIds.add(imdbId)
        }
        scope.launch {
            if (downloads.value.any { it.imdbId == imdbId }) {
                inFlightIds.remove(imdbId)
                return@launch
            }
            var owner: TorrentOwner? = null
            try {
                // Set activeDownloadImdbId BEFORE any suspend call so that cancelDownload's
                // compareAndSet can always find it from the moment this try body begins.
                // The finally block always clears it regardless of how we exit.
                activeDownloadImdbId.set(imdbId)
                _activeImdbId.value = imdbId
                // Each download gets its own subdirectory so deleting one download can
                // never touch another download's files (or the shared downloads root).
                val saveDir = File(downloadsRootDir(), imdbId).also { it.mkdirs() }
                val entity = DownloadEntity(
                    imdbId = imdbId,
                    title = title,
                    magnetUrl = magnetUrl,
                    quality = quality,
                    filePath = saveDir.absolutePath,
                )
                downloadDao.insert(entity)
                // If cancelDownload fired concurrently it removed imdbId from inFlightIds
                // and cleared activeDownloadImdbId via CAS. Re-check both: if we're no
                // longer active or in-flight, abort.
                if (imdbId !in inFlightIds || activeDownloadImdbId.get() != imdbId) {
                    downloadDao.delete(imdbId)
                    return@launch
                }
                val torrent = Torrent(
                    url = magnetUrl,
                    magnet = magnetUrl,
                    quality = quality,
                    type = "download",
                    size = 0L,
                    fileSize = "",
                    seeds = 0,
                    peers = 0,
                    hash = "",
                    file = file,
                )
                owner = torrentSession.startDownload(torrent, title, saveDir)
                torrentOwners[imdbId] = owner
                // Re-check cancellation one last time: a cancel that ran before the line
                // above found no owner to release.
                if (imdbId !in inFlightIds || activeDownloadImdbId.get() != imdbId) {
                    downloadDao.delete(imdbId)
                    return@launch
                }
                when (val outcome = awaitOutcome(imdbId, owner, saveDir)) {
                    is DownloadOutcome.Complete -> {
                        // Guard: only mark complete while we're still the active download.
                        if (activeDownloadImdbId.get() == imdbId) {
                            downloadDao.markComplete(imdbId, outcome.filePath, System.currentTimeMillis())
                        } else {
                            // Cancelled while finishing — make sure no zombie row remains.
                            downloadDao.delete(imdbId)
                        }
                    }
                    is DownloadOutcome.Failed -> {
                        downloadDao.delete(imdbId)
                        // Keep the error visible: a player may be the one that reported it.
                        torrentSession.release(owner, error = outcome.message)
                        // Without its row the user could no longer delete these files, and the
                        // usual cause is a full disk.
                        safeDeleteUnder(downloadsRootDir(), saveDir)
                        torrentSession.showDownloadFailed(title, outcome.message)
                    }
                    else -> downloadDao.delete(imdbId)
                }
            } finally {
                // Always clean up, even if an uncaught exception escapes the try body
                // (e.g. torrentEngine.startStream throws). Without this, activeDownloadImdbId
                // would stay set permanently and startDownload would reject every future
                // download as "already in progress".
                _activeDownloadStats.value = null
                // Stops the torrent (and with it the foreground service) if it is still ours.
                owner?.let {
                    torrentOwners.remove(imdbId, it)
                    torrentSession.release(it)
                }
                activeDownloadImdbId.compareAndSet(imdbId, null)
                _activeImdbId.compareAndSet(imdbId, null)
                inFlightIds.remove(imdbId)
            }
        }
        return true
    }

    fun cancelDownload(imdbId: String) {
        // Removing from inFlightIds is the cancellation signal: startDownload re-checks
        // membership at its guard points (after the DB insert and right before
        // startStream) and aborts if the id is gone.
        inFlightIds.remove(imdbId)
        scope.launch {
            releaseEngine(imdbId)
            downloadDao.delete(imdbId)
        }
    }

    /** Publishes live stats until the download completes, fails or loses the engine. */
    private suspend fun awaitOutcome(imdbId: String, owner: TorrentOwner, saveDir: File): DownloadOutcome =
        // The owner is part of the trigger because a stream replacing this download can be
        // conflated into a single Buffering -> Buffering change. Ownership itself is read
        // together with the engine values, since combine() may pair old with new.
        combine(torrentSession.owner, torrentEngine.state) { _, state ->
            torrentSession.ifOwnedBy(owner) {
                val downloaded = torrentEngine.downloadedBytes.value
                val total = torrentEngine.totalBytes.value
                publishStats(imdbId, state, downloaded, total)
                downloadOutcome(
                    ownsSlot = true,
                    state = state,
                    downloadedBytes = downloaded,
                    totalBytes = total,
                    saveDir = saveDir,
                    videoFilePath = torrentEngine::getVideoFilePath,
                )
            } ?: DownloadOutcome.Lost
        }.first { it != DownloadOutcome.InProgress }

    private fun publishStats(imdbId: String, state: StreamState, downloaded: Long, total: Long) {
        val (progress, speed) = when (state) {
            is StreamState.Buffering -> state.progress to state.downloadSpeed
            is StreamState.Ready -> state.progress to state.downloadSpeed
            else -> return
        }
        _activeDownloadStats.value = DownloadStats(
            imdbId = imdbId,
            progress = progress,
            downloadedBytes = downloaded,
            totalBytes = total,
            downloadSpeedBps = speed,
        )
    }

    /** Stops the engine if it is running this download, and gives up the active slot. */
    private fun releaseEngine(imdbId: String) {
        if (activeDownloadImdbId.compareAndSet(imdbId, null)) {
            _activeImdbId.compareAndSet(imdbId, null)
        }
        torrentOwners.remove(imdbId)?.let { torrentSession.release(it) }
    }

    fun deleteDownload(imdbId: String) {
        // Signal any in-progress download to abort before touching files.
        inFlightIds.remove(imdbId)
        scope.launch {
            releaseEngine(imdbId)
            val entity = downloads.value.find { it.imdbId == imdbId }
            val root = downloadsRootDir()
            // New layout: every download lives in its own <root>/<imdbId> subdirectory.
            safeDeleteUnder(root, File(root, imdbId))
            // Also honour the stored path (completed rows point at the video file; legacy
            // rows may point elsewhere). safeDeleteUnder refuses anything that is the
            // shared root itself or escapes it, so old rows that stored the shared root
            // only lose their DB row — never the other downloads.
            entity?.filePath?.let { safeDeleteUnder(root, File(it)) }
            downloadDao.delete(imdbId)
        }
    }

    private fun downloadsRootDir(): File =
        context.getExternalFilesDir("downloads") ?: context.filesDir

    /** Deletes [target] only if it resolves strictly under [root] (never root itself). */
    private fun safeDeleteUnder(root: File, target: File) {
        if (!target.exists()) return
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return
        val targetCanonical = runCatching { target.canonicalFile }.getOrNull() ?: return
        if (targetCanonical == rootCanonical ||
            !targetCanonical.path.startsWith(rootCanonical.path + File.separator)
        ) {
            Timber.w(
                "deleteDownload: refusing to delete %s — not strictly under downloads root %s",
                targetCanonical, rootCanonical,
            )
            return
        }
        if (targetCanonical.isDirectory) targetCanonical.deleteRecursively() else targetCanonical.delete()
    }
}
