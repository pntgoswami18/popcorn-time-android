package com.popcorntime.android.data.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleSearchParametersTest {

    @Test
    fun `episode is searched by parent id, season and episode`() {
        val params = subtitleSearchParameters("tt0903747", 2, 3, listOf("en"))!!
        assertEquals("903747", params["parent_imdb_id"])
        assertEquals("2", params["season_number"])
        assertEquals("3", params["episode_number"])
        assertFalse("imdb_id" in params)
    }

    @Test
    fun `movie is searched by its own id`() {
        val params = subtitleSearchParameters("tt0111161", null, null, listOf("en"))!!
        assertEquals("111161", params["imdb_id"])
        assertFalse("parent_imdb_id" in params)
        assertFalse("season_number" in params)
        assertFalse("episode_number" in params)
    }

    @Test
    fun `season zero is an episode, minus one is not`() {
        assertEquals("0", subtitleSearchParameters("tt1", 0, 1, emptyList())!!["season_number"])
        assertEquals("1", subtitleSearchParameters("tt1", -1, -1, emptyList())!!["imdb_id"])
    }

    @Test
    fun `non IMDb ids are not searched`() {
        assertNull(subtitleSearchParameters("tvmaze:42", 1, 1, listOf("en")))
        assertNull(subtitleSearchParameters("jackett:abc", null, null, listOf("en")))
        assertNull(subtitleSearchParameters("12345", 1, 1, listOf("en")))
        assertNull(subtitleSearchParameters("", null, null, listOf("en")))
    }

    @Test
    fun `parameters are canonical`() {
        val params = subtitleSearchParameters("tt1", 1, 2, listOf("pt", "EN"))!!
        assertEquals("en,pt,pt-br,pt-pt", params["languages"])
        assertEquals(params.keys.sorted(), params.keys.toList())
        assertFalse("languages" in subtitleSearchParameters("tt1", null, null, emptyList())!!)
    }

    @Test
    fun `regional variants match their base language`() {
        assertTrue(matchesLanguage("pt-BR", "pt"))
        assertTrue(matchesLanguage("EN", "en"))
        assertFalse(matchesLanguage("en", "es"))
    }
}
