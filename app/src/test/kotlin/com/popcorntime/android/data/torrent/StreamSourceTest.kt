package com.popcorntime.android.data.torrent

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException

class StreamSourceTest {

    private val content = ByteArray(1_000) { (it % 251 + 1).toByte() }
    private val file = File.createTempFile("video", ".mp4").apply { deleteOnExit(); writeBytes(content) }
    private val have = mutableSetOf<Int>()
    private val requested = mutableListOf<Int>()
    private var active = true
    private var onSleep: () -> Unit = { error("nothing should be waited for") }

    /** 100-byte pieces; the video starts 50 bytes into the torrent and so spans pieces 0 to 10. */
    private val source = TorrentStreamSource(
        file = file,
        length = 1_000L,
        fileOffset = 50L,
        pieceLength = 100,
        hasPiece = { it in have },
        requestPiece = { piece, _ -> requested += piece },
        isActive = { active },
        sleep = { onSleep() },
    )

    @Test
    fun `reads up to the end of the piece or of the video`() {
        have += 0..10

        assertEquals(50L, source.awaitReadable(0L))
        assertEquals(100L, source.awaitReadable(50L))
        assertEquals(1L, source.awaitReadable(149L))
        assertEquals(50L, source.awaitReadable(950L))
        assertTrue(requested.isEmpty())
    }

    @Test
    fun `a missing piece is requested first and waited for`() {
        onSleep = { have += 10 }

        assertEquals(50L, source.awaitReadable(950L))
        assertEquals(10, requested.first())
    }

    @Test
    fun `waiting ends with an error when the torrent does`() {
        onSleep = { active = false }

        assertThrows(IOException::class.java) { source.awaitReadable(500L) }
    }

    @Test
    fun `interrupting the thread ends the wait`() {
        onSleep = { throw InterruptedException() }

        assertThrows(InterruptedIOException::class.java) { source.awaitReadable(500L) }
    }

    @Test
    fun `the stream delivers the real bytes although pieces arrive while reading`() {
        onSleep = { have += (0..10).first { it !in have } }

        assertArrayEquals(content, StreamSourceInputStream(source, 0L).use { it.readBytes() })
        assertArrayEquals(
            content.copyOfRange(930, 1_000),
            StreamSourceInputStream(source, 930L).use { it.readBytes() },
        )
    }

    @Test
    fun `both ends are fetched ahead`() {
        source.prefetchEnds()

        assertTrue(requested.containsAll(listOf(0, 10)))
    }

    @Test
    fun `byte ranges`() {
        assertEquals(0L..999L, parseByteRange("bytes=0-", 1_000L))
        assertEquals(10L..19L, parseByteRange("bytes=10-19", 1_000L))
        assertEquals(990L..999L, parseByteRange("bytes=990-5000", 1_000L))
        assertEquals(500L..999L, parseByteRange("bytes=-500", 1_000L))
        assertNull(parseByteRange("bytes=1000-", 1_000L))
        assertNull(parseByteRange("bytes=20-10", 1_000L))
    }
}
