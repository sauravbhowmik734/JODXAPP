package com.jodx.videomusic.video

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.chunk.MediaChunk
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.BaseTrackSelection
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.BandwidthMeter
import kotlin.math.abs

/** The size the viewer picked. Zero leaves every choice to Media3. */
class QualitySwitchControl {
    @Volatile var width: Int = 0
    @Volatile var height: Int = 0
}

/**
 * Changes resolution inside one running selection. Re-selecting tracks would
 * rebuild the video stream and show the spinner; changing which track this
 * selection loads next keeps playing the buffered picture meanwhile.
 */
@UnstableApi
class QuickQualitySwitchFactory(private val control: QualitySwitchControl) : ExoTrackSelection.Factory {
    private val adaptive = AdaptiveTrackSelection.Factory()

    override fun createTrackSelections(
        definitions: Array<out ExoTrackSelection.Definition?>,
        bandwidthMeter: BandwidthMeter,
        mediaPeriodId: MediaSource.MediaPeriodId,
        timeline: Timeline,
    ): Array<ExoTrackSelection?> {
        val selections: Array<ExoTrackSelection?> =
            adaptive.createTrackSelections(definitions, bandwidthMeter, mediaPeriodId, timeline)
        if (control.height > 0) {
            definitions.forEachIndexed { index, definition ->
                if (definition != null && definition.tracks.size > 1 &&
                    definition.group.getFormat(definition.tracks[0]).height > 0
                ) {
                    selections[index] = PickedSizeSelection(definition.group, definition.tracks, control)
                }
            }
        }
        return selections
    }
}

@UnstableApi
private class PickedSizeSelection(
    group: TrackGroup,
    tracks: IntArray,
    private val control: QualitySwitchControl,
) : BaseTrackSelection(group, *tracks) {
    private var selected = wanted()

    private fun wanted(): Int {
        val target = minOf(control.width, control.height)
        return (0 until length()).minByOrNull { index ->
            val format = getFormat(index)
            abs(minOf(format.width, format.height) - target)
        } ?: 0
    }

    override fun getSelectedIndex(): Int = selected

    override fun getSelectionReason(): Int = C.SELECTION_REASON_MANUAL

    override fun getSelectionData(): Any? = null

    override fun updateSelectedTrack(
        playbackPositionUs: Long,
        bufferedDurationUs: Long,
        availableDurationUs: Long,
        queue: List<MediaChunk>,
        mediaChunkIterators: Array<out MediaChunkIterator>,
    ) {
        selected = wanted()
    }

    /** Keep a few seconds of the old picture, fetch the rest again at the new size. */
    override fun evaluateQueueSize(playbackPositionUs: Long, queue: List<MediaChunk>): Int {
        val format = getFormat(wanted())
        val stale = queue.indexOfFirst {
            it.startTimeUs - playbackPositionUs >= KEEP_US && it.trackFormat.height != format.height
        }
        return if (stale < 0) queue.size else stale
    }

    private companion object {
        const val KEEP_US = 4_000_000L
    }
}
