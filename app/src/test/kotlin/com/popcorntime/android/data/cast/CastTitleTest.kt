package com.popcorntime.android.data.cast

import com.popcorntime.android.data.torrent.encodedFileName
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import javax.xml.parsers.DocumentBuilderFactory

class CastTitleTest {

    private val title = "Tom & Jerry <\"1\">"
    private val url = "http://10.0.0.2:8888/stream/a%20b.mkv?x=1&y=2"
    private val renderer = DlnaRenderer("TV", "10.0.0.3", 80)

    private fun parse(xml: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(xml.trim().byteInputStream())

    @Test
    fun `the file name survives decoding`() {
        val encoded = encodedFileName("Show - S01E02 · 50% + ½?", "mkv")
        assertTrue(encoded, encoded.none { it in " +?/·" })
        assertEquals("Show - S01E02 · 50% + ½?.mkv", URLDecoder.decode(encoded, "UTF-8"))
    }

    @Test
    fun `a slash does not cut the file name off`() {
        assertEquals("Face-Off.mp4", encodedFileName("Face/Off", "mp4"))
        assertEquals("video", encodedFileName("", ""))
    }

    @Test
    fun `a renderer is told the title`() = runTest {
        val bodies = mutableListOf<String>()
        val client = HttpClient(MockEngine { bodies += it.body.toByteArray().decodeToString(); respond("") })

        assertTrue(DlnaCaster(client).playUrl(renderer, url, title, "video/x-matroska").isSuccess)

        val request = parse(bodies.first())
        assertEquals(url, request.getElementsByTagName("CurrentURI").item(0).textContent)
        val metadata = parse(request.getElementsByTagName("CurrentURIMetaData").item(0).textContent)
        assertEquals(title, metadata.getElementsByTagName("dc:title").item(0).textContent)
        assertEquals(url, metadata.getElementsByTagName("res").item(0).textContent)
    }

    @Test
    fun `a refusal is a failure, because success pauses the local player`() = runTest {
        val refusing = HttpClient(MockEngine { respondError(HttpStatusCode.Unauthorized) })
        assertTrue(DlnaCaster(refusing).playUrl(renderer, url, title, "video/mp4").isFailure)
        assertTrue(KodiCaster(refusing).openUrl("h", 1, url).isFailure)

        val kodiError = HttpClient(MockEngine { respond("""{"error":{"code":-1,"message":"No"},"id":1}""") })
        assertEquals("Kodi: No", KodiCaster(kodiError).openUrl("h", 1, url).exceptionOrNull()?.message)
        val kodiOk = HttpClient(MockEngine { respond("""{"id":1,"jsonrpc":"2.0","result":"OK"}""") })
        assertTrue(KodiCaster(kodiOk).openUrl("h", 1, url).isSuccess)
    }
}
