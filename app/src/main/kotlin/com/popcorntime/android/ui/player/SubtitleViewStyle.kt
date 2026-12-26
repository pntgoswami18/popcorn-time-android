package com.popcorntime.android.ui.player

import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.TypefaceSpan
import androidx.annotation.OptIn
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.popcorntime.android.data.subtitles.SubtitleEdge
import com.popcorntime.android.data.subtitles.SubtitleFont
import com.popcorntime.android.data.subtitles.SubtitleStyle

/**
 * Applies the user's colors, font and edge, or the system's caption style when [style] is null
 * because the user never changed it in the app. Text size is left to the caller, as the player
 * scales it with the video and the settings preview does not.
 */
@OptIn(UnstableApi::class)
fun SubtitleView.applyStyle(style: SubtitleStyle?) {
    setApplyEmbeddedStyles(true)
    // Sizes set in the subtitle file would otherwise override the user's. For its colors and
    // fonts see [withoutOverriddenStyles].
    setApplyEmbeddedFontSizes(style == null)
    if (style == null) {
        setUserDefaultStyle()
        return
    }
    val family: String? = when (style.font) {
        SubtitleFont.DEFAULT -> null
        SubtitleFont.SANS_SERIF -> "sans-serif"
        SubtitleFont.SERIF -> "serif"
        SubtitleFont.MONOSPACE -> "monospace"
        SubtitleFont.CONDENSED -> "sans-serif-condensed"
        SubtitleFont.CASUAL -> "casual"
    }
    val typeface = Typeface.create(family, if (style.bold) Typeface.BOLD else Typeface.NORMAL)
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

/**
 * Drops the colors and fonts set in the subtitle file, which would win over the user's. Unlike
 * [SubtitleView.setApplyEmbeddedStyles] this keeps italics, underlines and the like.
 */
@OptIn(UnstableApi::class)
internal fun Cue.withoutOverriddenStyles(): Cue {
    val builder = buildUpon().clearWindowColor()
    if (text is Spanned) {
        val copy = SpannableString(text)
        copy.getSpans(0, copy.length, Any::class.java)
            .filter { it is ForegroundColorSpan || it is BackgroundColorSpan || it is TypefaceSpan }
            .forEach(copy::removeSpan)
        builder.setText(copy)
    }
    return builder.build()
}
