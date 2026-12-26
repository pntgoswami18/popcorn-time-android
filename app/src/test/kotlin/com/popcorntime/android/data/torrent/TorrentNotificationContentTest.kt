package com.popcorntime.android.data.torrent

import com.popcorntime.android.data.torrent.TorrentNotificationContent.Phase
import com.popcorntime.android.domain.model.StreamState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TorrentNotificationContentTest {

    private val download = TorrentOwner(1L, TorrentKind.DOWNLOAD, "Movie")
    private val stream = TorrentOwner(2L, TorrentKind.STREAM, "Show S1E2")

    private fun buffering(progress: Float, speed: Long = 0L) =
        StreamState.Buffering(progress, speed, 0L, 0, 0)

    private fun ready(progress: Float, speed: Long = 0L) =
        StreamState.Ready("url", speed, 0L, 0, 0, progress)

    @Test
    fun `nothing to show without an owner, whatever the engine says`() {
        assertNull(torrentNotificationContent(null, StreamState.Idle))
        assertNull(torrentNotificationContent(null, ready(0.5f)))
    }

    @Test
    fun `nothing to show after an error`() {
        assertNull(torrentNotificationContent(stream, StreamState.Error("x")))
        assertNull(torrentNotificationContent(download, StreamState.Error("x")))
    }

    @Test
    fun `an owned but momentarily idle engine still counts as running`() {
        val content = torrentNotificationContent(download, StreamState.Idle)
        assertEquals(TorrentNotificationContent(1L, "Movie", Phase.DOWNLOADING, null, 0L), content)
    }

    @Test
    fun `download shows title, percent and speed in both engine states`() {
        assertEquals(
            TorrentNotificationContent(1L, "Movie", Phase.DOWNLOADING, 25, 10L),
            torrentNotificationContent(download, buffering(0.25f, 10L)),
        )
        assertEquals(
            TorrentNotificationContent(1L, "Movie", Phase.DOWNLOADING, 50, 20L),
            torrentNotificationContent(download, ready(0.5f, 20L)),
        )
    }

    @Test
    fun `stream goes from buffering to streaming`() {
        assertEquals(Phase.BUFFERING, torrentNotificationContent(stream, buffering(0f))?.phase)
        assertEquals(Phase.STREAMING, torrentNotificationContent(stream, ready(0.5f))?.phase)
    }

    @Test
    fun `percent is unknown at zero and capped at 100`() {
        assertNull(torrentNotificationContent(download, buffering(0f))?.percent)
        assertEquals(100, torrentNotificationContent(download, ready(1.2f))?.percent)
    }
}
