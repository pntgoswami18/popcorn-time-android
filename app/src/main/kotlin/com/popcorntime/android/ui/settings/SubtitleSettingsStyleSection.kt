package com.popcorntime.android.ui.settings

import android.util.TypedValue
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import com.popcorntime.android.R
import com.popcorntime.android.data.subtitles.SubtitleEdge
import com.popcorntime.android.data.subtitles.SubtitleFont
import com.popcorntime.android.data.subtitles.SubtitleStyle
import com.popcorntime.android.ui.player.applyStyle
import kotlin.math.roundToInt

private val FONTS = listOf(
    SubtitleFont.DEFAULT to R.string.subtitle_font_default,
    SubtitleFont.SANS_SERIF to R.string.subtitle_font_sans_serif,
    SubtitleFont.SERIF to R.string.subtitle_font_serif,
    SubtitleFont.MONOSPACE to R.string.subtitle_font_monospace,
    SubtitleFont.CONDENSED to R.string.subtitle_font_condensed,
    SubtitleFont.CASUAL to R.string.subtitle_font_casual,
)

private val EDGES = listOf(
    SubtitleEdge.NONE to R.string.subtitle_edge_none,
    SubtitleEdge.OUTLINE to R.string.subtitle_edge_outline,
    SubtitleEdge.DROP_SHADOW to R.string.subtitle_edge_drop_shadow,
    SubtitleEdge.RAISED to R.string.subtitle_edge_raised,
    SubtitleEdge.DEPRESSED to R.string.subtitle_edge_depressed,
)

private val TEXT_COLORS = listOf(
    0xFFFFFFFF.toInt() to R.string.subtitle_color_white,
    0xFFFFFF00.toInt() to R.string.subtitle_color_yellow,
    0xFF00FFFF.toInt() to R.string.subtitle_color_cyan,
    0xFF00FF00.toInt() to R.string.subtitle_color_green,
)

private val BACKGROUNDS = listOf(
    0x00000000 to R.string.subtitle_background_none,
    0x80000000.toInt() to R.string.subtitle_background_translucent,
    0xFF000000.toInt() to R.string.subtitle_background_solid,
)

private const val PREVIEW_TEXT_SIZE_SP = 20f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SubtitleStyleSection(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.subtitle_style_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        SubtitlePreview(style)
        Text(
            stringResource(R.string.subtitle_style_size, (style.fontSizeMultiplier * 100).roundToInt()),
            style = MaterialTheme.typography.bodyMedium,
        )
        Slider(
            value = style.fontSizeMultiplier,
            onValueChange = { onChange(style.copy(fontSizeMultiplier = it)) },
            valueRange = 0.5f..2f,
            steps = 5, // 25% apart
        )
        ChipGroup(R.string.subtitle_style_font, FONTS, style.font) { onChange(style.copy(font = it)) }
        FilterChip(
            selected = style.bold,
            onClick = { onChange(style.copy(bold = !style.bold)) },
            label = { Text(stringResource(R.string.subtitle_style_bold), fontWeight = FontWeight.Bold) },
        )
        ChipGroup(R.string.subtitle_style_edge, EDGES, style.edge) { onChange(style.copy(edge = it)) }
        ChipGroup(R.string.subtitle_style_color, TEXT_COLORS, style.fontColor) {
            onChange(style.copy(fontColor = it))
        }
        ChipGroup(R.string.subtitle_style_background, BACKGROUNDS, style.backgroundColor) {
            onChange(style.copy(backgroundColor = it))
        }
    }
}

/** Uses the player's own subtitle view, so it looks the same as during playback. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun SubtitlePreview(style: SubtitleStyle) {
    val sample = stringResource(R.string.subtitle_style_preview)
    AndroidView(
        factory = { context -> SubtitleView(context) },
        update = { view ->
            view.applyStyle(style)
            view.setFixedTextSize(
                TypedValue.COMPLEX_UNIT_SP,
                PREVIEW_TEXT_SIZE_SP * style.fontSizeMultiplier,
            )
            view.setCues(listOf(Cue.Builder().setText(sample).build()))
        },
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF7A93A8), Color(0xFF3B4A3F)))),
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun <T> ChipGroup(
    @StringRes title: Int,
    options: List<Pair<T, Int>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (option, label) ->
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(stringResource(label)) },
                )
            }
        }
    }
}
