package com.mkscustomworks.proeditstudio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Shared pixel/time mapping for ruler, clips, playhead and drag gestures. */
data class TimelineViewport(
    val pixelsPerSecond: Float = 72f,
    val scrollOffsetMs: Long = 0L,
    val viewportWidthPx: Float = 0f,
    val snapTolerancePx: Float = 10f
) {
    init {
        require(pixelsPerSecond in 1f..2_000f)
        require(scrollOffsetMs >= 0L)
        require(viewportWidthPx >= 0f)
        require(snapTolerancePx >= 0f)
    }
    val pixelsPerMs: Float get() = pixelsPerSecond / 1_000f
    fun timeAt(xPx: Float): Long =
        (scrollOffsetMs + xPx.coerceAtLeast(0f) / pixelsPerMs).toLong().coerceAtLeast(0L)
    fun xAt(timeMs: Long): Float = (timeMs - scrollOffsetMs) * pixelsPerMs
    fun zoom(factor: Float, anchorXPx: Float): TimelineViewport {
        val nextScale = (pixelsPerSecond * factor.coerceIn(0.1f, 10f)).coerceIn(1f, 2_000f)
        val anchorTime = timeAt(anchorXPx)
        val nextOffset = (anchorTime - anchorXPx / (nextScale / 1_000f)).toLong().coerceAtLeast(0L)
        return copy(pixelsPerSecond = nextScale, scrollOffsetMs = nextOffset)
    }
    fun scrollBy(deltaPx: Float, contentDurationMs: Long): TimelineViewport {
        val visibleDurationMs = (viewportWidthPx / pixelsPerMs).toLong()
        val maxOffset = max(0L, contentDurationMs - visibleDurationMs)
        val next = (scrollOffsetMs + deltaPx / pixelsPerMs).toLong().coerceIn(0L, maxOffset)
        return copy(scrollOffsetMs = next)
    }
    fun snap(timeMs: Long, candidatesMs: Iterable<Long>): Long {
        val toleranceMs = snapTolerancePx / pixelsPerMs
        val nearest = candidatesMs.asSequence().filter { it >= 0L }
            .minByOrNull { abs(it - timeMs).toFloat() } ?: return timeMs.coerceAtLeast(0L)
        return if (abs(nearest - timeMs) <= toleranceMs) nearest else timeMs.coerceAtLeast(0L)
    }
    fun snapPoints(project: EditorProject, excludingClipId: String? = null): List<Long> = buildList {
        add(0L)
        project.videoTracks.flatten().filterNot { it.id == excludingClipId }.forEach {
            add(it.timelineStartMs); add(it.timelineEndMs)
        }
        project.audioTracks.flatten().forEach { add(it.timelineStartMs); add(it.timelineEndMs) }
        project.markers.forEach { add(it.positionMs) }
    }.distinct().sorted()
}

/** Pure drag state; the UI can render proposedStartMs as an insertion/drop preview. */
data class TimelineClipDrag(
    val clipId: String,
    val trackIndex: Int,
    val pointerDownXPx: Float,
    val clipStartAtPointerDownMs: Long,
    val proposedStartMs: Long = clipStartAtPointerDownMs
) {
    fun update(pointerXPx: Float, viewport: TimelineViewport, project: EditorProject): TimelineClipDrag {
        val deltaMs = ((pointerXPx - pointerDownXPx) / viewport.pixelsPerMs).toLong()
        val raw = (clipStartAtPointerDownMs + deltaMs).coerceAtLeast(0L)
        val snapped = viewport.snap(raw, viewport.snapPoints(project, clipId))
        return copy(proposedStartMs = snapped)
    }
    fun commit(commands: EditorCommands): EditorProject =
        commands.moveVideoToTrack(clipId, trackIndex, proposedStartMs)
}

/** Edge-trim preview in source time, preserving a non-empty clip. */
data class TimelineTrimPreview(val sourceInMs: Long, val sourceOutMs: Long) {
    fun moveStart(deltaSourceMs: Long): TimelineTrimPreview {
        val next = (sourceInMs + deltaSourceMs).coerceIn(0L, (sourceOutMs - 1L).coerceAtLeast(0L))
        return copy(sourceInMs = next)
    }
    fun moveEnd(deltaSourceMs: Long, sourceDurationMs: Long): TimelineTrimPreview {
        val next = (sourceOutMs + deltaSourceMs).coerceIn(sourceInMs + 1L, sourceDurationMs)
        return copy(sourceOutMs = next)
    }
}
