package com.popcorntime.android.data.repository

import com.popcorntime.android.domain.model.EpisodeTorrent
import com.popcorntime.android.domain.model.SourceStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class TorrentLookupTest {

    private fun index(url: String, seeds: Int = 1, episode: Int = 1, quality: String = "720p"): TorrentIndex =
        mapOf(1 to mapOf(episode to mapOf(quality to EpisodeTorrent(url, seeds, 0, ""))))

    private fun lookup(timeoutMs: Long = 15_000, fetch: suspend (found: (TorrentIndex) -> Unit) -> Unit) =
        TorrentLookup("test", timeoutMs, fetch)

    private fun FoundTorrents.url(episode: Int = 1, quality: String = "720p") =
        index[1]?.get(episode)?.get(quality)?.url

    @Test
    fun `merging keeps the better seeded torrent per quality and everything only one side has`() {
        val merged = mergeTorrentIndexes(
            mergeTorrentIndexes(index("a", seeds = 5), index("only a", episode = 2)),
            mergeTorrentIndexes(index("b", seeds = 9), index("only b", quality = "1080p")),
        )
        assertEquals("b", merged[1]!![1]!!["720p"]!!.url)
        assertEquals("only b", merged[1]!![1]!!["1080p"]!!.url)
        assertEquals("only a", merged[1]!![2]!!["720p"]!!.url)
    }

    @Test
    fun `a failing source doesn't hide another's torrents`() = runTest {
        val found = findTorrents(
            listOf(lookup { throw IOException("down") }, lookup { it(index("ok")) }), graceMs = 3_000)
        assertEquals("ok", found.url())
        assertEquals(SourceStatus.PARTIAL, found.status)
    }

    @Test
    fun `a hanging source only gets the grace period once another has torrents`() = runTest {
        val found = findTorrents(
            listOf(lookup { awaitCancellation() }, lookup { delay(1_000); it(index("ok")) }), graceMs = 3_000)
        assertEquals("ok", found.url())
        assertEquals(SourceStatus.PARTIAL, found.status)
        assertEquals(4_000, currentTime)
    }

    @Test
    fun `a slower source within the grace period is merged`() = runTest {
        val found = findTorrents(
            listOf(
                lookup { it(index("first", seeds = 1)) },
                lookup { delay(2_000); it(index("better", seeds = 2)) },
            ),
            graceMs = 3_000,
        )
        assertEquals("better", found.url())
        assertEquals(SourceStatus.LOADED, found.status)
    }

    @Test
    fun `an empty or failed answer doesn't cut the others short`() = runTest {
        val found = findTorrents(
            listOf(
                lookup { it(emptyMap()) },
                lookup { throw IOException("down") },
                lookup { delay(10_000); it(index("late")) },
            ),
            graceMs = 3_000,
        )
        assertEquals("late", found.url())
    }

    @Test
    fun `pages found before a timeout are kept`() = runTest {
        val found = findTorrents(
            listOf(lookup(timeoutMs = 5_000) { it(index("page 1")); awaitCancellation() }), graceMs = 3_000)
        assertEquals("page 1", found.url())
        assertEquals(5_000, currentTime)
    }

    @Test
    fun `status tells no torrents apart from no answer`() = runTest {
        val none = findTorrents(listOf(lookup { it(emptyMap()) }), graceMs = 3_000)
        assertEquals(FoundTorrents(emptyMap(), SourceStatus.LOADED), none)

        val failed = findTorrents(
            listOf(lookup { throw IOException("down") }, lookup { awaitCancellation() }), graceMs = 3_000)
        assertEquals(FoundTorrents(emptyMap(), SourceStatus.FAILED), failed)
    }

    @Test
    fun `cancelling the caller stops the lookups instead of counting as a failure`() = runTest {
        var isStopped = false
        var isReturned = false
        val job = launch {
            findTorrents(
                listOf(lookup { try { awaitCancellation() } finally { isStopped = true } }), graceMs = 3_000)
            isReturned = true
        }
        advanceTimeBy(100)
        job.cancel()
        job.join()
        assertTrue(isStopped)
        assertFalse(isReturned)
    }
}
