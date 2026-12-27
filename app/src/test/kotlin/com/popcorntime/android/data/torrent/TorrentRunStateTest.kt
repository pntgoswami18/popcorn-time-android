package com.popcorntime.android.data.torrent

import com.popcorntime.android.domain.model.StreamState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TorrentRunStateTest {

    private val run = TorrentRunState<String>()
    private val removed = mutableListOf<String>()
    private val buffering = StreamState.Buffering(0f, 0L, 0L, 0, 0)
    private val ready = StreamState.Ready("url", 0L, 0L, 0, 0, 0.5f)

    private fun start(): Long = run.begin(buffering) { it?.let(removed::add) }
    private fun stop() = run.begin(StreamState.Idle) { it?.let(removed::add) }

    @Test
    fun `a stopped run cannot write over the next one`() {
        val old = start()
        stop()
        val new = start()

        run.update(old) { StreamState.Error("cancelled") }
        run.updateBytes(old, 5L, 10L)

        assertEquals(buffering, run.state.value)
        assertEquals(0L, run.downloadedBytes.value)
        assertEquals(0L, run.totalBytes.value)
        assertFalse(run.isCurrent(old))
        assertTrue(run.isCurrent(new))
    }

    @Test
    fun `a stale transform is not even run, so it cannot start the stream server`() {
        val old = start()
        start()
        var ran = false

        run.update(old) { ran = true; ready }

        assertFalse(ran)
    }

    @Test
    fun `a stale start does not add its torrent`() {
        val old = start()
        stop()
        var added = false

        assertNull(run.attach(old) { added = true; "old" })

        assertFalse(added)
        assertNull(run.currentHandle())
    }

    @Test
    fun `stopping removes the attached torrent once`() {
        run.attach(start()) { "a" }

        stop()
        stop()

        assertEquals(listOf("a"), removed)
        assertNull(run.currentHandle())
    }

    @Test
    fun `a stop during an add waits for it and then removes the torrent`() {
        val generation = start()
        val adding = CountDownLatch(1)
        val stopping = CountDownLatch(1)
        val starter = thread {
            run.attach(generation) {
                adding.countDown()
                stopping.await(5, TimeUnit.SECONDS)
                "a"
            }
        }
        assertTrue(adding.await(5, TimeUnit.SECONDS))
        val stopper = thread { stopping.countDown(); stop() }
        starter.join(5_000)
        stopper.join(5_000)

        assertEquals(listOf("a"), removed)
        assertNull(run.currentHandle())
        assertEquals(StreamState.Idle, run.state.value)
    }

    @Test
    fun `only errors of the current torrent are shown`() {
        run.attach(start()) { "old" }
        val generation = start()

        assertFalse(run.failTorrent("old", "disk full")) // nothing attached yet
        run.attach(generation) { "new" }
        assertFalse(run.failTorrent("old", "disk full"))
        assertEquals(buffering, run.state.value)

        assertTrue(run.failTorrent("new", "disk full"))
        assertTrue(run.failTorrent("new", "Bad address")) // the first error is the useful one
        assertEquals(StreamState.Error("disk full"), run.state.value)
    }

    @Test
    fun `starting over resets the byte counters`() {
        run.updateBytes(start(), 10L, 10L)

        start()

        assertEquals(0L, run.downloadedBytes.value)
        assertEquals(0L, run.totalBytes.value)
    }

    @Test
    fun `setError after a stop stays visible until the next start`() {
        val old = start()
        stop()
        run.setError("stopped")
        run.update(old) { ready }
        assertEquals(StreamState.Error("stopped"), run.state.value)

        start()
        assertEquals(buffering, run.state.value)
    }
}
