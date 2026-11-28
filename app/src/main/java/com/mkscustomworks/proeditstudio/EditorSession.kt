package com.mkscustomworks.proeditstudio

/** Canonical project session: stable-ID selection and immutable transactional history. */
data class LayerSelection(val kind: TrackKind, val id: String)

class EditorSession(initialProject: EditorProject = EditorProject(), historyDepth: Int = 100) {
    private val history = ProjectHistory(initialProject, historyDepth)
    var project: EditorProject = initialProject
        private set
    var selection: LayerSelection? = null
        private set
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun select(kind: TrackKind, id: String?): LayerSelection? {
        if (id == null) { selection = null; return null }
        val exists = when (kind) {
            TrackKind.VIDEO -> project.videoTracks.flatten().any { it.id == id }
            TrackKind.AUDIO -> project.audioTracks.flatten().any { it.id == id }
            TrackKind.TEXT -> project.textLayers.any { it.id == id }
            TrackKind.OVERLAY -> project.overlayLayers.any { it.id == id }
        }
        selection = if (exists) LayerSelection(kind, id) else null
        return selection
    }

    fun commit(next: EditorProject): EditorProject {
        if (next == project) return project
        validate(next)
        project = history.commit(next)
        if (!selectionExists()) selection = null
        return project
    }
    fun transact(edit: (EditorProject) -> EditorProject): EditorProject = commit(edit(project))
    fun undo(): EditorProject { project = history.undo(); if (!selectionExists()) selection = null; return project }
    fun redo(): EditorProject { project = history.redo(); if (!selectionExists()) selection = null; return project }
    fun replace(snapshot: EditorProject) { validate(snapshot); history.reset(snapshot); project = snapshot; selection = null }

    private fun selectionExists(): Boolean {
        val selected = selection ?: return true
        return when (selected.kind) {
            TrackKind.VIDEO -> project.videoTracks.flatten().any { it.id == selected.id }
            TrackKind.AUDIO -> project.audioTracks.flatten().any { it.id == selected.id }
            TrackKind.TEXT -> project.textLayers.any { it.id == selected.id }
            TrackKind.OVERLAY -> project.overlayLayers.any { it.id == selected.id }
        }
    }

    private fun validate(value: EditorProject) {
        val ids = buildList {
            addAll(value.videoTracks.flatten().map { it.id }); addAll(value.audioTracks.flatten().map { it.id })
            addAll(value.textLayers.map { it.id }); addAll(value.overlayLayers.map { it.id }); addAll(value.markers.map { it.id })
        }
        require(ids.size == ids.toSet().size) { "Every timeline layer must have a unique stable ID" }
        value.videoTracks.flatten().forEach { require(it.sourceInMs >= 0L && it.sourceOutMs >= it.sourceInMs && it.sourceOutMs <= it.sourceDurationMs) { "Video source trim is outside its media duration" } }
        value.audioTracks.flatten().forEach { require(it.sourceInMs >= 0L && it.sourceOutMs >= it.sourceInMs && it.sourceOutMs <= it.sourceDurationMs) { "Audio source trim is outside its media duration" } }
    }
}
