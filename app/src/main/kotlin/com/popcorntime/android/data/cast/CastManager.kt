package com.popcorntime.android.data.cast

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.popcorntime.android.R
import com.popcorntime.android.data.torrent.TorrentStreamServer
import com.popcorntime.android.domain.model.CastState
import com.popcorntime.android.domain.model.CastTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

class CastManager constructor(
    private val context: Context,
    private val kodiCaster: KodiCaster,
    private val dlnaCaster: DlnaCaster,
    val dlnaDiscovery: DlnaDiscovery,
    val chromeCaster: ChromecastCaster,
    private val streamServer: TorrentStreamServer,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _castState = MutableStateFlow<CastState>(CastState.Idle)
    val castState: StateFlow<CastState> = _castState.asStateFlow()

    /** Tracks the last active DLNA renderer for cleanup in disconnect(). */
    private var activeDlnaRenderer: DlnaRenderer? = null

    /** Tracks the last active Kodi for cleanup in disconnect(). */
    private var activeKodi: CastTarget.Kodi? = null

    /** The request to a Kodi or DLNA device that may still be running. */
    private var castJob: Job? = null

    private var isPickingPlayer = false
    private var isReceiverRegistered = false

    init {
        // The Chromecast was disconnected from the notification, the TV or another phone.
        scope.launch {
            chromeCaster.activeSession.collect { session ->
                if (session == null && isPlayingOnChromecast()) _castState.value = CastState.Idle
            }
        }
    }

    /** Replaces 127.0.0.1 with the device's real LAN IP so external receivers can reach NanoHTTPD. */
    @Suppress("DEPRECATION")
    fun toLanUrl(streamUrl: String): String {
        val lanIp = getLanIp() ?: return streamUrl
        return streamUrl.replace("127.0.0.1", lanIp)
    }

    private fun getLanIp(): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // API 31+: use ConnectivityManager
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
            val network = cm.activeNetwork ?: return null
            val linkProps = cm.getLinkProperties(network) ?: return null
            linkProps.linkAddresses
                .map { it.address }
                .filterIsInstance<java.net.Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
        } else {
            // API 26–30: WifiManager still works
            @Suppress("DEPRECATION")
            val wifiManager = context.getSystemService(android.net.wifi.WifiManager::class.java) ?: return null
            @Suppress("DEPRECATION")
            val ip = wifiManager.connectionInfo?.ipAddress ?: return null
            if (ip == 0) return null
            "${ip and 0xff}.${(ip shr 8) and 0xff}.${(ip shr 16) and 0xff}.${(ip shr 24) and 0xff}"
        }
    }

    fun castToChromecast(streamUrl: String, title: String) {
        stopPrevious(keepChromecast = true)
        val loaded = chromeCaster.load(toLanUrl(streamUrl), title) {
            if (isPlayingOnChromecast()) fail(R.string.cast_error_no_response)
        }
        if (loaded) {
            _castState.value = CastState.Connected(CastTarget.Chromecast(chromeCaster.deviceName))
        } else {
            fail(R.string.cast_error_no_chromecast)
        }
    }

    /** Asks which app to use. The state changes only once one has been picked. */
    fun castToExternalPlayer(streamUrl: String, title: String) {
        registerPlayerPickedReceiver()
        // 127.0.0.1 is fine for external players on the same device
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse(streamServer.titledUrl(streamUrl, title)), "video/*")
            .putExtra("title", title) // read by VLC, MX Player and others
        val picked = PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION_PLAYER_PICKED).setPackage(context.packageName),
            // Mutable, because the system adds the picked app.
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0),
        )
        val chooser = Intent
            .createChooser(view, context.getString(R.string.cast_choose_player), picked.intentSender)
            // NO_USER_ACTION: our player must not go into picture-in-picture over the other one.
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        isPickingPlayer = true
        try {
            context.startActivity(chooser)
        } catch (e: ActivityNotFoundException) {
            isPickingPlayer = false
            fail(R.string.cast_error_no_player)
        }
    }

    private fun registerPlayerPickedReceiver() {
        if (isReceiverRegistered) return
        isReceiverRegistered = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!isPickingPlayer) return // the player was closed in the meantime
                isPickingPlayer = false
                stopPrevious()
                val component = IntentCompat.getParcelableExtra(
                    intent, Intent.EXTRA_CHOSEN_COMPONENT, ComponentName::class.java,
                )
                _castState.value = CastState.Connected(CastTarget.ExternalPlayer(component?.let(::appName)))
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(ACTION_PLAYER_PICKED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun appName(component: ComponentName): String? = runCatching {
        val packageManager = context.packageManager
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(component.packageName, 0)).toString()
    }.getOrNull()

    fun castToKodi(streamUrl: String, title: String, host: String, port: Int) {
        val target = CastTarget.Kodi(host, port)
        stopPrevious(keepKodi = target)
        activeKodi = target
        val url = toLanUrl(streamServer.titledUrl(streamUrl, title))
        cast(target) { kodiCaster.openUrl(host, port, url) }
    }

    fun castToDlna(streamUrl: String, title: String, renderer: DlnaRenderer) {
        stopPrevious(keepDlna = renderer)
        activeDlnaRenderer = renderer
        val url = toLanUrl(streamServer.titledUrl(streamUrl, title))
        val mimeType = streamServer.mimeType()
        cast(CastTarget.Dlna(renderer.name)) { dlnaCaster.playUrl(renderer, url, title, mimeType) }
    }

    private fun cast(target: CastTarget, request: suspend () -> Result<Unit>) {
        castJob = scope.launch {
            val result = request()
            ensureActive() // the casters turn cancellation into a failure
            _castState.value = result.fold(
                onSuccess = { CastState.Connected(target) },
                onFailure = {
                    Timber.w(it, "Casting to $target failed")
                    CastState.Error(it.message ?: context.getString(R.string.cast_error_no_response))
                },
            )
        }
    }

    private fun fail(@StringRes reason: Int) {
        _castState.value = CastState.Error(context.getString(reason))
    }

    fun dismissError() {
        if (_castState.value is CastState.Error) _castState.value = CastState.Idle
    }

    private fun isPlayingOnChromecast() =
        (_castState.value as? CastState.Connected)?.target is CastTarget.Chromecast

    /** Stops whatever plays now, except on the device that is about to play the next stream. */
    private fun stopPrevious(
        keepChromecast: Boolean = false,
        keepKodi: CastTarget.Kodi? = null,
        keepDlna: DlnaRenderer? = null,
    ) {
        castJob?.cancel()
        isPickingPlayer = false
        activeKodi?.takeIf { it != keepKodi }?.let { scope.launch { kodiCaster.stop(it.host, it.port) } }
        activeKodi = null
        activeDlnaRenderer?.takeIf { it != keepDlna }?.let { scope.launch { dlnaCaster.stop(it) } }
        activeDlnaRenderer = null
        if (!keepChromecast && isPlayingOnChromecast()) chromeCaster.stop()
    }

    fun disconnect() {
        stopPrevious()
        chromeCaster.stop()
        _castState.value = CastState.Idle
    }

    private companion object {
        const val ACTION_PLAYER_PICKED = "com.popcorntime.android.EXTERNAL_PLAYER_PICKED"
    }
}
