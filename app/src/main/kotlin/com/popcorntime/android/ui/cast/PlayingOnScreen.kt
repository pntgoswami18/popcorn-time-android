package com.popcorntime.android.ui.cast

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.popcorntime.android.R
import com.popcorntime.android.domain.model.CastTarget

/** Covers the paused video while another app or device plays it. */
@Composable
fun PlayingOnScreen(
    target: CastTarget,
    title: String,
    onPlayHere: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val targetName = when (target) {
        is CastTarget.Chromecast -> target.deviceName ?: stringResource(R.string.cast_target_chromecast)
        is CastTarget.Kodi -> stringResource(R.string.cast_target_kodi, target.host)
        is CastTarget.Dlna -> target.rendererName
        is CastTarget.ExternalPlayer -> target.appName ?: stringResource(R.string.cast_target_external)
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures {} } // don't reach the player underneath
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Icon(
            Icons.Default.CastConnected,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(48.dp),
        )
        Text(
            stringResource(R.string.cast_playing_on, targetName),
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Text(
            title,
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onPlayHere) { Text(stringResource(R.string.cast_play_here)) }
    }
}
