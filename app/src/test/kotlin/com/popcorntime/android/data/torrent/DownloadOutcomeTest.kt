package com.popcorntime.android.data.torrent

import com.popcorntime.android.domain.model.StreamState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadOutcomeTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val saveDir: File by lazy { temp.newFolder("tt1") }

    private fun ready(progress: Float) = StreamState.Ready("url", 0L, 0L, 0, 0, progress)

    private fun outcome(
        state: StreamState,
        ownsSlot: Boolean = true,
        downloaded: Long = 100L,
        total: Long = 100L,
        path: String? = File(saveDir, "movie.mkv").path,
    ) = downloadOutcome(ownsSlot, state, downloaded, total, saveDir) { path }

    @Test
    fun `losing the slot wins over any engine state`() {
        assertEquals(DownloadOutcome.Lost, outcome(ready(1f), ownsSlot = false))
        assertEquals(DownloadOutcome.Lost, outcome(StreamState.Error("x"), ownsSlot = false))
    }

    @Test
    fun `idle is lost and error is failed`() {
        assertEquals(DownloadOutcome.Lost, outcome(StreamState.Idle))
        assertEquals(DownloadOutcome.Failed("x"), outcome(StreamState.Error("x")))
    }

    @Test
    fun `buffering is in progress whatever the byte counters say`() {
        val buffering = StreamState.Buffering(0f, 0L, 0L, 0, 0)
        assertEquals(DownloadOutcome.InProgress, outcome(buffering))
    }

    @Test
    fun `99 percent is not complete`() {
        assertEquals(DownloadOutcome.InProgress, outcome(ready(0.995f), downloaded = 99L))
    }

    @Test
    fun `unknown total is not complete`() {
        assertEquals(DownloadOutcome.InProgress, outcome(ready(1f), downloaded = 0L, total = 0L))
    }

    @Test
    fun `all bytes completes with the video path`() {
        val path = File(saveDir, "Movie/movie.mkv").path
        assertEquals(DownloadOutcome.Complete(path), outcome(ready(1f), path = path))
    }

    @Test
    fun `a file outside the download folder never completes it`() {
        val sibling = File(saveDir.parentFile, "tt10/movie.mkv").path
        assertEquals(DownloadOutcome.InProgress, outcome(ready(1f), path = sibling))
    }

    @Test
    fun `missing path falls back to the folder only when it has files`() {
        assertEquals(DownloadOutcome.InProgress, outcome(ready(1f), path = null))

        File(saveDir, "movie.mkv").writeText("x")
        assertEquals(
            DownloadOutcome.Complete(saveDir.absolutePath),
            outcome(ready(1f), path = null),
        )
    }
}
