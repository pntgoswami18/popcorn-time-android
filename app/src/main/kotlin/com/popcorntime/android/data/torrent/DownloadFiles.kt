package com.popcorntime.android.data.torrent

import kotlinx.coroutines.delay
import timber.log.Timber
import java.io.File

/** Deletes [target] only if it resolves strictly under [root] (never root itself). */
internal fun safeDeleteUnder(root: File, target: File) {
    if (!target.exists()) return
    val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return
    val targetCanonical = runCatching { target.canonicalFile }.getOrNull() ?: return
    if (targetCanonical == rootCanonical ||
        !targetCanonical.path.startsWith(rootCanonical.path + File.separator)
    ) {
        Timber.w(
            "deleteDownload: refusing to delete %s — not strictly under downloads root %s",
            targetCanonical, rootCanonical,
        )
        return
    }
    if (targetCanonical.isDirectory) targetCanonical.deleteRecursively() else targetCanonical.delete()
}

/**
 * Deletes the files of a torrent that was only just removed. libtorrent removes it in the
 * background and may write what it still had in memory after the first attempt, so look again.
 */
internal suspend fun deleteStoppedDownload(root: File, target: File) {
    repeat(DELETE_ATTEMPTS) {
        safeDeleteUnder(root, target)
        delay(DELETE_RETRY_MS)
        if (!target.exists()) return
    }
}

private const val DELETE_ATTEMPTS = 5
private const val DELETE_RETRY_MS = 500L
