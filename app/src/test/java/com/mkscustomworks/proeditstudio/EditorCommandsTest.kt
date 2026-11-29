package com.mkscustomworks.proeditstudio

import org.junit.Assert.*
import org.junit.Test

class EditorCommandsTest {
    @Test fun editsAreCanonicalAndUndoable() {
        val commands = EditorCommands()
        val clip = VideoClip(id = "video-a", sourceUri = "content://a", sourceDurationMs = 4_000L)
        commands.addVideo(clip)
        assertEquals(clip.id, commands.selection?.id)
        commands.setSpeed(clip.id, 2f)
        assertEquals(2_000L, commands.project.videoTracks.single().single().timelineLengthMs)
        commands.undo()
        assertEquals(4_000L, commands.project.videoTracks.single().single().timelineLengthMs)
        commands.redo()
        assertEquals(2_000L, commands.project.videoTracks.single().single().timelineLengthMs)
    }

    @Test fun splitSelectsNewRightHandClip() {
        val commands = EditorCommands()
        val clip = VideoClip(id = "video-a", sourceUri = "content://a", sourceDurationMs = 4_000L)
        commands.addVideo(clip)
        val result = commands.splitVideo(clip.id, 1_500L)
        assertEquals(2, result.videoTracks.single().size)
        assertNotEquals(clip.id, commands.selection?.id)
        assertEquals(1_500L, result.videoTracks.single().first { it.id == commands.selection?.id }.timelineStartMs)
    }

    @Test fun deletingSelectedAudioClearsSelection() {
        val commands = EditorCommands()
        val audio = AudioClip(id = "audio-a", sourceUri = "content://audio", sourceDurationMs = 5_000L)
        commands.addAudio(audio)
        commands.deleteAudio(audio.id)
        assertNull(commands.selection)
        assertTrue(commands.project.audioTracks.single().isEmpty())
    }

    @Test fun movingClipAcrossTracksKeepsItsIdentity() {
        val commands = EditorCommands()
        val clip = VideoClip(id = "video-a", sourceUri = "content://a", sourceDurationMs = 2_000L)
        commands.addVideo(clip)
        commands.moveVideoToTrack(clip.id, 1, 3_000L)
        assertTrue(commands.project.videoTracks[0].isEmpty())
        assertEquals(clip.id, commands.project.videoTracks[1].single().id)
    }
}

class TimelineViewportTest {
    @Test fun pixelAndTimeMappingRoundTrips() {
        val viewport = TimelineViewport(pixelsPerSecond = 100f, scrollOffsetMs = 2_000L)
        assertEquals(3_500L, viewport.timeAt(150f))
        assertEquals(150f, viewport.xAt(3_500L), 0.001f)
    }

    @Test fun zoomKeepsAnchorTimeStable() {
        val viewport = TimelineViewport(pixelsPerSecond = 100f, scrollOffsetMs = 1_000L)
        val before = viewport.timeAt(200f)
        val zoomed = viewport.zoom(2f, 200f)
        assertEquals(before, zoomed.timeAt(200f))
    }

    @Test fun snappingUsesPixelTolerance() {
        val viewport = TimelineViewport(pixelsPerSecond = 100f, snapTolerancePx = 10f)
        assertEquals(1_000L, viewport.snap(1_080L, listOf(1_000L)))
        assertEquals(1_200L, viewport.snap(1_200L, listOf(1_000L)))
    }

    @Test fun trimPreviewNeverCreatesZeroLengthClip() {
        val preview = TimelineTrimPreview(0L, 1_000L)
        assertEquals(999L, preview.moveStart(5_000L).sourceInMs)
        assertEquals(1L, preview.moveEnd(-5_000L, 2_000L).sourceOutMs)
    }
}
