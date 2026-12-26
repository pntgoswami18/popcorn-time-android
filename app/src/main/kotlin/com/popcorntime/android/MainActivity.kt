package com.popcorntime.android

import android.Manifest
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.accompanist.systemuicontroller.rememberSystemUiController
import com.popcorntime.android.data.preferences.ThemeMode
import com.popcorntime.android.data.preferences.ThemePrefsStore
import com.popcorntime.android.data.torrent.TorrentKind
import com.popcorntime.android.data.torrent.TorrentSession
import com.popcorntime.android.ui.main.MainScreen
import com.popcorntime.android.ui.theme.PopcornTimeTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var themePrefsStore: ThemePrefsStore
    @Inject lateinit var torrentSession: TorrentSession

    // The answer needs no handling: downloads run either way, just without a visible notification.
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private var _isPlayerVisible = false

    fun setPlayerVisible(visible: Boolean) {
        _isPlayerVisible = visible
    }

    private val _isInPip = mutableStateOf(false)
    val isInPip: androidx.compose.runtime.State<Boolean> get() = _isInPip

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        _isInPip.value = isInPictureInPictureMode
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (_isPlayerVisible && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        try {
            com.google.android.gms.cast.framework.CastContext.getSharedInstance(this)
        } catch (e: Exception) {
            // Cast not available on this device (no Google Play Services)
        }
        askForNotificationsOnFirstDownload()
        val isTv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        setContent {
            val themeMode by themePrefsStore.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
            PopcornTimeTheme(themeMode = themeMode) {
                val systemUiController = rememberSystemUiController()
                systemUiController.setSystemBarsColor(
                    color = androidx.compose.ui.graphics.Color.Transparent,
                    darkIcons = false,
                )
                Surface(modifier = Modifier.fillMaxSize()) {
                    MainScreen(isTv = isTv)
                }
            }
        }
    }

    /**
     * Asks for POST_NOTIFICATIONS (Android 13+) when a download starts, at most once per
     * process. Not for streams: the dialog would interrupt the player.
     */
    private fun askForNotificationsOnFirstDownload() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || notificationPermissionAsked) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                torrentSession.owner.first { it?.kind == TorrentKind.DOWNLOAD }
                if (!notificationPermissionAsked) {
                    notificationPermissionAsked = true
                    notificationPermissionLauncher.launch(permission)
                }
            }
        }
    }

    private companion object {
        var notificationPermissionAsked = false
    }
}
