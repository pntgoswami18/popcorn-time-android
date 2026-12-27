package com.popcorntime.android.data.torrent

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/** A video that can be read while it is still downloading. */
internal interface StreamSource {
    val file: File

    /** The finished size; the file on disk may still be shorter. */
    val length: Long

    /**
     * Blocks until the byte at [position] is downloaded, and returns how many bytes can be read
     * from there. Throws [IOException] if it never will be, because the torrent has ended, and
     * [InterruptedIOException] when the thread is interrupted, which is how a player cancels.
     */
    fun awaitReadable(position: Long): Long
}

/**
 * Maps positions in the video to torrent pieces.
 *
 * The missing parts of a file read as zeros, which players take for a broken video. That
 * matters most at the end of the file, where many MP4 and MKV files keep the index a player
 * needs before it can show anything. So reads wait, and what they wait for is downloaded first.
 *
 * @param fileOffset where the video starts within the torrent.
 * @param hasPiece whether a piece is downloaded, verified and on disk.
 * @param requestPiece asks for a piece ahead of all others, due in the given milliseconds.
 * @param isActive false once the torrent has been stopped, replaced or has failed.
 */
internal class TorrentStreamSource(
    override val file: File,
    override val length: Long,
    private val fileOffset: Long,
    private val pieceLength: Int,
    private val hasPiece: (Int) -> Boolean,
    private val requestPiece: (piece: Int, deadlineMs: Int) -> Unit,
    private val isActive: () -> Boolean,
    private val sleep: (Long) -> Unit = Thread::sleep,
) : StreamSource {

    private val lastPiece = pieceAt(length - 1)
    private val piecesAhead = (READ_AHEAD_BYTES / pieceLength).toInt().coerceAtLeast(MIN_PIECES_AHEAD)

    /** Fetches both ends early: a player reads them before anything else. */
    fun prefetchEnds() {
        requestFrom(pieceAt(0))
        for (piece in pieceAt((length - END_BYTES).coerceAtLeast(0))..lastPiece) request(piece, 0)
    }

    override fun awaitReadable(position: Long): Long {
        val piece = pieceAt(position)
        requestFrom(piece)
        while (!hasPiece(piece)) {
            if (!isActive()) throw IOException("Torrent ended before byte $position was downloaded")
            try {
                sleep(POLL_MS)
            } catch (e: InterruptedException) {
                throw InterruptedIOException("Interrupted while waiting for byte $position")
            }
        }
        val pieceEnd = (piece + 1L) * pieceLength - fileOffset
        return minOf(pieceEnd, length) - position
    }

    private fun requestFrom(first: Int) {
        for (piece in first..minOf(first + piecesAhead, lastPiece)) {
            request(piece, (piece - first) * DEADLINE_STEP_MS)
        }
    }

    private fun request(piece: Int, deadlineMs: Int) {
        if (!hasPiece(piece)) requestPiece(piece, deadlineMs)
    }

    private fun pieceAt(position: Long): Int = ((fileOffset + position) / pieceLength).toInt()

    private companion object {
        const val READ_AHEAD_BYTES = 16L * 1024 * 1024
        const val END_BYTES = 4L * 1024 * 1024
        const val MIN_PIECES_AHEAD = 2
        const val DEADLINE_STEP_MS = 250
        const val POLL_MS = 100L
    }
}

/** Reads [source] from [position], waiting for parts that are not downloaded yet. */
internal class StreamSourceInputStream(
    private val source: StreamSource,
    private var position: Long,
) : InputStream() {

    private var readableUntil = position
    // Opened on the first read, when the file is sure to exist.
    private var file: RandomAccessFile? = null

    override fun read(): Int {
        val single = ByteArray(1)
        return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= source.length) return -1
        if (position >= readableUntil) readableUntil = position + source.awaitReadable(position)
        val open = file ?: RandomAccessFile(source.file, "r").also { it.seek(position); file = it }
        val count = open.read(buffer, offset, minOf(length.toLong(), readableUntil - position).toInt())
        if (count > 0) position += count
        return count
    }

    override fun close() {
        file?.close()
    }
}

/** The bytes of a "Range: bytes=" header, both inclusive, or null if they lie outside the file. */
internal fun parseByteRange(header: String, length: Long): LongRange? {
    val (first, last) = header.removePrefix("bytes=").substringBefore(',').split("-", limit = 2)
        .let { it[0].trim().toLongOrNull() to it.getOrNull(1)?.trim()?.toLongOrNull() }
    val start = when {
        first != null -> first
        last != null -> (length - last).coerceAtLeast(0) // "-500": the last 500 bytes
        else -> 0L
    }
    val end = if (first != null && last != null) last.coerceAtMost(length - 1) else length - 1
    return if (start in 0 until length && end >= start) start..end else null
}
