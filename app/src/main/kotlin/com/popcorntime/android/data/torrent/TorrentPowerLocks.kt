package com.popcorntime.android.data.torrent

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager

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
