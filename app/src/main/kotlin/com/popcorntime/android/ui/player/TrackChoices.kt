package com.popcorntime.android.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/** Marks the track of a subtitle file we added, as opposed to one embedded in the video. */
internal const val EXTERNAL_SUBTITLE_ID = "external-subtitle:"

/**
 * Applies the app's subtitle choice to [player], reports the choices made in the player's own
 * menu, and carries the audio choice over when the same video is reloaded with other subtitles.
 */
@OptIn(UnstableApi::class)
internal class TrackChoices(
    private val player: Player,
    private val onTextTrackChosen: (TextTrackChoice) -> Unit,
) : Player.Listener {

    /** Subtitle file to select once the player has found its track. */
    private var pendingSubtitleUrl: String? = null

    /** Audio track to select again once the reloaded video's tracks are known. */
    private var pendingAudio: AudioChoice? = null

    /** Our own last change, to tell it from the user's. Compared by identity. */
    private var ownParameters: TrackSelectionParameters? = null
    private var textSelection = player.trackSelectionParameters.textSelection()

    /** Makes the player follow the choice made in the app. */
    fun applyText(choice: TextTrackChoice, externalUrl: String?) {
        pendingSubtitleUrl = null
        when (choice) {
            TextTrackChoice.UNSET -> change {
                clearOverridesOfType(C.TRACK_TYPE_TEXT)
                setIgnoredTextSelectionFlags(0)
            }
            // The same as "None" in the player's menu. Forced subtitles are still shown.
            TextTrackChoice.OFF -> change {
                clearOverridesOfType(C.TRACK_TYPE_TEXT)
                setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())
            }
            TextTrackChoice.EXTERNAL ->
                if (externalUrl != null && !selectExternal(externalUrl, player.currentTracks)) {
                    pendingSubtitleUrl = externalUrl
                }
            TextTrackChoice.EMBEDDED -> Unit
        }
    }

    /** Call before loading another item. */
    fun onNewItem() {
        pendingAudio = null
        change { clearOverridesOfType(C.TRACK_TYPE_AUDIO) }
    }

    /** Call before loading the current item again with other subtitles. */
    fun onReload() {
        val tracks = player.currentTracks
        // Without tracks the previous reload hasn't finished, so its pending choice still counts.
        if (!tracks.isEmpty) pendingAudio = audioChoice(tracks, player.trackSelectionParameters)
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (tracks.isEmpty) return
        pendingAudio?.let { choice ->
            pendingAudio = null
            choice.overrideIn(tracks)?.let { change { setOverrideForType(it) } }
        }
        pendingSubtitleUrl?.let { if (selectExternal(it, tracks)) pendingSubtitleUrl = null }
    }

    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
        val selection = parameters.textSelection()
        val textChanged = selection != textSelection
        textSelection = selection
        if (!textChanged || parameters === ownParameters) return
        pendingSubtitleUrl = null
        onTextTrackChosen(selection.choice())
    }

    private fun selectExternal(url: String, tracks: Tracks): Boolean {
        val group = tracks.groups.map { it.mediaTrackGroup }.firstOrNull {
            it.isExternalSubtitle() && it.getFormat(0).id?.endsWith(EXTERNAL_SUBTITLE_ID + url) == true
        } ?: return false
        // Override, as the video may have a default track or the user may have turned text off.
        change {
            setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            setIgnoredTextSelectionFlags(0)
            setOverrideForType(TrackSelectionOverride(group, 0))
        }
        return true
    }

    private fun change(block: TrackSelectionParameters.Builder.() -> Unit) {
        val parameters = player.trackSelectionParameters.buildUpon().apply(block).build()
        ownParameters = parameters
        player.trackSelectionParameters = parameters
    }
}

/**
 * An audio track by position among the audio tracks. Adding or removing a subtitle file changes
 * the IDs of all tracks, so an override for one no longer matches, but not their order.
 */
internal data class AudioChoice(val group: Int, val tracks: List<Int>) {
    fun overrideIn(tracks: Tracks): TrackSelectionOverride? =
        audioGroups(tracks).getOrNull(group)
            ?.takeIf { group -> this.tracks.all { it < group.length } }
            ?.let { TrackSelectionOverride(it, this.tracks) }
}

/** The user's audio track, or null when it was left to the player. */
internal fun audioChoice(tracks: Tracks, parameters: TrackSelectionParameters): AudioChoice? {
    audioGroups(tracks).forEachIndexed { i, group ->
        parameters.overrides[group]?.let { return AudioChoice(i, it.trackIndices) }
    }
    return null
}

private fun audioGroups(tracks: Tracks): List<TrackGroup> =
    tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.map { it.mediaTrackGroup }

private data class TextSelection(val override: TrackSelectionOverride?, val ignoredFlags: Int) {
    fun choice(): TextTrackChoice = when {
        override != null ->
            if (override.mediaTrackGroup.isExternalSubtitle()) TextTrackChoice.EXTERNAL
            else TextTrackChoice.EMBEDDED
        ignoredFlags != 0 -> TextTrackChoice.OFF
        else -> TextTrackChoice.UNSET
    }
}

@OptIn(UnstableApi::class)
private fun TrackSelectionParameters.textSelection() = TextSelection(
    overrides.values.firstOrNull { it.type == C.TRACK_TYPE_TEXT },
    ignoredTextSelectionFlags,
)

@OptIn(UnstableApi::class)
private fun TrackGroup.isExternalSubtitle(): Boolean =
    type == C.TRACK_TYPE_TEXT && getFormat(0).id?.contains(EXTERNAL_SUBTITLE_ID) == true
