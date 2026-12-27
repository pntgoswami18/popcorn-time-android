package com.popcorntime.android.data.torrent

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InputStream

/**
 * Serves [TorrentStreamServer.localUrl] from the torrent itself instead of over HTTP, and hands
 * every other URI to [fallback].
 *
 * A read can wait a long time for a missing piece. ExoPlayer cancels it on a seek by interrupting
 * the thread, and starts the new load only once the old one has ended. That wakes up a wait in
 * this process, but not a socket read, which would leave the player hanging.
 */
@OptIn(UnstableApi::class)
internal class TorrentDataSource(
    private val fallback: DataSource,
    private val currentSource: () -> StreamSource?,
) : DataSource {

    private var uri: Uri? = null
    private var input: InputStream? = null
    private var remaining = 0L

    override fun addTransferListener(transferListener: TransferListener) =
        fallback.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.uri.toString() != TorrentStreamServer.localUrl()) return fallback.open(dataSpec)
        val source = currentSource() ?: throw IOException("The torrent has been stopped")
        if (dataSpec.position > source.length) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        val available = source.length - dataSpec.position
        remaining =
            if (dataSpec.length == C.LENGTH_UNSET.toLong()) available else minOf(dataSpec.length, available)
        uri = dataSpec.uri
        input = StreamSourceInputStream(source, dataSpec.position)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val open = input ?: return fallback.read(buffer, offset, length)
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val count = open.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (count < 0) throw IOException("The video file is shorter than expected")
        remaining -= count
        return count
    }

    override fun getUri(): Uri? = uri ?: fallback.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        if (uri != null) emptyMap() else fallback.responseHeaders

    override fun close() {
        val open = input
        uri = null
        input = null
        if (open != null) open.close() else fallback.close()
    }
}
