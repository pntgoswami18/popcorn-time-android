package com.popcorntime.android.data.torrent

import com.popcorntime.android.domain.model.StreamState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeedsPowerLocksTest {

    private val stream = TorrentOwner(1L, TorrentKind.STREAM, "Stream")
    private val download = TorrentOwner(2L, TorrentKind.DOWNLOAD, "Download")
    private val buffering = StreamState.Buffering(0f, 0L, 0L, 0, 0)
    private val ready = StreamState.Ready("url", 0L, 0L, 0, 0, 0.5f)

    private fun needed(
        owner: TorrentOwner? = stream,
        state: StreamState = ready,
        downloaded: Long = 50L,
        total: Long = 100L,
        isPaused: Boolean = false,
        isCasting: Boolean = false,
    ) = needsPowerLocks(owner, state, downloaded, total, isPaused, isCasting)

    @Test
    fun `nothing running needs no locks`() {
        assertFalse(needed(owner = null))
        assertFalse(needed(state = StreamState.Error("x")))
        assertFalse(needed(owner = download, state = StreamState.Error("x")))
    }

    @Test
    fun `an incomplete stream needs them until paused`() {
        assertTrue(needed())
        assertFalse(needed(isPaused = true))
    }

    @Test
    fun `a stream that has not started playing needs them whatever the player says`() {
        assertTrue(needed(state = buffering, isPaused = true))
    }

    @Test
    fun `a complete stream does not need them`() {
        assertFalse(needed(downloaded = 100L))
    }

    @Test
    fun `an unknown size is not complete`() {
        assertTrue(needed(downloaded = 0L, total = 0L))
    }

    @Test
    fun `casting needs them even when paused or complete`() {
        assertTrue(needed(isPaused = true, isCasting = true))
        assertTrue(needed(downloaded = 100L, isCasting = true))
    }

    @Test
    fun `a download ignores the player`() {
        assertTrue(needed(owner = download, isPaused = true))
    }
}
