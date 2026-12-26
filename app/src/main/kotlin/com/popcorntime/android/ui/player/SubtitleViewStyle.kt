package com.popcorntime.android.ui.player

import android.graphics.Color
import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.popcorntime.android.data.subtitles.SubtitleEdge
import com.popcorntime.android.data.subtitles.SubtitleFont
import com.popcorntime.android.data.subtitles.SubtitleStyle

/**
 * Applies the user's colors, font and edge. Text size is left to the caller, as the player
 * scales it with the video and the settings preview does not.
 */
@OptIn(UnstableApi::class)
fun SubtitleView.applyStyle(style: SubtitleStyle) {
    val family: String? = when (style.font) {
        SubtitleFont.DEFAULT -> null
        SubtitleFont.SANS_SERIF -> "sans-serif"
        SubtitleFont.SERIF -> "serif"
        SubtitleFont.MONOSPACE -> "monospace"
        SubtitleFont.CONDENSED -> "sans-serif-condensed"
        SubtitleFont.CASUAL -> "casual"
    }
    val typeface = Typeface.create(family, if (style.bold) Typeface.BOLD else Typeface.NORMAL)
    // Colors and fonts set in the subtitle file would otherwise override the user's.
    setApplyEmbeddedStyles(false)
    setStyle(
        CaptionStyleCompat(
            style.fontColor,
            style.backgroundColor,
            Color.TRANSPARENT,
            when (style.edge) {
                SubtitleEdge.NONE -> CaptionStyleCompat.EDGE_TYPE_NONE
                SubtitleEdge.OUTLINE -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
                SubtitleEdge.DROP_SHADOW -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
                SubtitleEdge.RAISED -> CaptionStyleCompat.EDGE_TYPE_RAISED
                SubtitleEdge.DEPRESSED -> CaptionStyleCompat.EDGE_TYPE_DEPRESSED
            },
            Color.BLACK,
            typeface,
        ),
    )
}
