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
        session.onTrackChosenInPlayer()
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
}
