package com.popcorntime.android.ui.player

import com.popcorntime.android.data.subtitles.Subtitle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SubtitleSessionTest {

    private val en = Subtitle(language = "en", label = "EN", fileId = 1, fileName = "")
    private val fr = Subtitle(language = "fr", label = "FR", fileId = 2, fileName = "")
    private val file = Subtitle("Custom", "Custom", fileId = 0, fileName = "", downloadUrl = "content://docs/7")

    private var languages: List<String>? = listOf("fr", "en")
    private val searches = mutableMapOf<String, CompletableDeferred<List<Subtitle>>>()
    private val urls = mutableMapOf<Int, CompletableDeferred<String?>>()
    private val fetched = mutableListOf<Int>()
    private var time = 0L

    private fun search(id: String) = searches.getOrPut(id) { CompletableDeferred() }
    private fun url(id: Int) = urls.getOrPut(id) { CompletableDeferred() }

    // NonCancellable: a request may still deliver its result after being cancelled.
    private fun TestScope.session() = SubtitleSession(
        scope = CoroutineScope(backgroundScope.coroutineContext),
        search = { id, _, _ -> withContext(NonCancellable) { search(id).await() } },
        fetchUrl = { id ->
            fetched += id
            withContext(NonCancellable) { url(id).await() }
        },
        autoSelectLanguages = { languages },
        now = { time },
    )

    @Test
    fun `auto-selects by language order`() = runTest {
        val session = session()
        session.load("a", null, null)
        runCurrent()
        assertTrue(session.state.value.isLoading)
        search("a").complete(listOf(en, fr))
        url(2).complete("https://host/fr.vtt")
        runCurrent()
        with(session.state.value) {
            assertEquals(fr, selected)
            assertEquals("https://host/fr.vtt", url)
            assertEquals("text/vtt", mimeType)
            assertFalse(isLoading)
        }
    }

    @Test
    fun `nothing is downloaded when auto-select is off`() = runTest {
        languages = null
        val session = session()
        session.load("a", null, null)
        search("a").complete(listOf(en, fr))
        runCurrent()
        assertEquals(listOf(en, fr), session.state.value.subtitles)
        assertNull(session.state.value.selected)
        assertTrue(fetched.isEmpty())
    }

    @Test
    fun `choosing none while loading is respected`() = runTest {
        val session = session()
        session.load("a", null, null)
        runCurrent()
        session.select(null)
        search("a").complete(listOf(en, fr))
        runCurrent()
        assertNull(session.state.value.selected)
        assertTrue(fetched.isEmpty())
    }

    @Test
    fun `choosing none while the auto-selected one downloads is respected`() = runTest {
        val session = session()
        session.load("a", null, null)
        search("a").complete(listOf(fr))
        runCurrent()
        assertEquals(fr, session.state.value.selected)
        session.select(null)
        url(2).complete("https://host/fr.srt")
        runCurrent()
        assertNull(session.state.value.selected)
        assertNull(session.state.value.url)
    }

    @Test
    fun `a custom file chosen while loading is respected`() = runTest {
        val session = session()
        session.load("a", null, null)
        runCurrent()
        session.selectFile(file) { "film.ass" }
        search("a").complete(listOf(en, fr))
        runCurrent()
        assertEquals(file, session.state.value.selected)
        assertEquals("content://docs/7", session.state.value.url)
        assertEquals("text/x-ssa", session.state.value.mimeType)
        assertTrue(fetched.isEmpty())
    }

    @Test
    fun `a choice in the player menu stops auto-select`() = runTest {
        val session = session()
        session.load("a", null, null)
        search("a").complete(listOf(fr))
        runCurrent()
        session.onTrackChosenInPlayer(TextTrackChoice.EMBEDDED)
        url(2).complete("https://host/fr.srt")
        runCurrent()
        assertNull(session.state.value.selected)
        assertNull(session.state.value.url)
    }

    @Test
    fun `results and downloads of the previous item are dropped`() = runTest {
        val session = session()
        session.load("a", 1, 1)
        search("a").complete(listOf(fr))
        runCurrent()
        session.load("b", 1, 2)
        url(2).complete("https://host/a.srt")
        runCurrent()
        assertNull(session.state.value.selected)
        assertNull(session.state.value.url)

        session.load("c", 1, 3)
        search("b").complete(listOf(en))
        runCurrent()
        assertTrue(session.state.value.isLoading)
        assertTrue(session.state.value.subtitles.isEmpty())
    }

    @Test
    fun `a new item is auto-selected even after a choice on the last one`() = runTest {
        val session = session()
        session.load("a", 1, 1)
        session.select(null)
        session.load("b", 1, 2)
        search("b").complete(listOf(en))
        url(1).complete("https://host/en.srt")
        runCurrent()
        assertEquals("https://host/en.srt", session.state.value.url)
    }

    @Test
    fun `failed download keeps the previous subtitle and reports it`() = runTest {
        languages = null
        val session = session()
        url(1).complete("https://host/en.srt")
        url(2).complete(null)
        session.select(en)
        runCurrent()
        session.select(fr)
        runCurrent()
        with(session.state.value) {
            assertEquals(en, selected)
            assertEquals("https://host/en.srt", url)
            assertTrue(loadFailed)
        }
        session.dismissError()
        assertFalse(session.state.value.loadFailed)
    }

    @Test
    fun `picking the current subtitle again does not download it twice`() = runTest {
        val session = session()
        url(1).complete("https://host/en.srt")
        session.select(en)
        runCurrent()
        val before = session.state.value
        session.select(en)
        runCurrent()
        assertEquals(listOf(1), fetched)
        assertEquals(before.copy(revision = before.revision + 1), session.state.value)
    }

    @Test
    fun `returning to a subtitle does not download it again`() = runTest {
        val session = session()
        url(1).complete("https://host/en.srt")
        url(2).complete("https://host/fr.vtt")
        for (choice in listOf(en, null, en, fr, en, fr)) {
            session.select(choice)
            runCurrent()
        }
        assertEquals(listOf(1, 2), fetched)
        with(session.state.value) {
            assertEquals(fr, selected)
            assertEquals("https://host/fr.vtt", url)
            assertEquals("text/vtt", mimeType)
        }
    }

    @Test
    fun `an expired link is downloaded again`() = runTest {
        val session = session()
        url(1).complete("https://host/en.srt")
        session.select(en)
        runCurrent()
        session.select(null)
        time = 3 * 60 * 60 * 1000L
        session.select(en)
        runCurrent()
        assertEquals(listOf(1, 1), fetched)
    }

    @Test
    fun `a download in flight is joined rather than restarted`() = runTest {
        val session = session()
        for (choice in listOf(en, en, null, en, fr, en)) {
            session.select(choice)
            runCurrent()
        }
        url(1).complete("https://host/en.srt")
        runCurrent()
        assertEquals(listOf(1, 2), fetched)
        assertEquals("https://host/en.srt", session.state.value.url)
    }

    @Test
    fun `a failed download can be tried again`() = runTest {
        val session = session()
        url(1).complete(null)
        session.select(en)
        runCurrent()
        assertTrue(session.state.value.loadFailed)
        urls[1] = CompletableDeferred("https://host/en.srt")
        session.select(en)
        runCurrent()
        assertEquals("https://host/en.srt", session.state.value.url)
    }

    @Test
    fun `downloads are not shared between items`() = runTest {
        languages = null
        val session = session()
        url(1).complete("https://host/en.srt")
        session.select(en)
        runCurrent()
        session.load("b", null, null)
        session.select(en)
        runCurrent()
        assertEquals(listOf(1, 1), fetched)
    }

    @Test
    fun `choosing none differs from not having chosen`() = runTest {
        languages = null
        val session = session()
        session.load("a", null, null)
        runCurrent()
        val before = session.state.value
        assertEquals(TextTrackChoice.UNSET, before.textTrack)
        session.select(null)
        assertEquals(TextTrackChoice.OFF, session.state.value.textTrack)
        // The player has to be told even though there was no file to remove.
        assertTrue(session.state.value.revision != before.revision)
        session.load("b", null, null)
        assertEquals(TextTrackChoice.UNSET, session.state.value.textTrack)
    }

    @Test
    fun `turning text off in the player deselects the subtitle but keeps it loaded`() = runTest {
        val session = session()
        url(1).complete("https://host/en.srt")
        session.select(en)
        runCurrent()
        val shown = session.state.value
        for (choice in listOf(TextTrackChoice.OFF, TextTrackChoice.EMBEDDED)) {
            session.onTrackChosenInPlayer(choice)
            assertEquals(shown.copy(selected = null, textTrack = choice), session.state.value)
        }
        session.onTrackChosenInPlayer(TextTrackChoice.EXTERNAL)
        assertEquals(shown, session.state.value)

        session.onTrackChosenInPlayer(TextTrackChoice.OFF)
        time = Long.MAX_VALUE / 2
        session.select(en)
        runCurrent()
        assertEquals(shown.copy(revision = shown.revision + 1), session.state.value)
        assertEquals(listOf(1), fetched)
    }

    @Test
    fun `a failed download does not select a subtitle that was turned off`() = runTest {
        val session = session()
        url(1).complete("https://host/en.srt")
        url(2).complete(null)
        session.select(en)
        runCurrent()
        session.onTrackChosenInPlayer(TextTrackChoice.OFF)
        session.select(fr)
        runCurrent()
        with(session.state.value) {
            assertTrue(loadFailed)
            assertNull(selected)
            assertEquals(TextTrackChoice.OFF, textTrack)
        }
    }
}
