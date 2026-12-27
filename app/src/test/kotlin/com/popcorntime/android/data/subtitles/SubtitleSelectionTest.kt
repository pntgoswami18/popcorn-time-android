package com.popcorntime.android.data.subtitles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleSelectionTest {

    private var nextId = 1
    private fun sub(language: String) =
        Subtitle(language = language, label = language, fileId = nextId++, fileName = "")

    @Test
    fun `preferred language is not crowded out by a popular one`() {
        val subs = List(20) { sub("en") } + sub("fr")
        val limited = limitSubtitles(subs, listOf("fr", "en"), max = 10)
        assertEquals(listOf("fr") + List(9) { "en" }, limited.map { it.language })
    }

    @Test
    fun `slots are shared and order within a language is kept`() {
        val en = List(8) { sub("en") }
        val fr = List(8) { sub("fr") }
        val limited = limitSubtitles(en + fr, listOf("fr", "en"), max = 10)
        assertEquals(fr.take(5) + en.take(5), limited)
    }

    @Test
    fun `fewer results than the limit are all kept`() {
        val subs = listOf(sub("de"), sub("en"))
        assertEquals(subs.reversed(), limitSubtitles(subs, listOf("en"), max = 10))
        assertEquals(emptyList<Subtitle>(), limitSubtitles(emptyList(), listOf("en"), max = 10))
    }

    @Test
    fun `chooses the first match in language order, not list order`() {
        val en = sub("en")
        val fr1 = sub("fr")
        val fr2 = sub("fr")
        assertEquals(fr1, chooseSubtitle(listOf(en, fr1, fr2), listOf("de", "fr", "en")))
        assertEquals(en, chooseSubtitle(listOf(fr1, en), listOf("en", "fr")))
    }

    @Test
    fun `chooses nothing when no preferred language is available`() {
        assertNull(chooseSubtitle(listOf(sub("en")), listOf("fr")))
        assertNull(chooseSubtitle(listOf(sub("en")), emptyList()))
    }

    @Test
    fun `mime type comes from the first known extension`() {
        assertEquals("application/x-subrip", subtitleMimeType("https://host/a.srt?x=1.vtt"))
        assertEquals("text/vtt", subtitleMimeType("My.Film.VTT", "content://docs/123"))
        assertEquals("text/x-ssa", subtitleMimeType(null, "content://docs/primary%3Afilm.ass"))
        assertEquals("application/x-subrip", subtitleMimeType("https://host/a.srt", "film.ass"))
        assertEquals("application/x-subrip", subtitleMimeType(null, "Film.2019.1080p"))
    }
}
