package com.popcorntime.android.data.subtitles

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** Stored by name: do not rename the entries. */
enum class SubtitleFont { DEFAULT, SANS_SERIF, SERIF, MONOSPACE, CONDENSED, CASUAL }

/** Stored by name: do not rename the entries. */
enum class SubtitleEdge { NONE, OUTLINE, DROP_SHADOW, RAISED, DEPRESSED }

data class SubtitleStyle(
    val fontSizeMultiplier: Float = 1f,
    val fontColor: Int = android.graphics.Color.WHITE,
    val backgroundColor: Int = 0x80000000.toInt(),
    val font: SubtitleFont = SubtitleFont.DEFAULT,
    val bold: Boolean = false,
    val edge: SubtitleEdge = SubtitleEdge.NONE,
)

@Singleton
class SubtitleStyleStore @Inject constructor(
    @Named("subtitleStyleDataStore") private val prefs: DataStore<Preferences>,
) {
    private val FONT_SIZE_MULTIPLIER = floatPreferencesKey("font_size_multiplier")
    private val FONT_COLOR = intPreferencesKey("font_color")
    private val BACKGROUND_COLOR = intPreferencesKey("background_color")
    private val FONT_FAMILY = stringPreferencesKey("font_family")
    private val BOLD = booleanPreferencesKey("bold")
    private val EDGE_TYPE = stringPreferencesKey("edge_type")

    /** The saved style, or null when the user never changed it: the system's caption style applies. */
    fun observeStyle(): Flow<SubtitleStyle?> = prefs.data.map { p ->
        if (p.asMap().isEmpty()) return@map null
        SubtitleStyle(
            fontSizeMultiplier = p[FONT_SIZE_MULTIPLIER] ?: 1f,
            fontColor = p[FONT_COLOR] ?: android.graphics.Color.WHITE,
            backgroundColor = p[BACKGROUND_COLOR] ?: 0x80000000.toInt(),
            font = SubtitleFont.entries.firstOrNull { it.name == p[FONT_FAMILY] } ?: SubtitleFont.DEFAULT,
            bold = p[BOLD] ?: false,
            edge = SubtitleEdge.entries.firstOrNull { it.name == p[EDGE_TYPE] } ?: SubtitleEdge.NONE,
        )
    }

    suspend fun saveStyle(style: SubtitleStyle) {
        prefs.edit { p ->
            p[FONT_SIZE_MULTIPLIER] = style.fontSizeMultiplier
            p[FONT_COLOR] = style.fontColor
            p[BACKGROUND_COLOR] = style.backgroundColor
            p[FONT_FAMILY] = style.font.name
            p[BOLD] = style.bold
            p[EDGE_TYPE] = style.edge.name
        }
    }
}
