package com.popcorntime.android.data.repository

import com.popcorntime.android.domain.model.EpisodeTorrent
import com.popcorntime.android.domain.model.SourceStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** season → episode → quality → torrent */
internal typealias TorrentIndex = Map<Int, Map<Int, Map<String, EpisodeTorrent>>>

internal data class FoundTorrents(val index: TorrentIndex, val status: SourceStatus)

/**
 * One place to look for a show's torrents. [fetch] hands over what it finds as it goes, so that
 * whatever arrived before a failure or timeout is kept.
 */
internal class TorrentLookup(
    private val name: String,
    private val timeoutMs: Long,
    private val fetch: suspend (found: (TorrentIndex) -> Unit) -> Unit,
) {
    var index: TorrentIndex = emptyMap()
        private set

    /** True until [run] completes, so a lookup cut short counts as failed. */
    var isFailed = true
        private set

    suspend fun run() {
        try {
            withTimeout(timeoutMs) { fetch { index = mergeTorrentIndexes(index, it) } }
            isFailed = false
        } catch (e: Exception) {
            // Rethrows if the caller was cancelled; a timeout in here is only this lookup's failure.
            currentCoroutineContext().ensureActive()
            Timber.w(e, "TorrentLookup: $name failed")
        }
    }
}

/**
 * Runs [lookups] at the same time and merges what they find. Once one of them has delivered
 * torrents, the others get [graceMs] more, so an unreachable source can't hold up the page.
 */
internal suspend fun findTorrents(lookups: List<TorrentLookup>, graceMs: Long): FoundTorrents {
    coroutineScope {
        val firstResult = CompletableDeferred<Unit>()
        val all = launch {
            lookups.forEach { lookup ->
                launch {
                    lookup.run()
                    if (!lookup.isFailed && lookup.index.isNotEmpty()) firstResult.complete(Unit)
                }
            }
        }
        all.invokeOnCompletion { firstResult.complete(Unit) }
        firstResult.await()
        withTimeoutOrNull(graceMs) { all.join() }
        all.cancelAndJoin()
    }
    return FoundTorrents(
        index = lookups.fold(emptyMap()) { merged, lookup -> mergeTorrentIndexes(merged, lookup.index) },
        status = when {
            lookups.none { it.isFailed } -> SourceStatus.LOADED
            lookups.all { it.isFailed } -> SourceStatus.FAILED
            else -> SourceStatus.PARTIAL
        },
    )
}

/**
 * Merges two torrent indexes, keeping the higher-seeded entry per
 * (season, episode, quality) slot.
 */
internal fun mergeTorrentIndexes(base: TorrentIndex, overlay: TorrentIndex): TorrentIndex {
    val result = mutableMapOf<Int, MutableMap<Int, MutableMap<String, EpisodeTorrent>>>()
    for (index in listOf(base, overlay)) {
        for ((season, byEp) in index) {
            for ((ep, byQ) in byEp) {
                val slots = result.getOrPut(season) { mutableMapOf() }.getOrPut(ep) { mutableMapOf() }
                for ((q, t) in byQ) {
                    val existing = slots[q]
                    if (existing == null || t.seeds > existing.seeds) slots[q] = t
                }
            }
        }
    }
    return result
}
