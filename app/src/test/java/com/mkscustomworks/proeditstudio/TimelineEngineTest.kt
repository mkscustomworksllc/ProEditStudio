package com.mkscustomworks.proeditstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineEngineTest {
    private fun projectWithTwoClips(): EditorProject {
        val first = VideoClip(sourceUri = "content://video/one", sourceDurationMs = 10_000L)
        val second = VideoClip(
            sourceUri = "content://video/two",
            sourceDurationMs = 5_000L,
            timelineStartMs = 10_000L
        )
        return EditorProject(videoTracks = listOf(listOf(first, second)))
    }

    @Test fun splitCreatesTwoSourceContiguousClips() {
        val project = projectWithTwoClips()
        val first = project.videoTracks.first().first()
        val split = TimelineEngine.splitVideo(project, first.id, 4_000L)
        val clips = split.videoTracks.first()
        assertEquals(3, clips.size)
        assertEquals(4_000L, clips[0].sourceOutMs)
        assertEquals(4_000L, clips[1].sourceInMs)
        assertEquals(10_000L, clips[1].sourceOutMs)
        assertEquals(4_000L, clips[1].timelineStartMs)
    }

    @Test fun rippleDeleteClosesGapWithoutChangingFollowingClipLength() {
        val project = projectWithTwoClips()
        val first = project.videoTracks.first().first()
        val result = TimelineEngine.deleteVideo(project, first.id, ripple = true)
        val remaining = result.videoTracks.first().single()
        assertEquals(0L, remaining.timelineStartMs)
        assertEquals(5_000L, remaining.sourceLengthMs)
    }

    @Test fun insertVideoPushesFollowingClipsForward() {
        val project = projectWithTwoClips()
        val inserted = VideoClip(sourceUri = "content://video/insert", sourceDurationMs = 2_000L)
        val result = TimelineEngine.insertVideo(project, inserted, atMs = 0L)
        val clips = result.videoTracks.first().sortedBy { it.timelineStartMs }
        assertEquals(0L, clips[0].timelineStartMs)
        assertEquals(2_000L, clips[1].timelineStartMs)
        assertEquals(12_000L, clips[2].timelineStartMs)
    }

    @Test fun audioMixControlsAreClampedAndPersisted() {
        val audio = AudioClip(sourceUri = "content://audio/music", sourceDurationMs = 8_000L)
        val withAudio = TimelineEngine.addAudio(EditorProject(), audio)
        val mixed = TimelineEngine.setAudioMix(
            withAudio, audio.id, volume = 3f, muted = true, fadeInMs = 1_000L, fadeOutMs = 2_000L
        )
        val result = mixed.audioTracks.single().single()
        assertEquals(2f, result.volume, 0.001f)
        assertTrue(result.muted)
        assertEquals(1_000L, result.fadeInMs)
        assertEquals(2_000L, result.fadeOutMs)
    }

    @Test fun clipSpeedIsClampedAndChangesTimelineDuration() {
        val project = projectWithTwoClips()
        val first = project.videoTracks.first().first()
        val changed = TimelineEngine.setSpeed(project, first.id, 12f)
        val result = changed.videoTracks.first().first()
        assertEquals(8f, result.speedPoints.single().multiplier, 0.001f)
        assertEquals(10_000L, result.sourceLengthMs)
        assertEquals(1_250L, result.timelineLengthMs)
    }

    @Test fun speedChangesTimelineDurationAndSplitMapsBackToSourceTime() {
        val original = projectWithTwoClips()
        val first = original.videoTracks.first().first()
        val sped = TimelineEngine.setSpeed(original, first.id, 2f)
        assertEquals(5_000L, sped.videoTracks.first().first().timelineLengthMs)
        val split = TimelineEngine.splitVideo(sped, first.id, 2_500L)
        val clips = split.videoTracks.first()
        assertEquals(5_000L, clips[0].sourceOutMs)
        assertEquals(5_000L, clips[1].sourceInMs)
        assertEquals(2_500L, clips[1].timelineStartMs)
        assertEquals(2_500L, clips[1].timelineLengthMs)
    }

    @Test fun speedCurveIntegratesTimelineAndMapsTimelineOffsetsToSource() {
        val clip = VideoClip(
            sourceUri = "content://video/curve",
            sourceDurationMs = 10_000L,
            speedPoints = listOf(SpeedPoint(0L, 2f), SpeedPoint(5_000L, 1f))
        )
        assertEquals(7_500L, clip.timelineLengthMs)
        assertEquals(5_000L, clip.sourceOffsetForTimelineOffset(2_500L))
        assertEquals(7_500L, clip.sourceOffsetForTimelineOffset(5_000L))
    }

    @Test fun projectHistoryUndoesAndRedoesTimelineEdits() {
        val initial = EditorProject()
        val history = ProjectHistory(initial)
        history.commit(TimelineEngine.addAudio(initial, AudioClip(
            sourceUri = "content://audio/one", sourceDurationMs = 3_000L
        )))
        assertTrue(history.canUndo)
        history.undo()
        assertTrue(history.current.audioTracks.isEmpty())
        assertFalse(history.canUndo)
        history.redo()
        assertEquals(1, history.current.audioTracks.size)
    }

    @Test fun speedRampChangesTimelineDurationAndSourceMapping() {
        val clip = VideoClip(sourceUri = "content://video/ramp", sourceDurationMs = 10_000L)
        val project = TimelineEngine.appendVideo(EditorProject(), clip)
        val ramped = TimelineEngine.setSpeedPoint(project, clip.id, 5_000L, 2f)
        val updated = ramped.videoTracks.flatten().single()
        assertEquals(7_500L, updated.timelineLengthMs)
        assertEquals(5_000L, updated.sourceOffsetForTimelineOffset(5_000L))
    }

    @Test fun snapFindsNearbyClipEdgesAndLeavesDistantPositionsAlone() {
        val clip = VideoClip(sourceUri = "content://video/snap", sourceDurationMs = 10_000L)
        val project = TimelineEngine.appendVideo(EditorProject(), clip)
        assertEquals(10_000L, TimelineEngine.snapPosition(project, 10_080L, 120L))
        assertEquals(11_000L, TimelineEngine.snapPosition(project, 11_000L, 120L))
        assertEquals(0L, TimelineEngine.snapPosition(project, -20L, 120L))
    }

    @Test fun keyframesAreSortedAndReplaceAtSameTimestamp() {
        val clip = VideoClip(sourceUri = "content://video/keyframe", sourceDurationMs = 10_000L)
        val project = TimelineEngine.appendVideo(EditorProject(), clip)
        val first = TimelineEngine.setVideoOpacityKeyframe(project, clip.id, 500L, 0.5f)
        val second = TimelineEngine.setVideoOpacityKeyframe(first, clip.id, 500L, 0.25f)
        val frames = second.videoTracks.flatten().single().opacityKeyframes
        assertEquals(1, frames.size)
        assertEquals(0.25f, frames.single().value)
    }

    @Test fun overlayTimingCanMoveWithoutChangingMediaSource() {
        val layer = OverlayLayer(sourceUri = "content://image/one", timelineStartMs = 0L, durationMs = 2_000L)
        val project = TimelineEngine.addOverlay(EditorProject(), layer)
        val moved = TimelineEngine.moveOverlay(project, layer.id, 4_000L, 3_000L)
        val updated = moved.overlayLayers.single()
        assertEquals("content://image/one", updated.sourceUri)
        assertEquals(4_000L, updated.timelineStartMs)
        assertEquals(3_000L, updated.durationMs)
    }

    @Test fun rippleDeleteShiftsAudioTextOverlayAndMarkersTogether() {
        val video = VideoClip(sourceUri = "content://video/main", sourceDurationMs = 4_000L)
        val after = VideoClip(sourceUri = "content://video/after", sourceDurationMs = 2_000L, timelineStartMs = 4_000L)
        val audio = AudioClip(sourceUri = "content://audio/music", sourceDurationMs = 3_000L, timelineStartMs = 5_000L)
        val text = TextLayer(text = "Title", timelineStartMs = 5_000L, durationMs = 1_000L)
        val overlay = OverlayLayer(sourceUri = "content://image/logo", timelineStartMs = 6_000L, durationMs = 1_000L)
        val base = EditorProject(videoTracks = listOf(listOf(video, after)), audioTracks = listOf(listOf(audio)), textLayers = listOf(text), overlayLayers = listOf(overlay))
        val marked = TimelineEngine.addMarker(base, 5_500L, "Beat")
        val result = TimelineEngine.deleteVideo(marked, video.id, ripple = true)
        assertEquals(0L, result.videoTracks.first().single().timelineStartMs)
        assertEquals(1_000L, result.audioTracks.first().single().timelineStartMs)
        assertEquals(1_000L, result.textLayers.single().timelineStartMs)
        assertEquals(2_000L, result.overlayLayers.single().timelineStartMs)
        assertEquals(1_500L, result.markers.single().positionMs)
    }

    @Test fun audioSplitAndDuplicatePreserveSourceContinuity() {
        val audio = AudioClip(sourceUri = "content://audio/music", sourceDurationMs = 8_000L, timelineStartMs = 1_000L)
        val base = TimelineEngine.addAudio(EditorProject(), audio)
        val split = TimelineEngine.splitAudio(base, audio.id, 4_000L)
        val pair = split.audioTracks.single().sortedBy { it.timelineStartMs }
        assertEquals(3_000L, pair[0].sourceOutMs)
        assertEquals(3_000L, pair[1].sourceInMs)
        assertEquals(4_000L, pair[1].timelineStartMs)
        val duplicate = TimelineEngine.duplicateAudio(split, pair[0].id, 8_000L)
        assertEquals(3, duplicate.audioTracks.single().size)
    }

    @Test fun videoCanMoveBetweenIndependentTracks() {
        val clip = VideoClip(sourceUri = "content://video/pip", sourceDurationMs = 2_000L)
        val base = TimelineEngine.appendVideo(EditorProject(), clip)
        val moved = TimelineEngine.moveVideoToTrack(base, clip.id, 1, 5_000L)
        assertTrue(moved.videoTracks[0].isEmpty())
        assertEquals(5_000L, moved.videoTracks[1].single().timelineStartMs)
    }

    @Test fun markersAreSortedAndCanBeMovedOrDeleted() {
        val clip = VideoClip(sourceUri = "content://video/marker", sourceDurationMs = 1_000L)
        val base = TimelineEngine.appendVideo(EditorProject(), clip)
        val first = TimelineEngine.addMarker(base, 500L, "A")
        val second = TimelineEngine.addMarker(first, 100L, "B")
        assertEquals(100L, second.markers.first().positionMs)
        val moved = TimelineEngine.moveMarker(second, first.markers.single().id, 250L)
        assertEquals(250L, moved.markers.last().positionMs)
        val deleted = TimelineEngine.deleteMarker(moved, first.markers.single().id)
        assertEquals(1, deleted.markers.size)
        assertEquals("B", deleted.markers.single().label)
    }

    @Test fun reverseFlagIsStoredOnTargetClipOnly() {
        val clip = VideoClip(sourceUri = "content://video/reverse", sourceDurationMs = 10_000L)
        val project = TimelineEngine.appendVideo(EditorProject(), clip)
        val reversed = TimelineEngine.setReverse(project, clip.id, true)
        assertTrue(reversed.videoTracks.flatten().single().reverse)
        assertFalse(project.videoTracks.flatten().single().reverse)
    }
}
