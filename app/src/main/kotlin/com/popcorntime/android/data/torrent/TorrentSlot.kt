package com.popcorntime.android.data.torrent

import com.popcorntime.android.domain.model.Torrent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class TorrentKind { STREAM, DOWNLOAD }

/** Proof that whoever holds it started the torrent. [id] is unique per start. */
data class TorrentOwner(
    val id: Long,
    val kind: TorrentKind,
    val title: String,
)

/** The engine operations [TorrentSlot] needs; lets the slot be tested without libtorrent. */
interface TorrentRunner {
    /** Replaces whatever is running. A null [saveDir] means the streaming cache. */
    fun start(torrent: Torrent, saveDir: File?)
    fun stop()
    fun fail(message: String)
}

/**
 * Tracks who owns the engine's single torrent slot.
 *
 * A new start always takes the slot from the previous owner. Only the current owner can
 * stop the torrent, so a player that lost (or never had) the slot cannot stop a download.
 *
 * Ownership is always written BEFORE the engine is touched. An observer that sees an engine
 * state caused by a new owner is therefore guaranteed to also see that new owner in [owner],
 * even if the intermediate Idle state was conflated away.
 */
class TorrentSlot(
    private val runner: TorrentRunner,
    /** Called when a stream takes the slot from a download, which is lost. Runs under the lock. */
    private val onDownloadPreempted: (TorrentOwner) -> Unit = {},
) {

    private val lock = Any()
    private var lastId = 0L

    private val _owner = MutableStateFlow<TorrentOwner?>(null)
    val owner: StateFlow<TorrentOwner?> = _owner.asStateFlow()

    fun start(
        kind: TorrentKind,
        title: String,
        torrent: Torrent,
        saveDir: File? = null,
    ): TorrentOwner = synchronized(lock) {
        val previous = _owner.value
        val next = TorrentOwner(++lastId, kind, title)
        _owner.value = next
        try {
            runner.start(torrent, saveDir)
        } catch (e: Throwable) {
            _owner.value = null
            throw e
        }
        if (kind == TorrentKind.STREAM && previous?.kind == TorrentKind.DOWNLOAD) onDownloadPreempted(previous)
        next
    }

    fun isOwnedBy(owner: TorrentOwner): Boolean = _owner.value == owner

    /**
     * Stops the torrent if [owner] still owns the slot; otherwise does nothing.
     * With an [error], the engine is left showing that error instead of Idle.
     *
     * @return whether the torrent was stopped
     */
    fun release(owner: TorrentOwner, error: String? = null): Boolean = synchronized(lock) {
        if (_owner.value != owner) return@synchronized false
        _owner.value = null
        runner.stop()
        if (error != null) runner.fail(error)
        true
    }

    /** Runs [block] with the slot guaranteed not to change hands, or returns null if it already did. */
    fun <T> ifOwnedBy(owner: TorrentOwner, block: () -> T): T? = synchronized(lock) {
        if (_owner.value == owner) block() else null
    }
}
