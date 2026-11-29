package com.mkscustomworks.proeditstudio

/**
 * Resolves a timeline time to the primary video item used by the preview player.
 * The returned item index is always in the same sorted order used to build the preview playlist.
 */
data class TimelinePlaybackTarget(
    val clip: VideoClip?,
    val clipIndex: Int?,
    val timelinePositionMs: Long,
    val timelineOffsetMs: Long,
    val sourceOffsetMs: Long,
    val nextClip: VideoClip?,
    val nextClipIndex: Int?
) {
    val isGap: Boolean get() = clip == null && nextClip != null
    val isAtEnd: Boolean get() = clip == null && nextClip == null
}

object TimelinePlaybackMapper {
    fun locate(project: EditorProject, positionMs: Long): TimelinePlaybackTarget {
        val clips = project.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }
        val end = clips.maxOfOrNull { it.timelineEndMs } ?: 0L
        val position = positionMs.coerceIn(0L, maxOf(project.durationMs, end))
        val activeIndex = clips.indexOfFirst { position >= it.timelineStartMs && position < it.timelineEndMs }
        if (activeIndex >= 0) {
            val clip = clips[activeIndex]
            val localTimeline = (position - clip.timelineStartMs).coerceIn(0L, clip.timelineLengthMs)
            val sourceOffset = clip.sourceOffsetForTimelineOffset(localTimeline)
            return TimelinePlaybackTarget(
                clip, activeIndex, position, localTimeline,
                if (clip.reverse) (clip.sourceLengthMs - sourceOffset).coerceIn(0L, clip.sourceLengthMs)
                else sourceOffset,
                clips.getOrNull(activeIndex + 1), activeIndex + 1
            )
        }
        val nextIndex = clips.indexOfFirst { it.timelineStartMs > position }
        val next = clips.getOrNull(nextIndex)
        val previous = clips.lastOrNull { it.timelineEndMs <= position }
        return TimelinePlaybackTarget(
            clip = null,
            clipIndex = null,
            timelinePositionMs = position,
            timelineOffsetMs = (position - (previous?.timelineEndMs ?: 0L)).coerceAtLeast(0L),
            sourceOffsetMs = 0L,
            nextClip = next,
            nextClipIndex = nextIndex.takeIf { it >= 0 }
        )
    }
}
