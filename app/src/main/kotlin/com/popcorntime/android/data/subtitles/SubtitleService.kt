package com.popcorntime.android.data.subtitles

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import timber.log.Timber

@Serializable
data class OsSearchResponse(
    val data: List<OsSubtitleItem> = emptyList(),
    @SerialName("total_pages") val totalPages: Int = 1,
)

@Serializable
data class OsSubtitleItem(
    val id: String = "",
    val attributes: OsSubtitleAttributes = OsSubtitleAttributes(),
)

@Serializable
data class OsSubtitleAttributes(
    val language: String = "",
    @SerialName("release") val release: String = "",
    @SerialName("download_count") val downloadCount: Int = 0,
    val files: List<OsSubtitleFile> = emptyList(),
)

@Serializable
data class OsSubtitleFile(
    @SerialName("file_id") val fileId: Int = 0,
    @SerialName("file_name") val fileName: String = "",
)

@Serializable
data class OsDownloadResponse(
    val link: String = "",
    @SerialName("file_name") val fileName: String = "",
)

@Serializable
data class OsDownloadRequest(
    @SerialName("file_id") val fileId: Int,
)

data class Subtitle(
    val language: String,
    val label: String,
    val fileId: Int,
    val fileName: String,
    var downloadUrl: String = "",
)

class SubtitleService constructor(
    private val client: HttpClient,
    private val osTokenStore: OsTokenStore,
) {
    companion object {
        private const val DEFAULT_BASE_URL = "https://api.opensubtitles.com/api/v1"
        private const val MAX_RESULTS = 10
    }

    private suspend fun resolveBaseUrl(): String {
        val storedBase = osTokenStore.getBaseUrl()
        return if (!storedBase.isNullOrBlank()) {
            val clean = storedBase
                .removePrefix("https://")
                .removePrefix("http://")
                .trimEnd('/')
                .removeSuffix("/api/v1")
            "https://$clean/api/v1"
        } else DEFAULT_BASE_URL
    }

    /**
     * Search subtitles for a movie, or for one episode when [season] and [episode] are given
     * ([imdbId] is then the show's IMDB ID).
     * Uses stored preferred languages when no explicit languages parameter is supplied.
     * Returns up to 10 subtitle options, grouped by language in order of preference and sorted
     * by download count within each language.
     */
    suspend fun searchSubtitles(
        imdbId: String,
        season: Int? = null,
        episode: Int? = null,
        languages: List<String>? = null,
    ): List<Subtitle> = runCatching {
        val effectiveLanguages = languages ?: osTokenStore.getPreferredLanguages()
        val found = mutableListOf<Subtitle>()
        var missing = effectiveLanguages
        // A page is filled by download count across all languages, so a less popular language
        // may not be on the first one. Ask again for just the languages that are missing.
        do {
            val params = subtitleSearchParameters(imdbId, season, episode, missing) ?: break
            val page = searchPage(params) ?: break
            found += page.toSubtitles()
            val stillMissing = missing.filter { language ->
                found.none { matchesLanguage(it.language, language) }
            }
            val retry = page.totalPages > 1 && stillMissing.isNotEmpty() && stillMissing.size < missing.size
            missing = stillMissing
        } while (retry)
        limitSubtitles(found.distinctBy { it.fileId }, effectiveLanguages, MAX_RESULTS)
    }.getOrElse { e ->
        if (e is CancellationException) throw e
        Timber.w(e, "SubtitleService: search failed for $imdbId")
        emptyList()
    }

    private suspend fun searchPage(params: Map<String, String>): OsSearchResponse? = runCatching {
        client.get("${resolveBaseUrl()}/subtitles") {
            header("Api-Key", osTokenStore.resolveApiKey())
            header("User-Agent", "PopcornTimeAndroid v1.0")
            params.forEach { (name, value) -> parameter(name, value) }
        }.body<OsSearchResponse>()
    }.getOrElse { e ->
        if (e is CancellationException) throw e
        Timber.w(e, "SubtitleService: search request failed")
        null
    }

    private fun OsSearchResponse.toSubtitles(): List<Subtitle> = data.flatMap { item ->
        item.attributes.files.map { file ->
            Subtitle(
                language = item.attributes.language,
                label = "${item.attributes.language.uppercase()} — ${item.attributes.release}",
                fileId = file.fileId,
                fileName = file.fileName,
            )
        }
    }

    /**
     * Get the direct download URL for a subtitle file.
     * Uses stored auth token and base URL when the user is logged in.
     */
    suspend fun getDownloadUrl(fileId: Int): String? = runCatching {
        val baseUrl = resolveBaseUrl()
        val token = osTokenStore.getToken()
        val response = client.post("$baseUrl/download") {
            header("Api-Key", osTokenStore.resolveApiKey())
            header("User-Agent", "PopcornTimeAndroid v1.0")
            if (!token.isNullOrBlank()) {
                header("Authorization", "Bearer $token")
            }
            contentType(ContentType.Application.Json)
            setBody(OsDownloadRequest(fileId))
        }.body<OsDownloadResponse>()
        response.link.takeIf { it.isNotBlank() }
    }.getOrElse { e ->
        if (e is CancellationException) throw e
        Timber.w(e, "SubtitleService: download URL fetch failed for fileId=$fileId")
        null
    }

    /**
     * Download subtitle content and return it as a String (SRT/VTT text).
     */
    suspend fun downloadSubtitle(url: String): String? = runCatching {
        client.get(url).body<String>()
    }.getOrElse { e ->
        Timber.w(e, "SubtitleService: download failed from $url")
        null
    }
}
