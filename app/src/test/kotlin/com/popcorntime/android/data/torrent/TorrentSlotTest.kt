package com.popcorntime.android.data.torrent

import com.popcorntime.android.domain.model.StreamState
import com.popcorntime.android.domain.model.Torrent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TorrentSlotTest {

    /** Mimics TorrentEngine's state changes. */
    private class FakeRunner : TorrentRunner {
        val state = MutableStateFlow<StreamState>(StreamState.Idle)
        var stops = 0
        var onStart: () -> Unit = {}

        override fun start(torrent: Torrent, saveDir: File?) {
            onStart()
            state.value = StreamState.Idle
            state.value = StreamState.Buffering(0f, 0L, 0L, 0, 0)
        }
        override fun stop() {
            stops++
            state.value = StreamState.Idle
        }
        override fun fail(message: String) {
            state.value = StreamState.Error(message)
        }
    }

    private val torrent = Torrent(
        url = "magnet:x", magnet = "magnet:x", quality = "1080p", type = "download",
        size = 0L, fileSize = "", seeds = 0, peers = 0, hash = "",
    )
    private val runner = FakeRunner()
    private val preempted = mutableListOf<TorrentOwner>()
    private val slot = TorrentSlot(runner, onDownloadPreempted = { preempted += it })

    private fun startDownload() = slot.start(TorrentKind.DOWNLOAD, "Download", torrent, File("dir"))
    private fun startStream() = slot.start(TorrentKind.STREAM, "Stream", torrent)

    @Test
    fun `release by the owner stops the torrent once and frees the slot`() {
        val download = startDownload()

        assertTrue(slot.release(download))
        assertFalse(slot.release(download))

        assertEquals(1, runner.stops)
        assertNull(slot.owner.value)
    }

    @Test
    fun `a preempted download cannot stop the stream that replaced it`() {
        val download = startDownload()
        val stream = startStream()

        assertFalse(slot.release(download))

        assertEquals(0, runner.stops)
        assertEquals(stream, slot.owner.value)
    }

    @Test
    fun `only a stream replacing a running download is reported`() {
        startStream()
        startStream()
        slot.release(startDownload())
        startStream()
        assertEquals(emptyList<TorrentOwner>(), preempted)

        val download = startDownload()
        startStream()
        assertEquals(listOf(download), preempted)
    }

    @Test
    fun `an old player leaving cannot stop a newer stream of the same title`() {
        val first = startStream()
        val second = startStream()

        assertNotEquals(first, second)
        assertFalse(slot.release(first))
        assertTrue(slot.isOwnedBy(second))
    }

    @Test
    fun `release with an error leaves the error visible`() {
        val stream = startStream()

        slot.release(stream, error = "stopped")

        assertEquals(StreamState.Error("stopped"), runner.state.value)
    }

    @Test
    fun `ifOwnedBy only runs for the current owner`() {
        val download = startDownload()
        assertEquals("ran", slot.ifOwnedBy(download) { "ran" })

        startStream()
        assertNull(slot.ifOwnedBy(download) { "ran" })
    }

    @Test
    fun `the new owner is published before the engine is touched`() {
        val download = startDownload()
        var stillDownload = true
        runner.onStart = { stillDownload = slot.isOwnedBy(download) }

        startStream()

        assertFalse(stillDownload)
    }

    @Test
    fun `a failing start does not leave the slot occupied`() {
        runner.onStart = { throw IllegalStateException("boom") }

        assertTrue(runCatching { startDownload() }.isFailure)

        assertNull(slot.owner.value)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a download notices preemption even when Idle is conflated away`() = runTest {
        val download = startDownload()
        val outcome = async {
            combine(slot.owner, runner.state) { _, state ->
                slot.ifOwnedBy(download) {
                    downloadOutcome(true, state, 100L, 100L, File("dir")) { "dir/movie.mkv" }
                } ?: DownloadOutcome.Lost
            }.first { it != DownloadOutcome.InProgress }
        }
        runCurrent()

        // Without yielding: the collector never sees the Idle in between.
        startStream()
        runner.state.value = StreamState.Ready("url", 0L, 0L, 0, 0, 1f)

        assertEquals(DownloadOutcome.Lost, outcome.await())
    }
}
