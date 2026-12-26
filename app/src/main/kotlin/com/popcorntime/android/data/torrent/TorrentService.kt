package com.popcorntime.android.data.torrent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import com.popcorntime.android.R
import com.popcorntime.android.data.cast.CastManager
import com.popcorntime.android.data.preferences.TorrentPrefsStore
import com.popcorntime.android.data.remote.PlaybackController
import com.popcorntime.android.domain.model.CastState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Foreground service that keeps the process, CPU and Wi-Fi alive while a stream or a
 * download is running, and shows its progress.
 *
 * It is started by [TorrentSession] and stops itself once the session has no running
 * torrent; nobody else stops it. All of its own work happens on the main thread, so
 * deciding to stop cannot interleave with onStartCommand.
 */
@AndroidEntryPoint
class TorrentService : Service() {

    @Inject lateinit var torrentEngine: TorrentEngine
    @Inject lateinit var torrentSession: TorrentSession
    @Inject lateinit var torrentPrefsStore: TorrentPrefsStore
    @Inject lateinit var playbackController: PlaybackController
    @Inject lateinit var castManager: CastManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var speedLimitJob: Job? = null
    private var updatesJob: Job? = null
    private var lastStartId = 0
    private lateinit var powerLocks: TorrentPowerLocks

    companion object {
        const val CHANNEL_ID = "torrent_stream"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.popcorntime.android.STOP_TORRENT"
        private const val EXTRA_OWNER_ID = "owner_id"
        private const val NOTIFICATION_INTERVAL_MS = 2_000L
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        powerLocks = TorrentPowerLocks(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_STOP) {
            torrentSession.stopFromNotification(intent.getLongExtra(EXTRA_OWNER_ID, -1L))
        }

        // Always enter the foreground, even if the torrent is already gone again: the system
        // crashes the app when a startForegroundService() call is not answered this way.
        val content = currentContent()
        val inForeground = enterForeground(content)
        if (content == null || !inForeground) {
            stopWhenDone()
        } else {
            updatePowerLocks()
            applySpeedLimits()
            observeTorrent()
        }
        // Not sticky: a torrent does not survive process death, so a restarted service would
        // have nothing to do.
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        // Deliberately does NOT touch the engine. It is a process-wide singleton that
        // outlives this service, and whoever owns the torrent stops it. onDestroy also runs
        // asynchronously, so stopping here could kill a torrent that was just started.
        serviceScope.cancel()
        powerLocks.release()
        super.onDestroy()
    }

    private fun currentContent(): TorrentNotificationContent? =
        torrentNotificationContent(torrentSession.owner.value, torrentSession.state.value)

    private fun enterForeground(content: TorrentNotificationContent?): Boolean = try {
        startForeground(NOTIFICATION_ID, buildNotification(content))
        true
    } catch (e: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException on Android 12+.
        Timber.w(e, "TorrentService: not allowed to enter the foreground")
        false
    } catch (e: SecurityException) {
        Timber.w(e, "TorrentService: not allowed to enter the foreground")
        false
    }

    private fun observeTorrent() {
        if (updatesJob?.isActive == true) return
        updatesJob = serviceScope.launch {
            // The combined value is only a trigger. It can pair a new owner with the previous
            // torrent's state, so both collectors re-read the current values.
            val changes = combine(torrentSession.owner, torrentSession.state) { owner, state ->
                torrentNotificationContent(owner, state)
            }.distinctUntilChanged()
            launch {
                changes.collect { if (currentContent() == null) stopWhenDone() }
            }
            launch {
                merge(
                    torrentSession.owner,
                    torrentSession.state,
                    torrentEngine.downloadedBytes,
                    torrentEngine.totalBytes,
                    playbackController.isPaused,
                    castManager.castState,
                ).collect { updatePowerLocks() }
            }
            launch {
                val notificationManager = getSystemService(NotificationManager::class.java)
                changes.conflate().collect {
                    currentContent()?.let { notificationManager.notify(NOTIFICATION_ID, buildNotification(it)) }
                    delay(NOTIFICATION_INTERVAL_MS)
                }
            }
        }
    }

    private fun updatePowerLocks() {
        val needed = needsPowerLocks(
            owner = torrentSession.owner.value,
            state = torrentSession.state.value,
            downloadedBytes = torrentEngine.downloadedBytes.value,
            totalBytes = torrentEngine.totalBytes.value,
            isPaused = playbackController.isPaused.value,
            isCasting = castManager.castState.value is CastState.Connected,
        )
        if (needed) powerLocks.acquire() else powerLocks.release()
    }

    /**
     * Passing the start id means the system ignores this if another start is already on its
     * way, in which case onStartCommand runs again and picks everything back up.
     */
    private fun stopWhenDone() {
        updatesJob?.cancel()
        updatesJob = null
        speedLimitJob?.cancel()
        speedLimitJob = null
        powerLocks.release()
        stopSelf(lastStartId)
    }

    // Note: this service deliberately does NOT touch the remote control server. Its lifecycle
    // is owned solely by RemoteControlServerController, driven by the user's settings toggle
    // (privacy: the API must never run unless explicitly enabled).
    private fun applySpeedLimits() {
        if (speedLimitJob?.isActive == true) return
        speedLimitJob = serviceScope.launch {
            combine(torrentPrefsStore.maxDownloadKbps, torrentPrefsStore.maxUploadKbps) { dl, ul -> dl to ul }
                .collect { (dl, ul) -> torrentEngine.applySpeedLimits(dl, ul) }
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.torrent_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = getString(R.string.torrent_channel_description) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(content: TorrentNotificationContent?): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
        if (content == null) {
            return builder.setContentTitle(getString(R.string.torrent_notification_stopping)).build()
        }
        if (content.phase == TorrentNotificationContent.Phase.DOWNLOADING) {
            builder.setSmallIcon(android.R.drawable.stat_sys_download)
        }
        return builder
            .setContentTitle(content.title.ifBlank { getString(R.string.torrent_channel_name) })
            .setContentText(contentText(content))
            .setProgress(100, content.percent ?: 0, content.percent == null)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.torrent_notification_action_stop),
                stopIntent(content.ownerId),
            )
            .build()
    }

    private fun contentText(content: TorrentNotificationContent): String {
        val phase = getString(
            when (content.phase) {
                TorrentNotificationContent.Phase.DOWNLOADING -> R.string.torrent_notification_downloading
                TorrentNotificationContent.Phase.BUFFERING -> R.string.torrent_notification_buffering
                TorrentNotificationContent.Phase.STREAMING -> R.string.torrent_notification_streaming
            }
        )
        val percent = content.percent ?: return phase
        return getString(
            R.string.torrent_notification_progress,
            phase,
            percent,
            Formatter.formatShortFileSize(this, content.speedBps),
        )
    }

    /** The owner id is also the request code, so a stale notification cannot stop a newer torrent. */
    private fun stopIntent(ownerId: Long): PendingIntent = PendingIntent.getService(
        this,
        ownerId.toInt(),
        Intent(this, TorrentService::class.java)
            .setAction(ACTION_STOP)
            .putExtra(EXTRA_OWNER_ID, ownerId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openAppIntent(): PendingIntent? =
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(
                this,
                0,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
}
