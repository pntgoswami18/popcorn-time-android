package com.popcorntime.android.data.torrent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.popcorntime.android.data.preferences.TorrentPrefsStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service that keeps the torrent engine alive when the user
 * backgrounds the app during streaming or seeding.
 */
@AndroidEntryPoint
class TorrentService : Service() {

    @Inject lateinit var torrentEngine: TorrentEngine
    @Inject lateinit var torrentPrefsStore: TorrentPrefsStore

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var speedLimitJob: Job? = null

    companion object {
        const val CHANNEL_ID = "torrent_stream"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.popcorntime.android.STOP_TORRENT"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Must call startForeground before stopSelf on Android 12+
            startForeground(NOTIFICATION_ID, buildNotification("Stopping…"))
            torrentEngine.stopCurrent()
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification("Streaming…"))
        // Note: this service deliberately does NOT touch the remote control
        // server. Its lifecycle is owned solely by RemoteControlServerController,
        // driven by the user's settings toggle (privacy: the API must never run
        // unless explicitly enabled).
        speedLimitJob?.cancel()
        speedLimitJob = serviceScope.launch {
            combine(torrentPrefsStore.maxDownloadKbps, torrentPrefsStore.maxUploadKbps) { dl, ul -> dl to ul }
                .collect { (dl, ul) -> torrentEngine.applySpeedLimits(dl, ul) }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        // Deliberately does NOT touch the engine. It is a process-wide singleton that
        // outlives this service, and whoever stops the service stops the torrent first.
        // onDestroy also runs asynchronously, so stopping here could kill a stream that
        // was started just after stopService().
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Torrent Stream",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "Active torrent download / stream" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Popcorn Time")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
}
