package com.popcorntime.android.data.torrent

import com.popcorntime.android.domain.model.StreamState
import java.io.File

sealed interface DownloadOutcome {
    data object InProgress : DownloadOutcome
    data class Complete(val filePath: String) : DownloadOutcome
    data class Failed(val message: String) : DownloadOutcome

    /** Cancelled, stopped from the notification, or preempted by a stream. */
    data object Lost : DownloadOutcome
}

/**
 * Decides where a download stands from a snapshot of the engine.
 *
 * [ownsSlot] comes first: once something else has the slot, [state] describes that other
 * torrent and must not be read as this download's progress.
 *
 * Completion needs every wanted byte, not "99 %", because the torrent is stopped as soon as
 * the download completes. [videoFilePath] must lie inside [saveDir], so a late state from a
 * previous torrent can never complete this download with the wrong file.
 */
internal fun downloadOutcome(
    ownsSlot: Boolean,
    state: StreamState,
    downloadedBytes: Long,
    totalBytes: Long,
    saveDir: File,
    videoFilePath: () -> String?,
): DownloadOutcome {
    if (!ownsSlot) return DownloadOutcome.Lost
    return when (state) {
        is StreamState.Error -> DownloadOutcome.Failed(state.message)
        is StreamState.Idle -> DownloadOutcome.Lost
        is StreamState.Buffering -> DownloadOutcome.InProgress
        is StreamState.Ready -> {
            if (totalBytes <= 0L || downloadedBytes < totalBytes) return DownloadOutcome.InProgress
            completedPath(saveDir, videoFilePath())
                ?.let { DownloadOutcome.Complete(it) }
                ?: DownloadOutcome.InProgress
        }
    }
}

private fun completedPath(saveDir: File, videoFilePath: String?): String? {
    if (videoFilePath == null) {
        // The engine lost track of the file. Its folder is still good enough to play from,
        // provided something was actually written there.
        return saveDir.absolutePath.takeIf { saveDir.walkTopDown().any { it.isFile } }
    }
    val root = saveDir.canonicalFile
    val file = File(videoFilePath).canonicalFile
    return videoFilePath.takeIf { file != root && file.startsWith(root) }
}
