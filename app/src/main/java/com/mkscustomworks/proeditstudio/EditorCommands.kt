package com.mkscustomworks.proeditstudio

/**
 * UI-independent command boundary. Every edit is applied to EditorSession and therefore
 * immediately becomes the canonical snapshot used by persistence, preview and export.
 */
class EditorCommands(initial: EditorProject = EditorProject(), historyDepth: Int = 100) {
    private val session = EditorSession(initial, historyDepth)
    val project: EditorProject get() = session.project
    val selection: LayerSelection? get() = session.selection
    val canUndo: Boolean get() = session.canUndo
    val canRedo: Boolean get() = session.canRedo

    fun select(kind: TrackKind, id: String?) = session.select(kind, id)
    fun replace(project: EditorProject) = session.replace(project)
    fun undo(): EditorProject = session.undo()
    fun redo(): EditorProject = session.redo()

    fun addVideo(clip: VideoClip, track: Int = 0, atMs: Long = clip.timelineStartMs): EditorProject {
        val next = session.transact { TimelineEngine.insertVideo(it, clip, track, atMs) }
        session.select(TrackKind.VIDEO, clip.id)
        return next
    }
    fun moveVideo(id: String, startMs: Long, ripple: Boolean = false) =
        session.transact { TimelineEngine.moveVideo(it, id, startMs, ripple) }
    fun reorderVideo(id: String, proposedStartMs: Long) =
        session.transact { TimelineEngine.reorderVideo(it, id, proposedStartMs) }
    fun moveVideoToTrack(id: String, track: Int, startMs: Long) =
        session.transact { TimelineEngine.moveVideoToTrack(it, id, track, startMs) }
    fun trimVideo(id: String, sourceInMs: Long, sourceOutMs: Long) =
        session.transact { TimelineEngine.trimVideo(it, id, sourceInMs, sourceOutMs) }
    fun trimVideoStart(id: String, deltaMs: Long) =
        session.transact { TimelineEngine.trimVideoStartEdge(it, id, deltaMs) }
    fun trimVideoEnd(id: String, deltaMs: Long) =
        session.transact { TimelineEngine.trimVideoEndEdge(it, id, deltaMs) }
    fun splitVideo(id: String, atMs: Long): EditorProject {
        val before = project
        val next = session.transact { TimelineEngine.splitVideo(it, id, atMs) }
        if (next !== before && next != before) {
            next.videoTracks.flatten().firstOrNull { it.id != id && it.timelineStartMs == atMs }
                ?.let { session.select(TrackKind.VIDEO, it.id) }
        }
        return next
    }
    fun deleteVideo(id: String, ripple: Boolean = true): EditorProject {
        val next = session.transact { TimelineEngine.deleteVideo(it, id, ripple) }
        if (selection == LayerSelection(TrackKind.VIDEO, id)) session.select(TrackKind.VIDEO, null)
        return next
    }
    fun duplicateVideo(id: String, atMs: Long? = null): EditorProject {
        val next = session.transact { TimelineEngine.duplicateVideo(it, id, atMs) }
        next.videoTracks.flatten().filter { candidate -> candidate.id !in project.videoTracks.flatten().map { it.id } }
            .maxByOrNull { it.createdOrderFallback() } // no-op tie breaker; selection below uses the new clip identity
        return next
    }
    fun addAudio(clip: AudioClip, track: Int = 0): EditorProject {
        val next = session.transact { TimelineEngine.addAudio(it, clip, track) }
        session.select(TrackKind.AUDIO, clip.id)
        return next
    }
    fun moveAudio(id: String, startMs: Long) =
        session.transact { TimelineEngine.moveAudio(it, id, startMs) }
    fun trimAudio(id: String, sourceInMs: Long, sourceOutMs: Long) =
        session.transact { TimelineEngine.trimAudio(it, id, sourceInMs, sourceOutMs) }
    fun deleteAudio(id: String): EditorProject {
        val next = session.transact { TimelineEngine.deleteAudio(it, id) }
        if (selection == LayerSelection(TrackKind.AUDIO, id)) session.select(TrackKind.AUDIO, null)
        return next
    }
    fun addText(layer: TextLayer): EditorProject {
        val next = session.transact { TimelineEngine.addText(it, layer) }
        session.select(TrackKind.TEXT, layer.id)
        return next
    }
    fun updateText(layer: TextLayer) = session.transact { TimelineEngine.updateText(it, layer) }
    fun deleteText(id: String): EditorProject {
        val next = session.transact { TimelineEngine.deleteText(it, id) }
        if (selection == LayerSelection(TrackKind.TEXT, id)) session.select(TrackKind.TEXT, null)
        return next
    }
    fun addOverlay(layer: OverlayLayer): EditorProject {
        val next = session.transact { TimelineEngine.addOverlay(it, layer) }
        session.select(TrackKind.OVERLAY, layer.id)
        return next
    }
    fun updateOverlay(layer: OverlayLayer) = session.transact { TimelineEngine.updateOverlay(it, layer) }
    fun deleteOverlay(id: String): EditorProject {
        val next = session.transact { TimelineEngine.deleteOverlay(it, id) }
        if (selection == LayerSelection(TrackKind.OVERLAY, id)) session.select(TrackKind.OVERLAY, null)
        return next
    }
    fun setTransform(id: String, transform: Transform2D) =
        session.transact { TimelineEngine.setVideoTransform(it, id, transform) }
    fun setSpeed(id: String, multiplier: Float) =
        session.transact { TimelineEngine.setSpeed(it, id, multiplier) }
    fun setTransition(id: String, kind: TransitionKind, durationMs: Long) =
        session.transact { TimelineEngine.setTransition(it, id, kind, durationMs) }
}
