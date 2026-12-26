package com.popcorntime.android.data.sources

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.popcorntime.android.domain.model.TorrentSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Singleton

@Singleton
class TorrentSourcePrefs constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private val movieSourceKey = stringPreferencesKey("active_movie_source")
    private val showSourceKey = stringPreferencesKey("active_show_source")
    private val jackettUrlKey = stringPreferencesKey("jackett_url")
    private val jackettApiKeyKey = stringPreferencesKey("jackett_api_key")
    private val movieServersKey = stringPreferencesKey("butter_movie_servers")
    private val showServersKey = stringPreferencesKey("butter_show_servers")

    companion object {
        /**
         * Default Butter / popcorn-ru API mirrors — matches popcorn-desktop
         * settings.js (customMoviesServer / customSeriesServer). These rotate and
         * die every few months, which is why they are user-overridable below:
         * when they stop answering, the user can paste fresh mirrors in Source
         * settings instead of being stuck until the app is rebuilt.
         */
        val DEFAULT_MOVIE_SERVERS = listOf(
            "https://fusme.link/",
            "https://jfper.link/",
            "https://uxert.link/",
            "https://yrkde.link/",
            "https://yts.bz/",
        )

        // Same mirrors minus yts.bz, which is a movies-only API and does not
        // answer shows/ requests at all.
        val DEFAULT_SHOW_SERVERS = listOf(
            "https://fusme.link/",
            "https://jfper.link/",
            "https://uxert.link/",
            "https://yrkde.link/",
        )

        /**
         * Parse a comma- or newline-separated server list into normalised base
         * URLs (each guaranteed to end with '/'). Blank entries are dropped.
         * Entries without a scheme get `https://` prepended ("fusme.link" →
         * "https://fusme.link/"); entries with a non-http(s) scheme or that
         * don't parse as a URL with a host are dropped, so a typo can't inject a
         * malformed base URL into the rotation. Returns an empty list if nothing
         * usable is present (callers then fall back to the built-in defaults).
         */
        fun parseServers(raw: String): List<String> =
            raw.split(',', '\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { normalizeServerUrl(it) }

        private fun normalizeServerUrl(entry: String): String? {
            val lower = entry.lowercase()
            val withScheme = when {
                lower.startsWith("http://") || lower.startsWith("https://") -> entry
                "://" in entry -> return null // unsupported scheme (ftp://, …)
                else -> "https://$entry"
            }
            // Must parse as a URL with a real host, else it's junk — drop it.
            val host = runCatching { java.net.URI(withScheme).host }.getOrNull()
            if (host.isNullOrBlank()) return null
            return if (withScheme.endsWith('/')) withScheme else "$withScheme/"
        }

        /** Render a server list back to the comma-separated form the user edits. */
        fun formatServers(servers: List<String>): String = servers.joinToString(", ")
    }

    suspend fun getMovieSource(): TorrentSource {
        val storedString = dataStore.data.first()[movieSourceKey] ?: TorrentSource.YTS.name
        return TorrentSource.entries.firstOrNull { it.name == storedString } ?: TorrentSource.YTS
    }

    suspend fun getShowSource(): TorrentSource {
        val storedString = dataStore.data.first()[showSourceKey] ?: TorrentSource.EZTV.name
        return TorrentSource.entries.firstOrNull { it.name == storedString } ?: TorrentSource.EZTV
    }

    suspend fun setMovieSource(source: TorrentSource) {
        dataStore.edit { it[movieSourceKey] = source.name }
    }

    suspend fun setShowSource(source: TorrentSource) {
        dataStore.edit { it[showSourceKey] = source.name }
    }

    suspend fun getJackettUrl(): String =
        dataStore.data.first()[jackettUrlKey] ?: ""

    suspend fun getJackettApiKey(): String =
        dataStore.data.first()[jackettApiKeyKey] ?: ""

    suspend fun saveJackettConfig(url: String, apiKey: String) {
        dataStore.edit { prefs ->
            prefs[jackettUrlKey] = url
            prefs[jackettApiKeyKey] = apiKey
        }
    }

    /**
     * Current Butter movie mirrors: the user's override if set and non-empty,
     * otherwise [DEFAULT_MOVIE_SERVERS]. Always returns at least the defaults,
     * so content browsing never ends up with an empty server list.
     */
    suspend fun getMovieServers(): List<String> {
        val custom = dataStore.data.first()[movieServersKey]
        return custom?.let { parseServers(it) }?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_MOVIE_SERVERS
    }

    suspend fun getShowServers(): List<String> {
        val custom = dataStore.data.first()[showServersKey]
        return custom?.let { parseServers(it) }?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_SHOW_SERVERS
    }

    /** The raw override string the user typed (empty string = using defaults). */
    suspend fun getMovieServersRaw(): String =
        dataStore.data.first()[movieServersKey] ?: ""

    suspend fun getShowServersRaw(): String =
        dataStore.data.first()[showServersKey] ?: ""

    /** Save (or, with a blank value, clear → fall back to defaults) overrides. */
    suspend fun saveMovieServers(raw: String) {
        dataStore.edit { prefs ->
            if (raw.isBlank()) prefs.remove(movieServersKey)
            else prefs[movieServersKey] = raw.trim()
        }
    }

    suspend fun saveShowServers(raw: String) {
        dataStore.edit { prefs ->
            if (raw.isBlank()) prefs.remove(showServersKey)
            else prefs[showServersKey] = raw.trim()
        }
    }

    fun observeMovieSource(): Flow<TorrentSource> =
        dataStore.data.map { prefs ->
            val storedString = prefs[movieSourceKey] ?: TorrentSource.YTS.name
            TorrentSource.entries.firstOrNull { it.name == storedString } ?: TorrentSource.YTS
        }

    fun observeShowSource(): Flow<TorrentSource> =
        dataStore.data.map { prefs ->
            val storedString = prefs[showSourceKey] ?: TorrentSource.EZTV.name
            TorrentSource.entries.firstOrNull { it.name == storedString } ?: TorrentSource.EZTV
        }
}
