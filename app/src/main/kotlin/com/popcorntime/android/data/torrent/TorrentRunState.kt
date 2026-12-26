package com.popcorntime.android.data.torrent

import com.popcorntime.android.domain.model.StreamState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What [TorrentEngine] publishes about its single torrent, and the only way to change it.
 *
 * Every start and stop begins a new generation. Work belonging to an earlier one (a monitor
 * loop that has not noticed its cancellation, an alert already on its way) is refused, so it
 * can never write over the torrent that replaced it. Check and write happen under one lock.
 *
 * Lock order: [TorrentSlot]'s lock may be held when calling in here. The blocks run under this
 * lock, so they must be short and must not call back into the slot.
 *
 * [H] is the native torrent handle; a type parameter so this can be tested without libtorrent.
 */
internal class TorrentRunState<H : Any> {

    private val lock = Any()
    private var generation = 0L
    private var handle: H? = null

    private val _state = MutableStateFlow<StreamState>(StreamState.Idle)
    val state: StateFlow<StreamState> = _state.asStateFlow()

    private val _downloadedBytes = MutableStateFlow(0L)
    val downloadedBytes: StateFlow<Long> = _downloadedBytes.asStateFlow()

    private val _totalBytes = MutableStateFlow(0L)
    val totalBytes: StateFlow<Long> = _totalBytes.asStateFlow()

    /** Ends the current run, letting [cleanUp] dispose of its handle, and returns the new generation. */
    fun begin(initial: StreamState, cleanUp: (H?) -> Unit): Long = synchronized(lock) {
        val previous = handle
        handle = null
        generation++
        cleanUp(previous)
        _downloadedBytes.value = 0L
        _totalBytes.value = 0L
        _state.value = initial
        generation
    }

    /**
     * Runs [add] and remembers the handle it returns, or returns null without running it if
     * [generation] is over. Adding under the lock means a stop either comes first, and nothing
     * is added, or comes after, and finds the handle to remove.
     */
    fun attach(generation: Long, add: () -> H): H? = synchronized(lock) {
        if (generation != this.generation) return@synchronized null
        add().also { handle = it }
    }

    fun currentHandle(): H? = synchronized(lock) { handle }

    fun isCurrent(generation: Long): Boolean = synchronized(lock) { generation == this.generation }

    fun updateBytes(generation: Long, downloaded: Long, total: Long) = synchronized(lock) {
        if (generation == this.generation) {
            _downloadedBytes.value = downloaded
            _totalBytes.value = total
        }
    }

    /** Applies [transform] to the current state, unless [generation] is over. */
    fun update(generation: Long, transform: (StreamState) -> StreamState) = synchronized(lock) {
        if (generation == this.generation) _state.value = transform(_state.value)
    }

    /**
     * Reports an error of the torrent [source]; ignored unless that is the current torrent.
     * The first error stays: a full disk is followed by others that say nothing useful.
     */
    fun failTorrent(source: H, message: String): Boolean = synchronized(lock) {
        if (handle != source) return@synchronized false
        if (_state.value !is StreamState.Error) _state.value = StreamState.Error(message)
        true
    }

    /** Shows an error whatever is running. */
    fun setError(message: String) = synchronized(lock) {
        _state.value = StreamState.Error(message)
    }
}
