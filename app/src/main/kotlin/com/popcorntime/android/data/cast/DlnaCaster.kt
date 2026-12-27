package com.popcorntime.android.data.cast

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import timber.log.Timber

class DlnaCaster(private val httpClient: HttpClient) {

    suspend fun stop(renderer: DlnaRenderer? = null): Result<Unit> {
        if (renderer == null) return Result.success(Unit)
        return runCatching {
            val controlUrl = "http://${renderer.host}:${renderer.port}/AVTransport/control"
            val stopBody = """
                <?xml version="1.0"?>
                <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
                    s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                  <s:Body>
                    <u:Stop xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                      <InstanceID>0</InstanceID>
                    </u:Stop>
                  </s:Body>
                </s:Envelope>
            """.trimIndent()
            httpClient.post(controlUrl) {
                contentType(ContentType.Text.Xml)
                header("SOAPACTION", "\"urn:schemas-upnp-org:service:AVTransport:1#Stop\"")
                setBody(stopBody)
            }
            Timber.d("DLNA stop sent to ${renderer.name}")
        }
    }

    suspend fun playUrl(
        renderer: DlnaRenderer,
        streamUrl: String,
        title: String,
        mimeType: String,
    ): Result<Unit> {
        return runCatching {
            val controlUrl = "http://${renderer.host}:${renderer.port}/AVTransport/control"
            val escapedUrl = streamUrl.escapeXml()
            // XML inside XML, so it is escaped as a whole once more.
            val metadata = didlLite(streamUrl, title, mimeType).escapeXml()

            // 1. SetAVTransportURI
            val setUriBody = """
                <?xml version="1.0"?>
                <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
                    s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                  <s:Body>
                    <u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                      <InstanceID>0</InstanceID>
                      <CurrentURI>$escapedUrl</CurrentURI>
                      <CurrentURIMetaData>$metadata</CurrentURIMetaData>
                    </u:SetAVTransportURI>
                  </s:Body>
                </s:Envelope>
            """.trimIndent()

            val setUri = httpClient.post(controlUrl) {
                contentType(ContentType.Text.Xml)
                header("SOAPACTION", "\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"")
                setBody(setUriBody)
            }
            check(setUri.status.isSuccess()) { "${renderer.name}: ${setUri.status}" }

            // 2. Play
            val playBody = """
                <?xml version="1.0"?>
                <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
                    s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                  <s:Body>
                    <u:Play xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                      <InstanceID>0</InstanceID>
                      <Speed>1</Speed>
                    </u:Play>
                  </s:Body>
                </s:Envelope>
            """.trimIndent()

            val play = httpClient.post(controlUrl) {
                contentType(ContentType.Text.Xml)
                header("SOAPACTION", "\"urn:schemas-upnp-org:service:AVTransport:1#Play\"")
                setBody(playBody)
            }
            check(play.status.isSuccess()) { "${renderer.name}: ${play.status}" }

            Timber.d("DLNA play sent to ${renderer.name}")
        }
    }
}

/** Describes the video to a renderer, which otherwise has only the URL to show. */
internal fun didlLite(url: String, title: String, mimeType: String): String =
    """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" """ +
        """xmlns:dc="http://purl.org/dc/elements/1.1/" """ +
        """xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">""" +
        """<item id="0" parentID="-1" restricted="1">""" +
        "<dc:title>${title.escapeXml()}</dc:title>" +
        "<upnp:class>object.item.videoItem.movie</upnp:class>" +
        """<res protocolInfo="http-get:*:${mimeType.escapeXml()}:*">${url.escapeXml()}</res>""" +
        "</item></DIDL-Lite>"

internal fun String.escapeXml(): String = this
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
