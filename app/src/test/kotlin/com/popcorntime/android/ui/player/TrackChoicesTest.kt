package com.popcorntime.android.ui.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.lang.reflect.Proxy

@Suppress("DEPRECATION")
class TrackChoicesTest {

    /** A video with two audio tracks; Media3 adds a prefix to all IDs when it merges a subtitle. */
    private fun video(prefix: String, vararg extra: Tracks.Group) = Tracks(
        listOf(
            group("${prefix}0", "video/avc"),
            group("${prefix}1", "audio/mp4a-latm"),
            group("${prefix}2", "audio/mp4a-latm"),
        ) + extra,
    )

    private fun group(id: String, mimeType: String) = Tracks.Group(
        TrackGroup(id, Format.Builder().setId(id).setSampleMimeType(mimeType).build()),
        false,
        intArrayOf(C.FORMAT_HANDLED),
        booleanArrayOf(false),
    )

    private val plain = video("")
    private val merged = video("0:", group("1:0", "application/x-subrip"))

    @Test
    fun `audio choice survives adding and removing a subtitle file`() {
        for ((before, after) in listOf(plain to merged, merged to plain)) {
            val chosen = TrackSelectionOverride(before.groups[2].mediaTrackGroup, 0)
            val parameters = TrackSelectionParameters.Builder().addOverride(chosen).build()
            val choice = audioChoice(before, parameters)
            assertEquals(AudioChoice(1, listOf(0)), choice)
            assertEquals(TrackSelectionOverride(after.groups[2].mediaTrackGroup, 0), choice?.overrideIn(after))
        }
    }

    @Test
    fun `no choice when the audio was left to the player`() {
        assertNull(audioChoice(plain, TrackSelectionParameters.Builder().build()))
    }

    @Test
    fun `a choice that does not exist any more is dropped`() {
        assertNull(AudioChoice(2, listOf(0)).overrideIn(plain))
        assertNull(AudioChoice(0, listOf(1)).overrideIn(plain))
    }

    private var parameters: TrackSelectionParameters = TrackSelectionParameters.Builder().build()
    private var tracks = Tracks.EMPTY
    private val reported = mutableListOf<TextTrackChoice>()
    private val choices: TrackChoices = TrackChoices(fakePlayer()) { reported += it }

    /** Implements just what [TrackChoices] uses. */
    private fun fakePlayer() = Proxy.newProxyInstance(
        Player::class.java.classLoader,
        arrayOf(Player::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getCurrentTracks" -> tracks
            "getTrackSelectionParameters" -> parameters
            "setTrackSelectionParameters" -> setParameters(args[0] as TrackSelectionParameters)
            else -> error("Unexpected call: ${method.name}")
        }
    } as Player

    private fun setParameters(new: TrackSelectionParameters) {
        if (new == parameters) return
        parameters = new
        choices.onTrackSelectionParametersChanged(new)
    }

    private fun load(new: Tracks) {
        tracks = Tracks.EMPTY
        choices.onTracksChanged(tracks)
        tracks = new
        choices.onTracksChanged(new)
    }

    private fun userPicks(group: Tracks.Group) =
        setParameters(parameters.buildUpon().setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build())

    private fun userTurnsTextOff() = setParameters(
        parameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_FORCED.inv())
            .build(),
    )

    private val url = "https://host/en.srt"
    private val external = group("1:$EXTERNAL_SUBTITLE_ID$url", "application/x-subrip")
    private val embedded = group("0:3", "application/x-subrip")
    private val withSubtitles = video("0:", embedded, external)

    @Test
    fun `reloading with a subtitle file selects it and keeps the audio`() {
        load(plain)
        userPicks(plain.groups[2])
        choices.applyText(TextTrackChoice.EXTERNAL, url)
        choices.onReload()
        load(withSubtitles)
        assertEquals(
            setOf(withSubtitles.groups[2].mediaTrackGroup, external.mediaTrackGroup),
            parameters.overrides.keys,
        )
        assertEquals(emptyList<TextTrackChoice>(), reported)
    }

    @Test
    fun `audio choice is not carried over to another item`() {
        load(plain)
        userPicks(plain.groups[2])
        choices.onNewItem()
        load(plain)
        assertEquals(emptySet<TrackGroup>(), parameters.overrides.keys)
    }

    @Test
    fun `only the user's own text choices are reported`() {
        load(withSubtitles)
        choices.applyText(TextTrackChoice.OFF, null)
        assertEquals(C.SELECTION_FLAG_FORCED.inv(), parameters.ignoredTextSelectionFlags)
        choices.applyText(TextTrackChoice.EXTERNAL, url)
        assertEquals(0, parameters.ignoredTextSelectionFlags)
        assertEquals(emptyList<TextTrackChoice>(), reported)

        userTurnsTextOff()
        userPicks(withSubtitles.groups[1]) // audio, with text still off
        userPicks(embedded)
        userPicks(external)
        assertEquals(
            listOf(TextTrackChoice.OFF, TextTrackChoice.EMBEDDED, TextTrackChoice.EXTERNAL),
            reported,
        )
    }
}
