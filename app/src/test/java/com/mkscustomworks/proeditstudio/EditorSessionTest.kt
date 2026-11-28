package com.mkscustomworks.proeditstudio

import org.junit.Assert.*
import org.junit.Test

class EditorSessionTest {
    @Test fun selectionUsesStableIdsAcrossReordering() {
        val a = VideoClip(id = "a", sourceUri = "content://a", sourceDurationMs = 1_000L)
        val b = VideoClip(id = "b", sourceUri = "content://b", sourceDurationMs = 1_000L, timelineStartMs = 1_000L)
        val session = EditorSession(EditorProject(videoTracks = listOf(listOf(a, b))))
        assertEquals(LayerSelection(TrackKind.VIDEO, "b"), session.select(TrackKind.VIDEO, "b"))
        session.transact { TimelineEngine.reorderVideo(it, "b", 0L) }
        assertEquals(LayerSelection(TrackKind.VIDEO, "b"), session.selection)
        assertEquals("b", session.project.videoTracks.single().minBy { it.timelineStartMs }.id)
    }
    @Test fun deletedSelectionIsCleared() {
        val clip = VideoClip(id = "selected", sourceUri = "content://a", sourceDurationMs = 1_000L)
        val session = EditorSession(EditorProject(videoTracks = listOf(listOf(clip))))
        session.select(TrackKind.VIDEO, clip.id)
        session.transact { TimelineEngine.deleteVideo(it, clip.id) }
        assertNull(session.selection)
    }
    @Test fun undoRedoRestoreCanonicalProjectAndSelection() {
        val clip = VideoClip(id = "v1", sourceUri = "content://v1", sourceDurationMs = 2_000L)
        val session = EditorSession(EditorProject(videoTracks = listOf(listOf(clip))))
        session.select(TrackKind.VIDEO, clip.id)
        session.transact { TimelineEngine.setSpeed(it, clip.id, 2f) }
        assertEquals(1_000L, session.project.videoTracks.single().single().timelineLengthMs)
        session.undo()
        assertEquals(2_000L, session.project.videoTracks.single().single().timelineLengthMs)
        assertEquals(LayerSelection(TrackKind.VIDEO, clip.id), session.selection)
        session.redo()
        assertEquals(1_000L, session.project.videoTracks.single().single().timelineLengthMs)
    }
    @Test fun rejectsDuplicateLayerIdsAcrossTracks() {
        val video = VideoClip(id = "same", sourceUri = "content://a", sourceDurationMs = 1_000L)
        val audio = AudioClip(id = "same", sourceUri = "content://b", sourceDurationMs = 1_000L)
        try { EditorSession().replace(EditorProject(videoTracks = listOf(listOf(video)), audioTracks = listOf(listOf(audio)))); fail("Duplicate IDs must be rejected") }
        catch (_: IllegalArgumentException) { }
    }
}
