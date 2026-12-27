package com.popcorntime.android.domain.model

import com.popcorntime.android.domain.model.EpisodeJumpMode.FIRST_UNWATCHED
import com.popcorntime.android.domain.model.EpisodeJumpMode.NEXT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodeJumpTest {

    private val now = 1_000_000L
    private val past = now - 1_000
    private val future = now + 1_000
    private val torrent = mapOf("720p" to EpisodeTorrent("magnet:", 1, 1, "EZTV"))

    private fun ep(
        season: Int,
        episode: Int,
        firstAired: Long = past,
        torrents: Map<String, EpisodeTorrent> = torrent,
    ) = Episode(season * 1000 + episode, season, episode, "", "", firstAired, "", torrents)

    private fun jump(episodes: List<Episode>, mode: EpisodeJumpMode, vararg watched: String) =
        chooseEpisodeJump("tt1", episodes, watched.map { "tt1_$it" }.toSet(), mode, now)

    private val twoSeasons = listOf(ep(1, 1), ep(1, 2), ep(1, 3), ep(2, 1), ep(2, 2))

    private fun upNext(season: Int, episode: Int) = EpisodeJump(season, episode, isUpNext = true)
    private fun caughtUp(season: Int, episode: Int) = EpisodeJump(season, episode, isUpNext = false)

    @Test fun `nothing watched gives no jump`() {
        EpisodeJumpMode.entries.forEach { assertNull(jump(twoSeasons, it)) }
    }

    @Test fun `no episodes gives no jump`() {
        assertNull(jump(emptyList(), NEXT, "s1e1"))
        assertEquals(1, openingSeason(emptyList()))
    }

    @Test fun `another show's keys and the show's own key do not count`() {
        assertNull(chooseEpisodeJump("tt1", twoSeasons, setOf("tt11_s1e1", "tt1"), NEXT, now))
    }

    @Test fun `next episode in the same season`() {
        assertEquals(upNext(1, 2), jump(twoSeasons, NEXT, "s1e1"))
    }

    @Test fun `finishing a season moves to the next one`() {
        EpisodeJumpMode.entries.forEach {
            assertEquals(upNext(2, 1), jump(twoSeasons, it, "s1e1", "s1e2", "s1e3"))
        }
    }

    @Test fun `modes differ when there is a gap`() {
        assertEquals(upNext(2, 2), jump(twoSeasons, NEXT, "s1e1", "s2e1"))
        assertEquals(upNext(1, 2), jump(twoSeasons, FIRST_UNWATCHED, "s1e1", "s2e1"))
    }

    @Test fun `next stays at the finale when only earlier gaps remain`() {
        assertEquals(caughtUp(2, 2), jump(twoSeasons, NEXT, "s2e2"))
        assertEquals(upNext(1, 1), jump(twoSeasons, FIRST_UNWATCHED, "s2e2"))
    }

    @Test fun `everything watched stays at the last episode`() {
        val all = arrayOf("s1e1", "s1e2", "s1e3", "s2e1", "s2e2")
        EpisodeJumpMode.entries.forEach { assertEquals(caughtUp(2, 2), jump(twoSeasons, it, *all)) }
    }

    @Test fun `episode order in the list does not matter`() {
        val shuffled = listOf(ep(10, 1), ep(2, 10), ep(1, 1), ep(2, 2), ep(2, 9))
        assertEquals(upNext(2, 10), jump(shuffled, NEXT, "s1e1", "s2e2", "s2e9"))
        assertEquals(upNext(10, 1), jump(shuffled, NEXT, "s2e10"))
        assertEquals(1, openingSeason(shuffled))
    }

    @Test fun `specials neither start a show nor count as progress`() {
        val withSpecials = listOf(ep(0, 1), ep(0, 2)) + twoSeasons
        assertEquals(1, openingSeason(withSpecials))
        EpisodeJumpMode.entries.forEach {
            assertNull(jump(withSpecials, it, "s0e1"))
            assertEquals(upNext(1, 2), jump(withSpecials, it, "s1e1"))
        }
    }

    @Test fun `a show made only of specials still works`() {
        val specials = listOf(ep(0, 1), ep(0, 2))
        assertEquals(0, openingSeason(specials))
        assertEquals(upNext(0, 2), jump(specials, NEXT, "s0e1"))
    }

    @Test fun `unaired episodes are not up next`() {
        val episodes = listOf(ep(1, 1), ep(1, 2, future, emptyMap()), ep(1, 3, 0, emptyMap()))
        EpisodeJumpMode.entries.forEach { assertEquals(caughtUp(1, 1), jump(episodes, it, "s1e1")) }
    }

    @Test fun `a torrent beats a future air date`() {
        val episodes = listOf(ep(1, 1), ep(1, 2, future))
        assertEquals(upNext(1, 2), jump(episodes, NEXT, "s1e1"))
    }

    @Test fun `the placeholder zero quality is not a source`() {
        val placeholder = mapOf("0" to EpisodeTorrent("", 0, 0, ""))
        val episodes = listOf(ep(1, 1), ep(1, 2, future, placeholder))
        assertEquals(caughtUp(1, 1), jump(episodes, NEXT, "s1e1"))
    }

    @Test fun `aired episodes without torrents are not skipped`() {
        val episodes = listOf(ep(1, 1), ep(1, 2, past, emptyMap()), ep(1, 3))
        assertEquals(upNext(1, 2), jump(episodes, NEXT, "s1e1"))
    }

    @Test fun `undated episodes count as aired when a later one is out`() {
        val episodes = listOf(ep(1, 1), ep(1, 2, 0, emptyMap()), ep(1, 3))
        assertEquals(upNext(1, 2), jump(episodes, NEXT, "s1e1"))
    }

    @Test fun `shows without any release info still jump`() {
        val episodes = listOf(ep(1, 1, 0, emptyMap()), ep(1, 2, 0, emptyMap()))
        assertEquals(upNext(1, 2), jump(episodes, NEXT, "s1e1"))
    }
}
