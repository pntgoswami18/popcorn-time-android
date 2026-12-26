package com.popcorntime.android.data.sources

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for [TorrentSourcePrefs.parseServers] — the mirror-list parser that
 * turns the user's comma/newline-separated input into normalised base URLs.
 */
class TorrentSourcePrefsParseServersTest {

    @Test
    fun `keeps full https urls and guarantees a trailing slash`() {
        assertEquals(
            listOf("https://fusme.link/", "https://jfper.link/"),
            TorrentSourcePrefs.parseServers("https://fusme.link/, https://jfper.link"),
        )
    }

    @Test
    fun `prepends https when scheme is omitted`() {
        assertEquals(
            listOf("https://fusme.link/", "https://uxert.link/"),
            TorrentSourcePrefs.parseServers("fusme.link, uxert.link"),
        )
    }

    @Test
    fun `preserves explicit http scheme`() {
        assertEquals(
            listOf("http://10.0.0.5:9117/"),
            TorrentSourcePrefs.parseServers("http://10.0.0.5:9117"),
        )
    }

    @Test
    fun `splits on both commas and newlines and trims whitespace`() {
        assertEquals(
            listOf("https://a.link/", "https://b.link/", "https://c.link/"),
            TorrentSourcePrefs.parseServers("  a.link ,\n b.link \n,c.link  "),
        )
    }

    @Test
    fun `drops blank entries`() {
        assertEquals(
            listOf("https://a.link/"),
            TorrentSourcePrefs.parseServers("a.link,, ,\n"),
        )
    }

    @Test
    fun `drops unsupported schemes`() {
        assertEquals(
            listOf("https://ok.link/"),
            TorrentSourcePrefs.parseServers("ftp://nope.link, ok.link"),
        )
    }

    @Test
    fun `drops unparseable junk but keeps the valid ones`() {
        assertEquals(
            listOf("https://good.link/"),
            TorrentSourcePrefs.parseServers("https://, good.link, https:// bad host"),
        )
    }

    @Test
    fun `returns empty list when nothing is usable so callers fall back to defaults`() {
        assertEquals(emptyList<String>(), TorrentSourcePrefs.parseServers("   \n , , "))
        assertEquals(emptyList<String>(), TorrentSourcePrefs.parseServers("ftp://x, ssh://y"))
    }
}
