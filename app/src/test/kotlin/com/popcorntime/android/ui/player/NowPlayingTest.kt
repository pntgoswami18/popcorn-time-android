package com.popcorntime.android.ui.player

import com.popcorntime.android.domain.model.Episode
import com.popcorntime.android.domain.model.Show
import org.junit.Assert.assertEquals
import org.junit.Test

class NowPlayingTest {

    private fun show(episodeTitle: String) = Show(
        imdbId = "tt1", tvdbId = "", title = "Show", year = "", slug = "", synopsis = "", runtime = "",
        country = "", network = "", airDay = "", airTime = "", status = "", numSeasons = 1, rating = 0.0,
        genres = emptyList(), posterUrl = "", backdropUrl = "", bannerUrl = "",
        episodes = listOf(Episode(1, 1, 2, episodeTitle, "", 0L, "", emptyMap())),
    )

    @Test
    fun `an episode has its number and title`() {
        val nowPlaying = episodeNowPlaying(show("Pilot"), 1, 2)
        assertEquals(NowPlaying("Show", "S01E02 · Pilot"), nowPlaying)
        assertEquals("Show - S01E02 · Pilot", nowPlaying.fullTitle)
    }

    @Test
    fun `an unknown episode title is left out`() {
        assertEquals("S01E02", episodeNowPlaying(show(""), 1, 2).subtitle)
        assertEquals("S01E12", episodeNowPlaying(show("Pilot"), 1, 12).subtitle)
    }

    @Test
    fun `a queued item keeps its title and gets its episode number once`() {
        assertEquals(NowPlaying("Show", "S01E02"), queuedNowPlaying("Show", "tt1", 1, 2))
        assertEquals(NowPlaying("Show S1E2"), queuedNowPlaying("Show S1E2", "tt1", 1, 2))
        assertEquals("tt1", queuedNowPlaying("", "tt1", null, null).fullTitle)
    }
}
