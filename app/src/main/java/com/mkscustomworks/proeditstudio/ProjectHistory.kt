package com.mkscustomworks.proeditstudio

/**
 * Bounded immutable-snapshot history. Each edit pushes a new project state; undo/redo
 * never mutates a previously stored snapshot.
 */
class ProjectHistory(
    initial: EditorProject,
    private val maxDepth: Int = 100
) {
    private val undoStack = ArrayDeque<EditorProject>().apply { addLast(initial) }
    private val redoStack = ArrayDeque<EditorProject>()

    val canUndo: Boolean get() = undoStack.size > 1
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val current: EditorProject get() = undoStack.last()

    fun commit(project: EditorProject): EditorProject {
        if (project == current) return current
        undoStack.addLast(project.touch())
        while (undoStack.size > maxDepth.coerceAtLeast(2)) undoStack.removeFirst()
        redoStack.clear()
        return current
    }

    fun undo(): EditorProject {
        if (canUndo) {
            redoStack.addLast(undoStack.removeLast())
        }
        return current
    }

    fun redo(): EditorProject {
        if (canRedo) undoStack.addLast(redoStack.removeLast())
        while (undoStack.size > maxDepth.coerceAtLeast(2)) undoStack.removeFirst()
        return current
    }

    fun reset(project: EditorProject) {
        undoStack.clear()
        undoStack.addLast(project)
        redoStack.clear()
    }
}

/**
 * Pure editing operations for the timeline. These return new project snapshots,
 * leaving persistence, UI state, and rendering to their respective layers.
 */
object TimelineEdits {
    fun addVideo(project: EditorProject, clip: VideoClip, trackIndex: Int = 0): EditorProject {
        val tracks = project.videoTracks.toMutableList()
        while (tracks.size <= trackIndex) tracks.add(emptyList())
        tracks[trackIndex] = tracks[trackIndex] + clip.copy(timelineStartMs = clip.timelineStartMs.coerceAtLeast(0L))
        return project.copy(videoTracks = tracks).touch()
    }

    fun trimVideo(
        project: EditorProject,
        clipId: String,
        sourceInMs: Long,
        sourceOutMs: Long
    ): EditorProject = project.copy(videoTracks = project.videoTracks.map { track ->
        track.map { clip ->
            if (clip.id != clipId) clip else {
                val start = sourceInMs.coerceIn(0L, clip.sourceDurationMs)
                val end = sourceOutMs.coerceIn(start, clip.sourceDurationMs)
                clip.copy(sourceInMs = start, sourceOutMs = end)
            }
        }
    }).touch()

    fun splitVideo(project: EditorProject, clipId: String, timelinePositionMs: Long): EditorProject {
        var splitPair: Pair<VideoClip, VideoClip>? = null
        val tracks = project.videoTracks.map { track ->
            track.flatMap { clip ->
                if (clip.id != clipId || timelinePositionMs <= clip.timelineStartMs ||
                    timelinePositionMs >= clip.timelineEndMs) return@flatMap listOf(clip)
                val offset = timelinePositionMs - clip.timelineStartMs
                val sourceSplit = (clip.sourceInMs + clip.sourceOffsetForTimelineOffset(offset)).coerceIn(clip.sourceInMs, clip.sourceOutMs)
                val (leftSpeed, rightSpeed) = clip.splitSpeedPoints(sourceSplit - clip.sourceInMs)
                val left = clip.copy(sourceOutMs = sourceSplit, speedPoints = leftSpeed, transitionOut = TransitionKind.NONE)
                val right = clip.copy(
                    id = java.util.UUID.randomUUID().toString(),
                    sourceInMs = sourceSplit,
                    speedPoints = rightSpeed,
                    timelineStartMs = timelinePositionMs,
                    transitionOut = clip.transitionOut
                )
                splitPair = left to right
                listOf(left, right)
            }
        }
        return if (splitPair == null) project else project.copy(videoTracks = tracks).touch()
    }

    fun removeVideo(project: EditorProject, clipId: String, ripple: Boolean = true): EditorProject {
        val target = project.videoTracks.flatten().firstOrNull { it.id == clipId } ?: return project
        val tracks = project.videoTracks.map { track ->
            track.filterNot { it.id == clipId }.map { clip ->
                if (ripple && clip.timelineStartMs >= target.timelineEndMs) {
                    clip.copy(timelineStartMs = (clip.timelineStartMs - target.timelineLengthMs).coerceAtLeast(0L))
                } else clip
            }
        }
        return project.copy(videoTracks = tracks).touch()
    }

    fun moveVideo(project: EditorProject, clipId: String, newStartMs: Long): EditorProject =
        project.copy(videoTracks = project.videoTracks.map { track ->
            track.map { clip ->
                if (clip.id == clipId) clip.copy(timelineStartMs = newStartMs.coerceAtLeast(0L)) else clip
            }
        }).touch()

    fun addAudio(project: EditorProject, clip: AudioClip, trackIndex: Int = 0): EditorProject {
        val tracks = project.audioTracks.toMutableList()
        while (tracks.size <= trackIndex) tracks.add(emptyList())
        tracks[trackIndex] = tracks[trackIndex] + clip
        return project.copy(audioTracks = tracks).touch()
    }

    fun removeAudio(project: EditorProject, clipId: String): EditorProject =
        project.copy(audioTracks = project.audioTracks.map { track -> track.filterNot { it.id == clipId } }).touch()
}
