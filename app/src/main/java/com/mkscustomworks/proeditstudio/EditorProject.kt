package com.mkscustomworks.proeditstudio

import java.util.UUID

/**
 * Serializable-in-memory editing model. Timeline positions and source trim values are milliseconds.
 * Media paths are local content URIs; no remote media source is required.
 */
enum class TrackKind { VIDEO, AUDIO, TEXT, OVERLAY }
enum class ProjectAspectRatio(val width: Int, val height: Int) {
    ORIGINAL(0, 0), LANDSCAPE_16_9(16, 9), PORTRAIT_9_16(9, 16),
    SQUARE_1_1(1, 1), PORTRAIT_4_5(4, 5), CLASSIC_4_3(4, 3)
}
enum class TransitionKind { NONE, FADE, DISSOLVE, WIPE, SLIDE, BLUR, ZOOM }
enum class FitMode { FIT, FILL, STRETCH }
enum class ExportResolution(val width: Int, val height: Int) {
    SOURCE(0, 0), HD_720(1280, 720), FULL_HD_1080(1920, 1080), UHD_4K(3840, 2160)
}
enum class ExportCodec { H264, H265 }
enum class AudioSourceKind { LOCAL_FILE, EXTRACTED_FROM_VIDEO, RECORDED_VOICEOVER }

data class Transform2D(
    val x: Float = 0f,
    val y: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotationDegrees: Float = 0f,
    val opacity: Float = 1f,
    val fitMode: FitMode = FitMode.FIT
) : java.io.Serializable

data class Keyframe<T>(val timeMs: Long, val value: T) : java.io.Serializable

data class SpeedPoint(val timeMs: Long, val multiplier: Float) : java.io.Serializable

data class ColorAdjustments(
    val exposure: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val fade: Float = 0f,
    val vignette: Float = 0f,
    val sharpen: Float = 0f
) : java.io.Serializable

data class VideoClip(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: String,
    val sourceDurationMs: Long,
    val sourceInMs: Long = 0L,
    val sourceOutMs: Long = sourceDurationMs,
    val timelineStartMs: Long = 0L,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val transform: Transform2D = Transform2D(),
    val color: ColorAdjustments = ColorAdjustments(),
    val speedPoints: List<SpeedPoint> = listOf(SpeedPoint(0L, 1f)),
    val opacityKeyframes: List<Keyframe<Float>> = emptyList(),
    val positionXKeyframes: List<Keyframe<Float>> = emptyList(),
    val positionYKeyframes: List<Keyframe<Float>> = emptyList(),
    val scaleKeyframes: List<Keyframe<Float>> = emptyList(),
    val rotationKeyframes: List<Keyframe<Float>> = emptyList(),
    val reverse: Boolean = false,
    val transitionOut: TransitionKind = TransitionKind.NONE,
    val transitionDurationMs: Long = 500L
) : java.io.Serializable {
    val sourceLengthMs: Long get() = (sourceOutMs - sourceInMs).coerceAtLeast(0L)

    /** Speed-point timeMs values are source-time offsets from this clip's sourceInMs. */
    private fun speedAtSourceOffset(offsetMs: Long): Float =
        speedPoints.filter { it.timeMs <= offsetMs }.maxByOrNull { it.timeMs }?.multiplier
            ?.coerceIn(0.1f, 8f)
            ?: speedPoints.minByOrNull { it.timeMs }?.multiplier?.coerceIn(0.1f, 8f)
            ?: 1f

    val timelineLengthMs: Long
        get() {
            if (sourceLengthMs <= 0L) return 0L
            val boundaries = speedPoints.map { it.timeMs }.filter { it > 0L && it < sourceLengthMs }.distinct().sorted()
            var sourceCursor = 0L
            var timelineDuration = 0.0
            for (boundary in boundaries + sourceLengthMs) {
                timelineDuration += (boundary - sourceCursor).coerceAtLeast(0L) / speedAtSourceOffset(sourceCursor).toDouble()
                sourceCursor = boundary
            }
            return timelineDuration.toLong().coerceAtLeast(1L)
        }

    /** Converts a clip-local source offset into timeline milliseconds using the same speed curve. */
    fun timelineOffsetForSourceOffset(sourceOffsetMs: Long): Long {
        val target = sourceOffsetMs.coerceIn(0L, sourceLengthMs)
        val boundaries = speedPoints.map { it.timeMs }.filter { it > 0L && it < sourceLengthMs }.distinct().sorted()
        var sourceCursor = 0L
        var timelineCursor = 0.0
        for (boundary in boundaries + sourceLengthMs) {
            if (target <= boundary) {
                val speed = speedAtSourceOffset(sourceCursor).toDouble()
                return (timelineCursor + (target - sourceCursor).coerceAtLeast(0L) / speed).toLong()
                    .coerceIn(0L, timelineLengthMs)
            }
            timelineCursor += (boundary - sourceCursor).coerceAtLeast(0L) / speedAtSourceOffset(sourceCursor).toDouble()
            sourceCursor = boundary
        }
        return timelineLengthMs
    }

    /** Converts a clip-local timeline offset into a clip-local source offset. */
    fun sourceOffsetForTimelineOffset(timelineOffsetMs: Long): Long {
        val target = timelineOffsetMs.coerceIn(0L, timelineLengthMs)
        val boundaries = speedPoints.map { it.timeMs }.filter { it > 0L && it < sourceLengthMs }.distinct().sorted()
        var sourceCursor = 0L
        var timelineCursor = 0.0
        for (boundary in boundaries + sourceLengthMs) {
            val speed = speedAtSourceOffset(sourceCursor).toDouble()
            val segmentTimeline = (boundary - sourceCursor).coerceAtLeast(0L) / speed
            if (target.toDouble() <= timelineCursor + segmentTimeline) {
                return (sourceCursor + ((target - timelineCursor).coerceAtLeast(0.0) * speed).toLong())
                    .coerceIn(sourceCursor, boundary)
            }
            timelineCursor += segmentTimeline
            sourceCursor = boundary
        }
        return sourceLengthMs
    }

    fun splitSpeedPoints(sourceOffsetMs: Long): Pair<List<SpeedPoint>, List<SpeedPoint>> {
        val split = sourceOffsetMs.coerceIn(0L, sourceLengthMs)
        val activeSpeed = speedAtSourceOffset(split)
        val left = (speedPoints.filter { it.timeMs < split } + SpeedPoint(split, activeSpeed))
            .distinctBy { it.timeMs }.sortedBy { it.timeMs }
        val right = (listOf(SpeedPoint(0L, activeSpeed)) + speedPoints.filter { it.timeMs > split }
            .map { SpeedPoint(it.timeMs - split, it.multiplier) })
            .distinctBy { it.timeMs }.sortedBy { it.timeMs }
        return left to right
    }

    val timelineEndMs: Long get() = timelineStartMs + timelineLengthMs
}

data class AudioClip(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: String,
    val sourceKind: AudioSourceKind = AudioSourceKind.LOCAL_FILE,
    val sourceDurationMs: Long,
    val sourceInMs: Long = 0L,
    val sourceOutMs: Long = sourceDurationMs,
    val timelineStartMs: Long = 0L,
    val volume: Float = 1f,
    val muted: Boolean = false,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L,
    val volumeKeyframes: List<Keyframe<Float>> = emptyList()
) : java.io.Serializable {
    val sourceLengthMs: Long get() = (sourceOutMs - sourceInMs).coerceAtLeast(0L)
    val timelineEndMs: Long get() = timelineStartMs + sourceLengthMs
}

data class TextLayer(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val timelineStartMs: Long,
    val durationMs: Long,
    val fontFamily: String = "sans-serif",
    val fontSizeSp: Float = 36f,
    val colorArgb: Int = -1,
    val backgroundArgb: Int? = null,
    val outlineArgb: Int? = null,
    val outlineWidth: Float = 0f,
    val shadowEnabled: Boolean = false,
    val alignment: String = "center",
    val transform: Transform2D = Transform2D(),
    val opacityKeyframes: List<Keyframe<Float>> = emptyList()
) : java.io.Serializable

data class OverlayLayer(
    val id: String = UUID.randomUUID().toString(),
    val sourceUri: String,
    val timelineStartMs: Long,
    val durationMs: Long,
    val transform: Transform2D = Transform2D(),
    val opacityKeyframes: List<Keyframe<Float>> = emptyList()
) : java.io.Serializable

data class TimelineMarker(val id: String = UUID.randomUUID().toString(), val positionMs: Long, val label: String = "Marker", val colorArgb: Int = -1) : java.io.Serializable

data class ExportSettings(
    val resolution: ExportResolution = ExportResolution.SOURCE,
    val frameRate: Int = 30,
    val bitrateMbps: Int = 12,
    val codec: ExportCodec = ExportCodec.H264,
    val includeAudio: Boolean = true
) : java.io.Serializable

data class EditorProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Untitled project",
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val modifiedAtEpochMs: Long = System.currentTimeMillis(),
    val aspectRatio: ProjectAspectRatio = ProjectAspectRatio.ORIGINAL,
    val videoTracks: List<List<VideoClip>> = listOf(emptyList()),
    val audioTracks: List<List<AudioClip>> = emptyList(),
    val textLayers: List<TextLayer> = emptyList(),
    val overlayLayers: List<OverlayLayer> = emptyList(),
    val markers: List<TimelineMarker> = emptyList(),
    val exportSettings: ExportSettings = ExportSettings(),
    val playheadMs: Long = 0L
) : java.io.Serializable {
    val durationMs: Long
        get() = maxOf(
            videoTracks.flatten().maxOfOrNull { it.timelineEndMs } ?: 0L,
            audioTracks.flatten().maxOfOrNull { it.timelineEndMs } ?: 0L,
            textLayers.maxOfOrNull { it.timelineStartMs + it.durationMs } ?: 0L,
            overlayLayers.maxOfOrNull { it.timelineStartMs + it.durationMs } ?: 0L
        )

    fun touch(): EditorProject = copy(modifiedAtEpochMs = System.currentTimeMillis())
}
