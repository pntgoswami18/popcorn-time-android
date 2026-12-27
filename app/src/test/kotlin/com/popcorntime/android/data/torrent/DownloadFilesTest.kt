package com.popcorntime.android.data.torrent

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadFilesTest {

    @get:Rule val folder = TemporaryFolder()

    private fun write(directory: File) {
        directory.mkdirs()
        File(directory, "video.mp4").writeText("partial")
    }

    @Test
    fun `files written after the first attempt are deleted too`() = runTest {
        val target = File(folder.root, "tt1").also(::write)
        val other = File(folder.root, "tt2").also(::write)
        launch { delay(100); write(target) }

        deleteStoppedDownload(folder.root, target)

        assertFalse(target.exists())
        assertTrue(other.exists())
    }

    @Test
    fun `the root and anything outside it are never deleted`() {
        val root = File(folder.root, "downloads").also(::write)
        val outside = File(folder.root, "other").also(::write)

        safeDeleteUnder(root, root)
        safeDeleteUnder(root, File(root, "../other"))

        assertTrue(root.exists())
        assertTrue(outside.exists())
    }
}
