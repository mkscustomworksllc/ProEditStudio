package com.mkscustomworks.proeditstudio

import kotlin.math.max
import kotlin.math.min

/**
 * Time-domain compositor plan shared by preview and export adapters.
 *
 * This class deliberately contains no Android/Media3 dependencies: for any project snapshot and
 * timeline timestamp it deterministically describes every visible video, audio, text and image
 * layer, including evaluated keyframes and transition weights.
 */
data class VideoLayerFrame(
    val trackIndex: Int,
    val clip: VideoClip,
    val sourcePositionMs: Long,
    val opacity: Float,
    val transform: Transform2D,
    val transition: TransitionKind = TransitionKind.NONE,
    val transitionProgress: Float = 0f
)

data class AudioLayerFrame(
    val trackIndex: Int,
    val clip: AudioClip,
    val sourcePositionMs: Long,
    val gain: Float
)

data class TextLayerFrame(val layer: TextLayer, val opacity: Float)
data class OverlayLayerFrame(val layer: OverlayLayer, val opacity: Float)

data class TimelineFrame(
    val positionMs: Long,
    val video: List<VideoLayerFrame>,
    val audio: List<AudioLayerFrame>,
    val text: List<TextLayerFrame>,
    val overlays: List<OverlayLayerFrame>
)


data class AudioGainSegment(
    val timelineOffsetMs: Long,
    val sourceInMs: Long,
    val sourceOutMs: Long,
    val gain: Float
) {
    val durationMs: Long get() = (sourceOutMs - sourceInMs).coerceAtLeast(0L)
}

object TimelineRenderPlanner {
    fun at(project: EditorProject, positionMs: Long): TimelineFrame {
        val time = positionMs.coerceIn(0L, max(project.durationMs, 0L))
        val video = mutableListOf<VideoLayerFrame>()
        project.videoTracks.forEachIndexed { trackIndex, track ->
            val ordered = track.sortedBy { it.timelineStartMs }
            ordered.forEachIndexed clipLoop@ { index, clip ->
                if (time < clip.timelineStartMs || time >= clip.timelineEndMs) return@clipLoop
                val local = (time - clip.timelineStartMs).coerceAtLeast(0L)
                val sourceOffset = clip.sourceOffsetForTimelineOffset(local)
                var opacity = evaluate(clip.opacityKeyframes, local, clip.transform.opacity).coerceIn(0f, 1f)
                var transition = TransitionKind.NONE
                var progress = 0f
                val duration = clip.transitionDurationMs.coerceAtMost(clip.timelineLengthMs)
                if (clip.transitionOut != TransitionKind.NONE && duration > 0L &&
                    time >= clip.timelineEndMs - duration) {
                    transition = clip.transitionOut
                    progress = ((time - (clip.timelineEndMs - duration)).toFloat() / duration).coerceIn(0f, 1f)
                    if (transition == TransitionKind.FADE || transition == TransitionKind.DISSOLVE) {
                        opacity *= 1f - progress
                    }
                }
                // The next clip's incoming weight is evaluated from the previous clip's transition.
                val previous = ordered.getOrNull(index - 1)
                if (previous != null && previous.transitionOut != TransitionKind.NONE) {
                    val incomingDuration = previous.transitionDurationMs.coerceAtMost(previous.timelineLengthMs)
                    if (incomingDuration > 0L && time >= previous.timelineEndMs - incomingDuration &&
                        time < previous.timelineEndMs) {
                        val incoming = ((time - (previous.timelineEndMs - incomingDuration)).toFloat() /
                            incomingDuration).coerceIn(0f, 1f)
                        if (previous.transitionOut == TransitionKind.FADE ||
                            previous.transitionOut == TransitionKind.DISSOLVE) opacity *= incoming
                        transition = previous.transitionOut
                        progress = incoming
                    }
                }
                var transform = clip.transform.copy(
                    x = evaluate(clip.positionXKeyframes, local, clip.transform.x),
                    y = evaluate(clip.positionYKeyframes, local, clip.transform.y),
                    scaleX = evaluate(clip.scaleKeyframes, local, clip.transform.scaleX),
                    scaleY = evaluate(clip.scaleKeyframes, local, clip.transform.scaleY),
                    rotationDegrees = evaluate(clip.rotationKeyframes, local, clip.transform.rotationDegrees),
                    opacity = opacity.coerceIn(0f, 1f)
                )
                if (trackIndex > 0 && clip.transform == Transform2D()) {
                    transform = transform.copy(x = 0.62f, y = -0.62f, scaleX = 0.34f, scaleY = 0.34f)
                }
                // Spatial transitions are evaluated from the same timeline frame used by preview
                // and export. During a slide, outgoing footage exits left and incoming footage
                // enters from right. Zoom transitions ease scale in/out without changing clip time.
                when (transition) {
                    TransitionKind.SLIDE -> {
                        val direction = if (previous != null && previous.transitionOut == TransitionKind.SLIDE &&
                            time < previous.timelineEndMs) 1f else -1f
                        val travel = if (direction > 0f) 1f - progress else progress
                        transform = transform.copy(x = (transform.x + direction * travel * 1.5f).coerceIn(-2f, 2f))
                    }
                    TransitionKind.ZOOM -> {
                        val incoming = previous != null && previous.transitionOut == TransitionKind.ZOOM &&
                            time < previous.timelineEndMs
                        val factor = if (incoming) 0.72f + 0.28f * progress else 1f - 0.28f * progress
                        transform = transform.copy(
                            scaleX = (transform.scaleX * factor).coerceIn(0.05f, 10f),
                            scaleY = (transform.scaleY * factor).coerceIn(0.05f, 10f)
                        )
                    }
                    TransitionKind.WIPE -> {
                        // Media3's overlay compositor does not expose a per-input clipping mask;
                        // use a directional reveal proxy in scale while keeping the alpha ramp
                        // deterministic. A true edge mask remains a future compositor enhancement.
                        val incoming = previous != null && previous.transitionOut == TransitionKind.WIPE &&
                            time < previous.timelineEndMs
                        val factor = if (incoming) progress.coerceAtLeast(0.02f) else (1f - progress).coerceAtLeast(0.02f)
                        transform = transform.copy(scaleX = (transform.scaleX * factor).coerceIn(0.05f, 10f))
                    }
                    else -> Unit
                }
                video += VideoLayerFrame(
                    trackIndex, clip,
                    if (clip.reverse) clip.sourceOutMs - sourceOffset else clip.sourceInMs + sourceOffset,
                    opacity.coerceIn(0f, 1f), transform, transition, progress
                )
            }
        }
        val audio = project.audioTracks.flatMapIndexed { trackIndex, track ->
            track.mapNotNull { clip ->
                if (clip.muted || time < clip.timelineStartMs || time >= clip.timelineEndMs) return@mapNotNull null
                val local = time - clip.timelineStartMs
                val source = clip.sourceInMs + local
                var gain = evaluate(clip.volumeKeyframes, local, clip.volume).coerceAtLeast(0f)
                if (clip.fadeInMs > 0L && local < clip.fadeInMs) {
                    gain *= (local.toFloat() / clip.fadeInMs).coerceIn(0f, 1f)
                }
                val remaining = clip.timelineEndMs - time
                if (clip.fadeOutMs > 0L && remaining < clip.fadeOutMs) {
                    gain *= (remaining.toFloat() / clip.fadeOutMs).coerceIn(0f, 1f)
                }
                AudioLayerFrame(trackIndex, clip, source, gain.coerceAtLeast(0f))
            }
        }
        val text = project.textLayers.mapNotNull { layer ->
            val local = time - layer.timelineStartMs
            if (local < 0L || local >= layer.durationMs) null
            else TextLayerFrame(layer, evaluate(layer.opacityKeyframes, local, layer.transform.opacity).coerceIn(0f, 1f))
        }
        val overlays = project.overlayLayers.mapNotNull { layer ->
            val local = time - layer.timelineStartMs
            if (local < 0L || local >= layer.durationMs) null
            else OverlayLayerFrame(layer, evaluate(layer.opacityKeyframes, local, layer.transform.opacity).coerceIn(0f, 1f))
        }
        return TimelineFrame(time, video.sortedBy { it.trackIndex }, audio, text, overlays)
    }


    /**
     * Builds bounded constant-gain slices for Media3 export. Media3's stock GainProcessor accepts
     * fades but not arbitrary keyframe curves, so short slices approximate the same envelope the
     * preview evaluates. The cap prevents very long voice/music tracks from creating unbounded
     * numbers of media items.
     */
    fun audioGainSegments(clip: AudioClip, maxSliceMs: Long = 250L, maxSegments: Int = 2_000): List<AudioGainSegment> {
        val length = clip.sourceLengthMs
        if (length <= 0L) return emptyList()
        if (clip.volumeKeyframes.isEmpty() && clip.fadeInMs <= 0L && clip.fadeOutMs <= 0L) {
            return listOf(AudioGainSegment(0L, clip.sourceInMs, clip.sourceOutMs, clip.volume.coerceIn(0f, 2f)))
        }
        val segmentLimit = maxSegments.coerceAtLeast(1)
        val slice = maxOf(maxSliceMs.coerceAtLeast(1L), (length + segmentLimit - 1L) / segmentLimit).coerceAtLeast(1L)
        val result = mutableListOf<AudioGainSegment>()
        var start = 0L
        while (start < length) {
            val end = min(length, start + slice)
            val midpoint = start + (end - start) / 2L
            var gain = evaluate(clip.volumeKeyframes, midpoint, clip.volume).coerceIn(0f, 2f)
            if (clip.fadeInMs > 0L && midpoint < clip.fadeInMs) {
                gain *= (midpoint.toFloat() / clip.fadeInMs).coerceIn(0f, 1f)
            }
            val remaining = length - midpoint
            if (clip.fadeOutMs > 0L && remaining < clip.fadeOutMs) {
                gain *= (remaining.toFloat() / clip.fadeOutMs).coerceIn(0f, 1f)
            }
            result += AudioGainSegment(start, clip.sourceInMs + start, clip.sourceInMs + end, gain.coerceIn(0f, 2f))
            start = end
        }
        return result
    }

    /** Linear interpolation between keyframes, holding the nearest endpoint outside the range. */
    fun evaluate(frames: List<Keyframe<Float>>, timeMs: Long, defaultValue: Float): Float {
        if (frames.isEmpty()) return defaultValue
        val ordered = frames.sortedBy { it.timeMs }
        val before = ordered.lastOrNull { it.timeMs <= timeMs }
        val after = ordered.firstOrNull { it.timeMs >= timeMs }
        if (before == null) return after!!.value
        if (after == null) return before.value
        if (before.timeMs == after.timeMs) return before.value
        val fraction = ((timeMs - before.timeMs).toFloat() / (after.timeMs - before.timeMs).toFloat())
            .coerceIn(0f, 1f)
        return before.value + (after.value - before.value) * fraction
    }
}
