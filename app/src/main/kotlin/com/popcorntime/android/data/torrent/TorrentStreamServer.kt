package com.popcorntime.android.data.torrent

import fi.iki.elonen.NanoHTTPD
import timber.log.Timber
import java.net.URLEncoder

/**
 * Local HTTP server that serves a (potentially still-downloading) torrent file
 * to ExoPlayer and external players. Reads of a part that is not downloaded yet wait
 * for it, see [TorrentStreamSource].
 *
 * Mirrors webtorrent/lib/server.js in popcorn-desktop.
 */
class TorrentStreamServer : NanoHTTPD(STREAM_PORT) {

    @Volatile private var source: StreamSource? = null

    companion object {
        const val STREAM_PORT = 8888
        const val STREAM_PATH = "/stream"
        fun localUrl() = "http://127.0.0.1:$STREAM_PORT$STREAM_PATH"
    }

    internal fun start(source: StreamSource): String {
        this.source = source
        if (!isAlive) {
            start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            Timber.d("TorrentStreamServer started on port $STREAM_PORT")
        }
        return localUrl()
    }

    /**
     * [streamUrl] with a file name made of [title], because players without other information
     * show the end of the URL. The server ignores that part.
     */
    fun titledUrl(streamUrl: String, title: String): String =
        "$streamUrl/${encodedFileName(title, source?.file?.extension.orEmpty())}"

    /** MIME type of the current video. */
    fun mimeType(): String = getMimeForFile(source?.file?.name.orEmpty())

    override fun stop() {
        source = null
        if (isAlive) {
            super.stop()
            Timber.d("TorrentStreamServer stopped")
        }
    }

    override fun serve(session: IHTTPSession): Response {
        val source = source ?: return newFixedLengthResponse(
            Response.Status.NOT_FOUND, MIME_PLAINTEXT, "No file"
        )
        val mimeType = getMimeForFile(source.file.name)
        // Players use ranges to seek, and to read an index at the end of the file.
        val rangeHeader = session.headers["range"]?.takeIf { it.startsWith("bytes=") }
            ?: return respond(Response.Status.OK, mimeType, source, 0L, source.length)
        val range = parseByteRange(rangeHeader, source.length)
            ?: return newFixedLengthResponse(
                Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "Range Not Satisfiable"
            ).apply { addHeader("Content-Range", "bytes */${source.length}") }
        return respond(
            Response.Status.PARTIAL_CONTENT, mimeType, source, range.first, range.last - range.first + 1,
        ).apply { addHeader("Content-Range", "bytes ${range.first}-${range.last}/${source.length}") }
    }

    private fun respond(
        status: Response.Status,
        mimeType: String,
        source: StreamSource,
        start: Long,
        length: Long,
    ): Response =
        newFixedLengthResponse(status, mimeType, StreamSourceInputStream(source, start), length)
            .apply { addHeader("Accept-Ranges", "bytes") }

    private fun getMimeForFile(name: String) = when {
        name.endsWith(".mp4", ignoreCase = true) -> "video/mp4"
        name.endsWith(".mkv", ignoreCase = true) -> "video/x-matroska"
        name.endsWith(".avi", ignoreCase = true) -> "video/x-msvideo"
        name.endsWith(".mov", ignoreCase = true) -> "video/quicktime"
        name.endsWith(".wmv", ignoreCase = true) -> "video/x-ms-wmv"
        name.endsWith(".webm", ignoreCase = true) -> "video/webm"
        else -> "video/*"
    }
}

internal fun encodedFileName(title: String, extension: String): String {
    // A slash would end the file name even when encoded: players decode the URL first.
    val name = title.replace('/', '-').replace('\\', '-').ifBlank { "video" }
    val file = if (extension.isEmpty()) name else "$name.$extension"
    return URLEncoder.encode(file, "UTF-8").replace("+", "%20")
}
