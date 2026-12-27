package com.popcorntime.android.data.torrent

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFileSelectionTest {

    private val paths = listOf(
        "Show S01/Show S01E01.mkv",
        "Show S01/Show S01E02.mkv",
        "Show S01/Show S01E03.mkv",
        "Show S01/info.txt",
    )
    private val sizes = listOf(700L, 900L, 800L, 1L)

    @Test
    fun `without a wanted file the largest one is played`() {
        assertEquals(1, selectVideoFile(paths, sizes, wanted = ""))
    }

    @Test
    fun `a season pack plays the wanted episode, not the largest`() {
        assertEquals(2, selectVideoFile(paths, sizes, wanted = "Show S01E03.mkv"))
        assertEquals(0, selectVideoFile(paths, sizes, wanted = "Show S01/Show S01E01.mkv"))
    }

    @Test
    fun `folders and case may differ from the torrent's`() {
        assertEquals(2, selectVideoFile(paths, sizes, wanted = "Other folder\\show s01e03.MKV"))
    }

    @Test
    fun `the full path decides between files of the same name`() {
        val sameNames = listOf("Pack/S01/01.mkv", "Pack/S02/01.mkv")
        assertEquals(1, selectVideoFile(sameNames, listOf(5L, 5L), wanted = "S02/01.mkv"))
    }

    @Test
    fun `a wanted file that is missing is not replaced by another episode`() {
        assertEquals(-1, selectVideoFile(paths, sizes, wanted = "Show S01E04.mkv"))
    }

    @Test
    fun `a torrent without files has no video`() {
        assertEquals(-1, selectVideoFile(emptyList(), emptyList(), wanted = ""))
    }
}
