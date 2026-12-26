package com.popcorntime.android.data.torrent

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import com.popcorntime.android.domain.model.StreamState

/**
 * Whether the current torrent still needs the device kept awake. A download always does. A
 * stream does until it is complete, except while the user has paused it. While casting it
 * always does, since the other device plays from this one.
 *
 * [isPaused] must mean paused by the user, not merely waiting for data: that is exactly when
 * the torrent has to keep going.
 */
internal fun needsPowerLocks(
    owner: TorrentOwner?,
    state: StreamState,
    downloadedBytes: Long,
    totalBytes: Long,
    isPaused: Boolean,
    isCasting: Boolean,
): Boolean = when {
    owner == null || state is StreamState.Error -> false
    owner.kind == TorrentKind.DOWNLOAD || isCasting || state !is StreamState.Ready -> true
    else -> !isPaused && (totalBytes <= 0L || downloadedBytes < totalBytes)
}

/**
 * Keeps the CPU and Wi-Fi awake while a torrent runs with the screen off. A foreground
 * service alone keeps the process alive but does not stop the CPU from sleeping.
 *
 * Owned by [TorrentService], which releases it when it has nothing to do and in onDestroy.
 */
internal class TorrentPowerLocks(context: Context) {

    private val wakeLock: PowerManager.WakeLock? =
        context.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PopcornTime:torrent")
            ?.apply { setReferenceCounted(false) }

    // The suggested replacement, WIFI_MODE_FULL_LOW_LATENCY, only works with the screen on.
    @Suppress("DEPRECATION")
    private val wifiLock: WifiManager.WifiLock? =
        context.applicationContext.getSystemService(WifiManager::class.java)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "PopcornTime:torrent")
            ?.apply { setReferenceCounted(false) }

    // No timeout: a download has no known upper bound, and the service releases it on every path.
    @Suppress("WakelockTimeout")
    fun acquire() {
        wakeLock?.let { if (!it.isHeld) it.acquire() }
        wifiLock?.let { if (!it.isHeld) it.acquire() }
    }

    fun release() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
    }
}
