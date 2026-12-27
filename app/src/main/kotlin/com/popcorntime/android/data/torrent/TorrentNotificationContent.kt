package com.popcorntime.android.data.torrent

import com.popcorntime.android.domain.model.StreamState

/** What the foreground notification shows. [percent] is null until the first data arrives. */
data class TorrentNotificationContent(
    val ownerId: Long,
    val title: String,
    val phase: Phase,
    val percent: Int?,
    val speedBps: Long,
) {
    enum class Phase { DOWNLOADING, BUFFERING, STREAMING }
}

/**
 * Returns the notification for the current torrent, or null when the service has nothing
 * to do: the slot is free, or its torrent failed and will not make further progress.
 */
fun torrentNotificationContent(owner: TorrentOwner?, state: StreamState): TorrentNotificationContent? {
    if (owner == null) return null
    val progress: Float
    val speed: Long
    when (state) {
        is StreamState.Error -> return null
        is StreamState.Idle -> { progress = 0f; speed = 0L }
        is StreamState.Buffering -> { progress = state.progress; speed = state.downloadSpeed }
        is StreamState.Ready -> { progress = state.progress; speed = state.downloadSpeed }
    }
    return TorrentNotificationContent(
        ownerId = owner.id,
        title = owner.title,
        phase = when {
            owner.kind == TorrentKind.DOWNLOAD -> TorrentNotificationContent.Phase.DOWNLOADING
            state is StreamState.Ready -> TorrentNotificationContent.Phase.STREAMING
            else -> TorrentNotificationContent.Phase.BUFFERING
        },
        percent = if (progress > 0f) (progress * 100).toInt().coerceIn(0, 100) else null,
        speedBps = speed,
    )
}
