package com.popcorntime.android.data.torrent

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.popcorntime.android.R
import com.popcorntime.android.domain.model.StreamState
import com.popcorntime.android.domain.model.Torrent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The way to start and stop torrents. Wraps [TorrentEngine] with ownership tracking
 * ([TorrentSlot]) and starts [TorrentService] so the torrent survives the app going to
 * the background.
 *
 * Nothing here stops the service: it watches [owner] and stops itself. Calling stopService()
 * right after startForegroundService() would crash the app if the service had not yet
 * reached startForeground().
 */
@Singleton
class TorrentSession @Inject constructor(
    private val torrentEngine: TorrentEngine,
    @ApplicationContext private val context: Context,
) {
    private val slot = TorrentSlot(onDownloadPreempted = ::showDownloadStopped, runner = object : TorrentRunner {
        override fun start(torrent: Torrent, saveDir: File?) {
            if (saveDir == null) torrentEngine.startStream(torrent)
            else torrentEngine.startStream(torrent, saveDir)
        }
        override fun stop() = torrentEngine.stopCurrent()
        override fun fail(message: String) = torrentEngine.setError(message)
    })

    val owner: StateFlow<TorrentOwner?> = slot.owner
    val state: StateFlow<StreamState> = torrentEngine.state

    fun startStream(torrent: Torrent, title: String): TorrentOwner =
        slot.start(TorrentKind.STREAM, title, torrent).also { startService() }

    fun startDownload(torrent: Torrent, title: String, saveDir: File): TorrentOwner =
        slot.start(TorrentKind.DOWNLOAD, title, torrent, saveDir).also { startService() }

    fun isOwnedBy(owner: TorrentOwner): Boolean = slot.isOwnedBy(owner)

    fun <T> ifOwnedBy(owner: TorrentOwner, block: () -> T): T? = slot.ifOwnedBy(owner, block)

    fun release(owner: TorrentOwner, error: String? = null): Boolean = slot.release(owner, error)

    /** Handles the notification's Stop action. [ownerId] is the owner the notification was showing. */
    fun stopFromNotification(ownerId: Long) {
        val current = owner.value ?: return
        if (current.id != ownerId) return
        // The player would show a spinner forever on Idle, so tell it what happened.
        val message = when (current.kind) {
            TorrentKind.STREAM -> context.getString(R.string.torrent_stream_stopped)
            TorrentKind.DOWNLOAD -> null
        }
        slot.release(current, message)
    }

    /** A failed download leaves the list, so say why. */
    fun showDownloadFailed(title: String, reason: String) =
        showToast(context.getString(R.string.torrent_download_failed, title, reason))

    /** A toast, because the user is already on their way to the player by now. */
    private fun showDownloadStopped(download: TorrentOwner) =
        showToast(context.getString(R.string.torrent_download_replaced, download.title))

    private fun showToast(message: String) {
        ContextCompat.getMainExecutor(context).execute {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun startService() {
        try {
            context.startForegroundService(Intent(context, TorrentService::class.java))
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException (Android 12+) when the app is in the
            // background. The torrent still runs for as long as the process does.
            Timber.w(e, "TorrentSession: could not start the foreground service")
        } catch (e: SecurityException) {
            Timber.w(e, "TorrentSession: could not start the foreground service")
        }
    }
}
