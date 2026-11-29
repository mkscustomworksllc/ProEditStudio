package com.mkscustomworks.proeditstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelinePlaybackMapperTest {
    @Test fun mapsContiguousTimelinePositionToCorrectPlaylistItemAndSourceTime() {
        val first = VideoClip(id = "first", sourceUri = "content://first", sourceDurationMs = 4_000L)
        val second = VideoClip(id = "second", sourceUri = "content://second", sourceDurationMs = 3_000L, timelineStartMs = 4_000L)
        val project = EditorProject(videoTracks = listOf(listOf(first, second)))
        val target = TimelinePlaybackMapper.locate(project, 5_250L)
        assertEquals("second", target.clip?.id)
        assertEquals(1, target.clipIndex)
        assertEquals(1_250L, target.sourceOffsetMs)
        assertFalse(target.isGap)
    }

    @Test fun mapsSpeedAdjustedTimelineTimeBackToSourcePosition() {
        val clip = VideoClip(
            id = "fast", sourceUri = "content://fast", sourceDurationMs = 8_000L,
            speedPoints = listOf(SpeedPoint(0L, 2f))
        )
        val target = TimelinePlaybackMapper.locate(EditorProject(videoTracks = listOf(listOf(clip))), 1_500L)
        assertEquals(3_000L, target.sourceOffsetMs)
    }

    @Test fun identifiesTimelineGapAndNextClipInsteadOfSelectingWrongClip() {
        val first = VideoClip(id = "first", sourceUri = "content://first", sourceDurationMs = 2_000L)
        val second = VideoClip(id = "second", sourceUri = "content://second", sourceDurationMs = 2_000L, timelineStartMs = 5_000L)
        val target = TimelinePlaybackMapper.locate(EditorProject(videoTracks = listOf(listOf(first, second))), 3_500L)
        assertNull(target.clip)
        assertTrue(target.isGap)
        assertEquals("second", target.nextClip?.id)
        assertEquals(1, target.nextClipIndex)
        assertEquals(1_500L, target.timelineOffsetMs)
    }

    @Test fun resolvesExactClipBoundaryToFollowingClip() {
        val first = VideoClip(id = "first", sourceUri = "content://first", sourceDurationMs = 2_000L)
        val second = VideoClip(id = "second", sourceUri = "content://second", sourceDurationMs = 2_000L, timelineStartMs = 2_000L)
        val target = TimelinePlaybackMapper.locate(EditorProject(videoTracks = listOf(listOf(first, second))), 2_000L)
        assertEquals("second", target.clip?.id)
        assertEquals(1, target.clipIndex)
        assertEquals(0L, target.sourceOffsetMs)
    }

    @Test fun identifiesEndOfPrimaryVideoWhenOtherLayersExtendProject() {
        val clip = VideoClip(id = "last", sourceUri = "content://last", sourceDurationMs = 2_000L)
        val project = EditorProject(
            videoTracks = listOf(listOf(clip)),
            textLayers = listOf(TextLayer(text = "End card", timelineStartMs = 2_000L, durationMs = 1_000L))
        )
        val target = TimelinePlaybackMapper.locate(project, 2_500L)
        assertNull(target.clip)
        assertTrue(target.isAtEnd)
        assertEquals(2_500L, target.timelinePositionMs)
    }
}
