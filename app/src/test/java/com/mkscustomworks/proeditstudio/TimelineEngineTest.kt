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


    @Test fun splitLayerDispatchesByStableIdForEveryLayerKind() {
        val video = VideoClip(sourceUri = "content://video/split", sourceDurationMs = 4_000L)
        val audio = AudioClip(sourceUri = "content://audio/split", sourceDurationMs = 4_000L)
        val text = TextLayer(text = "Title", timelineStartMs = 0L, durationMs = 4_000L)
        val overlay = OverlayLayer(sourceUri = "content://image/split", timelineStartMs = 0L, durationMs = 4_000L)
        val project = EditorProject(
            videoTracks = listOf(listOf(video)),
            audioTracks = listOf(listOf(audio)),
            textLayers = listOf(text),
            overlayLayers = listOf(overlay)
        )

        val splitVideo = TimelineEngine.splitLayer(project, TrackKind.VIDEO, video.id, 2_000L)
        val splitAudio = TimelineEngine.splitLayer(project, TrackKind.AUDIO, audio.id, 2_000L)
        val splitText = TimelineEngine.splitLayer(project, TrackKind.TEXT, text.id, 2_000L)
        val splitOverlay = TimelineEngine.splitLayer(project, TrackKind.OVERLAY, overlay.id, 2_000L)

        assertEquals(2, splitVideo.videoTracks.single().size)
        assertEquals(2, splitAudio.audioTracks.single().size)
        assertEquals(2, splitText.textLayers.size)
        assertEquals(2, splitOverlay.overlayLayers.size)
        assertEquals(4_000L, splitVideo.videoTracks.single().sumOf { it.sourceLengthMs })
        assertEquals(4_000L, splitAudio.audioTracks.single().sumOf { it.sourceLengthMs })
        assertEquals(4_000L, splitText.textLayers.sumOf { it.durationMs })
        assertEquals(4_000L, splitOverlay.overlayLayers.sumOf { it.durationMs })
    }

    @Test fun splitLayerLeavesProjectUnchangedWhenPlayheadIsOutsideSelectedLayer() {
        val audio = AudioClip(sourceUri = "content://audio/outside", sourceDurationMs = 4_000L)
        val project = EditorProject(audioTracks = listOf(listOf(audio)))
        val result = TimelineEngine.splitLayer(project, TrackKind.AUDIO, audio.id, 4_000L)
        assertEquals(project, result)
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


    @Test fun trimmingVideoShiftsSpeedCurveIntoNewSourceCoordinateSpace() {
        val clip = VideoClip(
            sourceUri = "content://video/trim-speed",
            sourceDurationMs = 10_000L,
            sourceInMs = 1_000L,
            sourceOutMs = 9_000L,
            speedPoints = listOf(SpeedPoint(0L, 1f), SpeedPoint(3_000L, 2f), SpeedPoint(6_000L, 0.5f))
        )
        val trimmed = TimelineEngine.trimVideo(EditorProject(videoTracks = listOf(listOf(clip))), clip.id, 4_000L, 8_000L)
            .videoTracks.single().single()
        assertEquals(listOf(0L, 3_000L), trimmed.speedPoints.map { it.timeMs })
        assertEquals(2f, trimmed.speedPoints.first().multiplier, 0.001f)
        assertEquals(0.5f, trimmed.speedPoints.last().multiplier, 0.001f)
        assertEquals(3_500L, trimmed.timelineLengthMs)
    }

    @Test fun reorderingVideoUpdatesTimelinePositionsAndKeepsTransitionOverlap() {
        val first = VideoClip(sourceUri = "content://video/reorder-a", sourceDurationMs = 1_000L,
            transitionOut = TransitionKind.DISSOLVE, transitionDurationMs = 200L)
        val second = VideoClip(sourceUri = "content://video/reorder-b", sourceDurationMs = 1_000L, timelineStartMs = 800L)
        val third = VideoClip(sourceUri = "content://video/reorder-c", sourceDurationMs = 1_000L, timelineStartMs = 1_800L)
        val base = EditorProject(videoTracks = listOf(listOf(first, second, third)))
        val reordered = TimelineEngine.reorderVideo(base, second.id, 0).videoTracks.single().sortedBy { it.timelineStartMs }
        assertEquals(second.id, reordered[0].id)
        assertEquals(first.id, reordered[1].id)
        assertEquals(third.id, reordered[2].id)
        assertEquals(0L, reordered[0].timelineStartMs)
        assertEquals(1_000L, reordered[1].timelineStartMs)
        assertEquals(1_800L, reordered[2].timelineStartMs)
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

    @Test fun speedCurveEvaluationChangesAtAuthoredSourceTime() {
        val clip = VideoClip(
            sourceUri = "content://video/live-ramp",
            sourceDurationMs = 10_000L,
            speedPoints = listOf(SpeedPoint(0L, 1f), SpeedPoint(5_000L, 2.5f))
        )
        assertEquals(1f, clip.speedAtSourceOffset(4_999L), 0.001f)
        assertEquals(2.5f, clip.speedAtSourceOffset(5_000L), 0.001f)
        assertEquals(2.5f, clip.speedAtSourceOffset(9_000L), 0.001f)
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
        assertEquals(5_000L, updated.timelineOffsetForSourceOffset(5_000L))
        assertEquals(6_250L, updated.timelineOffsetForSourceOffset(7_500L))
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

    @Test fun overlayOpacityKeyframesAreSortedAndInterpolated() {
        val layer = OverlayLayer(sourceUri = "content://image/keyed", timelineStartMs = 0L, durationMs = 2_000L)
        val project = TimelineEngine.addOverlay(EditorProject(), layer)
        val keyed = TimelineEngine.setOverlayOpacityKeyframe(project, layer.id, 1_000L, 0.25f)
        val updated = TimelineEngine.setOverlayOpacityKeyframe(keyed, layer.id, 0L, 1f)
        val frames = updated.overlayLayers.single().opacityKeyframes
        assertEquals(listOf(0L, 1_000L), frames.map { it.timeMs })
        assertEquals(0.625f, TimelineRenderPlanner.at(updated, 500L).overlays.single().opacity, 0.001f)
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



    @Test fun constantAudioGainUsesSingleExportSegment() {
        val audio = AudioClip(sourceUri = "content://audio/constant", sourceDurationMs = 120_000L, volume = 0.75f)
        val segments = TimelineRenderPlanner.audioGainSegments(audio)
        assertEquals(1, segments.size)
        assertEquals(0.75f, segments.single().gain, 0.001f)
        assertEquals(120_000L, segments.single().durationMs)
    }

    @Test fun audioGainSegmentsExportKeyframesAndFadesAsBoundedSlices() {
        val audio = AudioClip(
            sourceUri = "content://audio/envelope",
            sourceDurationMs = 2_000L,
            volume = 1f,
            fadeInMs = 500L,
            fadeOutMs = 500L,
            volumeKeyframes = listOf(Keyframe(0L, 0.5f), Keyframe(1_000L, 1f))
        )
        val segments = TimelineRenderPlanner.audioGainSegments(audio, maxSliceMs = 250L)
        assertEquals(8, segments.size)
        assertEquals(0L, segments.first().sourceInMs)
        assertEquals(2_000L, segments.last().sourceOutMs)
        assertEquals(0.140625f, segments.first().gain, 0.01f)
        assertEquals(0.515625f, segments[1].gain, 0.01f)
        assertEquals(0.25f, segments.last().gain, 0.01f)
        assertTrue(segments.all { it.durationMs in 1L..250L })
    }

    @Test fun audioGainSegmentsRespectMaximumSegmentCountForLongTracks() {
        val audio = AudioClip(sourceUri = "content://audio/long", sourceDurationMs = 600_000L)
        val segments = TimelineRenderPlanner.audioGainSegments(audio, maxSliceMs = 100L, maxSegments = 1_000)
        assertTrue(segments.size <= 1_000)
        assertEquals(600_000L, segments.sumOf { it.durationMs })
    }

    @Test fun audioVolumeKeyframesAreInterpolatedInTimelinePlanner() {
        val audio = AudioClip(
            sourceUri = "content://audio/automation",
            sourceDurationMs = 4_000L,
            volume = 1f,
            volumeKeyframes = listOf(Keyframe(0L, 0f), Keyframe(2_000L, 1f))
        )
        val project = TimelineEngine.addAudio(EditorProject(), audio)
        val midpoint = TimelineRenderPlanner.at(project, 1_000L).audio.single()
        assertEquals(0.5f, midpoint.gain, 0.001f)
        val end = TimelineRenderPlanner.at(project, 2_000L).audio.single()
        assertEquals(1f, end.gain, 0.001f)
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

    @Test fun transformKeyframesAreAuthoredAndInterpolatedForAllProperties() {
        val clip = VideoClip(sourceUri = "content://video/transform", sourceDurationMs = 4_000L)
        val base = TimelineEngine.appendVideo(EditorProject(), clip)
        val first = TimelineEngine.setVideoTransformKeyframe(base, clip.id, 0L,
            Transform2D(x = -0.5f, y = 0f, scaleX = 1f, scaleY = 1f, rotationDegrees = 0f, opacity = 0.2f))
        val second = TimelineEngine.setVideoTransformKeyframe(first, clip.id, 2_000L,
            Transform2D(x = 0.5f, y = 1f, scaleX = 2f, scaleY = 2f, rotationDegrees = 90f, opacity = 1f))
        val frame = TimelineRenderPlanner.at(second, 1_000L).video.single()
        assertEquals(0f, frame.transform.x, 0.001f)
        assertEquals(0.5f, frame.transform.y, 0.001f)
        assertEquals(1.5f, frame.transform.scaleX, 0.001f)
        assertEquals(45f, frame.transform.rotationDegrees, 0.001f)
        assertEquals(0.6f, frame.opacity, 0.001f)
    }

    @Test fun renderPlannerFindsIndependentlyTimedLayersAcrossTracks() {
        val baseVideo = VideoClip(sourceUri = "content://video/base", sourceDurationMs = 8_000L)
        val pip = VideoClip(sourceUri = "content://video/pip", sourceDurationMs = 3_000L, timelineStartMs = 2_000L)
        val audio = AudioClip(sourceUri = "content://audio/music", sourceDurationMs = 5_000L,
            timelineStartMs = 3_000L, fadeInMs = 1_000L)
        val title = TextLayer(text = "Title", timelineStartMs = 2_500L, durationMs = 1_500L)
        val logo = OverlayLayer(sourceUri = "content://image/logo", timelineStartMs = 3_000L, durationMs = 2_000L)
        val project = EditorProject(
            videoTracks = listOf(listOf(baseVideo), listOf(pip)),
            audioTracks = listOf(listOf(audio)), textLayers = listOf(title), overlayLayers = listOf(logo)
        )
        val frame = TimelineRenderPlanner.at(project, 3_500L)
        assertEquals(2, frame.video.size)
        assertEquals(1, frame.audio.size)
        assertEquals(1, frame.text.size)
        assertEquals(1, frame.overlays.size)
        assertEquals(0.5f, frame.audio.single().gain, 0.001f)
    }

    @Test fun renderPlannerInterpolatesVideoAndAudioKeyframes() {
        val video = VideoClip(sourceUri = "content://video/keyframed", sourceDurationMs = 4_000L,
            opacityKeyframes = listOf(Keyframe(0L, 0f), Keyframe(2_000L, 1f)))
        val audio = AudioClip(sourceUri = "content://audio/keyframed", sourceDurationMs = 4_000L,
            volumeKeyframes = listOf(Keyframe(0L, 0.2f), Keyframe(2_000L, 1f)))
        val project = EditorProject(videoTracks = listOf(listOf(video)), audioTracks = listOf(listOf(audio)))
        val frame = TimelineRenderPlanner.at(project, 1_000L)
        assertEquals(0.5f, frame.video.single().opacity, 0.001f)
        assertEquals(0.6f, frame.audio.single().gain, 0.001f)
    }

    @Test fun renderPlannerExcludesLayersOutsideTheirTimeWindow() {
        val title = TextLayer(text = "Short title", timelineStartMs = 2_000L, durationMs = 500L)
        val image = OverlayLayer(sourceUri = "content://image/short", timelineStartMs = 1_000L, durationMs = 500L)
        val project = EditorProject(textLayers = listOf(title), overlayLayers = listOf(image))
        val frame = TimelineRenderPlanner.at(project, 2_600L)
        assertTrue(frame.text.isEmpty())
        assertTrue(frame.overlays.isEmpty())
    }

    @Test fun slideTransitionMovesOutgoingAndIncomingLayersInOppositeDirections() {
        val first = VideoClip(sourceUri = "content://video/slide-a", sourceDurationMs = 5_000L)
        val second = VideoClip(sourceUri = "content://video/slide-b", sourceDurationMs = 5_000L, timelineStartMs = 5_000L)
        val base = EditorProject(videoTracks = listOf(listOf(first, second)))
        val transitioned = TimelineEngine.setTransition(base, first.id, TransitionKind.SLIDE, 500L)
        val frame = TimelineRenderPlanner.at(transitioned, 4_750L)
        val outgoing = frame.video.first { it.clip.id == first.id }
        val incoming = frame.video.first { it.clip.id == second.id }
        assertEquals(-0.75f, outgoing.transform.x, 0.001f)
        assertEquals(0.75f, incoming.transform.x, 0.001f)
    }

    @Test fun zoomTransitionScalesBothSidesOfTheOverlap() {
        val first = VideoClip(sourceUri = "content://video/zoom-a", sourceDurationMs = 5_000L)
        val second = VideoClip(sourceUri = "content://video/zoom-b", sourceDurationMs = 5_000L, timelineStartMs = 5_000L)
        val base = EditorProject(videoTracks = listOf(listOf(first, second)))
        val transitioned = TimelineEngine.setTransition(base, first.id, TransitionKind.ZOOM, 500L)
        val frame = TimelineRenderPlanner.at(transitioned, 4_750L)
        assertEquals(0.86f, frame.video.first { it.clip.id == first.id }.transform.scaleX, 0.001f)
        assertEquals(0.86f, frame.video.first { it.clip.id == second.id }.transform.scaleX, 0.001f)
    }

    // The current compositor approximates wipe with a horizontal scale reveal; this is not a true edge mask.
    @Test fun wipeTransitionUsesDirectionalScaleRevealProxy() {
        val first = VideoClip(sourceUri = "content://video/wipe-a", sourceDurationMs = 5_000L)
        val second = VideoClip(sourceUri = "content://video/wipe-b", sourceDurationMs = 5_000L, timelineStartMs = 5_000L)
        val base = EditorProject(videoTracks = listOf(listOf(first, second)))
        val transitioned = TimelineEngine.setTransition(base, first.id, TransitionKind.WIPE, 500L)
        val frame = TimelineRenderPlanner.at(transitioned, 4_750L)
        assertEquals(0.5f, frame.video.first { it.clip.id == first.id }.transform.scaleX, 0.001f)
        assertEquals(0.5f, frame.video.first { it.clip.id == second.id }.transform.scaleX, 0.001f)
    }

    @Test fun dissolveTransitionCreatesAndRemovesRealOverlap() {
        val first = VideoClip(sourceUri = "content://video/first", sourceDurationMs = 5_000L)
        val second = VideoClip(sourceUri = "content://video/second", sourceDurationMs = 4_000L, timelineStartMs = 5_000L)
        val base = EditorProject(videoTracks = listOf(listOf(first, second)))
        val transitioned = TimelineEngine.setTransition(base, first.id, TransitionKind.DISSOLVE, 1_000L)
        assertEquals(4_000L, transitioned.videoTracks.single().first { it.id == second.id }.timelineStartMs)
        val frame = TimelineRenderPlanner.at(transitioned, 4_500L)
        assertEquals(2, frame.video.size)
        assertEquals(0.5f, frame.video.first { it.clip.id == first.id }.opacity, 0.001f)
        assertEquals(0.5f, frame.video.first { it.clip.id == second.id }.opacity, 0.001f)
        val restored = TimelineEngine.setTransition(transitioned, first.id, TransitionKind.NONE, 0L)
        assertEquals(5_000L, restored.videoTracks.single().first { it.id == second.id }.timelineStartMs)
    }

    @Test fun textAndOverlayLanesMoveAndTrimThroughCanonicalEngine() {
        val text = TextLayer(text = "Title", timelineStartMs = 1_000L, durationMs = 2_000L)
        val overlay = OverlayLayer(sourceUri = "content://image/layer", timelineStartMs = 2_000L, durationMs = 3_000L)
        val base = EditorProject(textLayers = listOf(text), overlayLayers = listOf(overlay))
        val moved = TimelineEngine.moveText(base, text.id, 4_000L)
        val trimmedText = TimelineEngine.trimText(moved, text.id, 4_500L, 1_200L)
        assertEquals(4_500L, trimmedText.textLayers.single().timelineStartMs)
        assertEquals(1_200L, trimmedText.textLayers.single().durationMs)
        val movedOverlay = TimelineEngine.moveOverlay(trimmedText, overlay.id, 5_000L)
        val trimmedOverlay = TimelineEngine.trimOverlay(movedOverlay, overlay.id, 5_500L, 900L)
        assertEquals(5_500L, trimmedOverlay.overlayLayers.single().timelineStartMs)
        assertEquals(900L, trimmedOverlay.overlayLayers.single().durationMs)
        assertEquals(1, base.textLayers.size)
        assertEquals(1, base.overlayLayers.size)
    }

    @Test fun splitTextAndOverlayCreateIndependentTimelineSegments() {
        val title = TextLayer(text = "Title", timelineStartMs = 1_000L, durationMs = 2_000L)
        val image = OverlayLayer(sourceUri = "content://image/split", timelineStartMs = 2_000L, durationMs = 2_000L)
        val project = EditorProject(textLayers = listOf(title), overlayLayers = listOf(image))
        val splitText = TimelineEngine.splitText(project, title.id, 2_000L)
        assertEquals(listOf(1_000L, 2_000L), splitText.textLayers.sortedBy { it.timelineStartMs }.map { it.timelineStartMs })
        assertEquals(listOf(1_000L, 1_000L), splitText.textLayers.map { it.durationMs })
        val splitOverlay = TimelineEngine.splitOverlay(project, image.id, 3_000L)
        assertEquals(listOf(2_000L, 3_000L), splitOverlay.overlayLayers.sortedBy { it.timelineStartMs }.map { it.timelineStartMs })
        assertEquals(listOf(1_000L, 1_000L), splitOverlay.overlayLayers.map { it.durationMs })
    }
    @Test fun snappingUsesNearbyEdgesAndIgnoresTheMovingClip() {
        val moving = VideoClip(id = "moving", sourceUri = "content://video/moving", sourceDurationMs = 2_000L, timelineStartMs = 1_000L)
        val target = VideoClip(id = "target", sourceUri = "content://video/target", sourceDurationMs = 3_000L, timelineStartMs = 4_000L)
        val title = TextLayer(text = "Title", timelineStartMs = 8_000L, durationMs = 1_000L)
        val project = EditorProject(videoTracks = listOf(listOf(moving, target)), textLayers = listOf(title))

        assertEquals(4_000L, TimelineEngine.snapPosition(project, 3_920L, 120L, moving.id))
        assertEquals(6_000L, TimelineEngine.snapPosition(project, 6_000L, 80L, moving.id))
        assertEquals(8_000L, TimelineEngine.snapPosition(project, 7_920L, 120L, moving.id))
    }

    @Test fun timelineEdgeTrimsWorkForVideoAudioTextAndOverlay() {
        val video = VideoClip(sourceUri = "content://video/edge", sourceDurationMs = 10_000L, timelineStartMs = 1_000L)
        val audio = AudioClip(sourceUri = "content://audio/edge", sourceDurationMs = 8_000L, timelineStartMs = 2_000L)
        val title = TextLayer(text = "Title", timelineStartMs = 3_000L, durationMs = 2_000L)
        val image = OverlayLayer(sourceUri = "content://image/edge", timelineStartMs = 4_000L, durationMs = 3_000L)
        val base = EditorProject(videoTracks = listOf(listOf(video)), audioTracks = listOf(listOf(audio)),
            textLayers = listOf(title), overlayLayers = listOf(image))

        val videoStart = TimelineEngine.trimVideoStartEdge(base, video.id, 500L).videoTracks.single().single()
        assertEquals(1_500L, videoStart.timelineStartMs)
        assertEquals(500L, videoStart.sourceInMs)
        val videoEnd = TimelineEngine.trimVideoEndEdge(base, video.id, -500L).videoTracks.single().single()
        assertEquals(9_500L, videoEnd.sourceOutMs)

        val audioStart = TimelineEngine.trimAudioStartEdge(base, audio.id, 500L).audioTracks.single().single()
        assertEquals(2_500L, audioStart.timelineStartMs)
        assertEquals(500L, audioStart.sourceInMs)
        val audioEnd = TimelineEngine.trimAudioEndEdge(base, audio.id, -500L).audioTracks.single().single()
        assertEquals(7_500L, audioEnd.sourceOutMs)

        val textStart = TimelineEngine.trimTextStartEdge(base, title.id, 500L).textLayers.single()
        assertEquals(3_500L, textStart.timelineStartMs)
        assertEquals(1_500L, textStart.durationMs)
        val textEnd = TimelineEngine.trimTextEndEdge(base, title.id, -500L).textLayers.single()
        assertEquals(1_500L, textEnd.durationMs)

        val overlayStart = TimelineEngine.trimOverlayStartEdge(base, image.id, 500L).overlayLayers.single()
        assertEquals(4_500L, overlayStart.timelineStartMs)
        assertEquals(2_500L, overlayStart.durationMs)
        val overlayEnd = TimelineEngine.trimOverlayEndEdge(base, image.id, -500L).overlayLayers.single()
        assertEquals(2_500L, overlayEnd.durationMs)
    }

}