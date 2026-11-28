package com.mkscustomworks.proeditstudio

import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * Transactional editing operations for the local timeline.
 *
 * All positions are timeline milliseconds; sourceIn/sourceOut remain source-media milliseconds.
 * Every operation returns a new immutable project snapshot so it can be committed to ProjectHistory.
 * Rendering and UI must consume the same EditorProject instance.
 */
object TimelineEngine {
    private fun EditorProject.changed(
        videoTracks: List<List<VideoClip>> = this.videoTracks,
        audioTracks: List<List<AudioClip>> = this.audioTracks,
        textLayers: List<TextLayer> = this.textLayers,
        overlayLayers: List<OverlayLayer> = this.overlayLayers,
        playheadMs: Long = this.playheadMs,
        markers: List<TimelineMarker> = this.markers
    ) = copy(
        videoTracks = videoTracks,
        audioTracks = audioTracks,
        textLayers = textLayers,
        overlayLayers = overlayLayers,
        playheadMs = playheadMs.coerceAtLeast(0L),
        markers = markers.sortedBy { it.positionMs }
    ).touch()

    fun insertVideo(project: EditorProject, clip: VideoClip, track: Int = 0, atMs: Long = clip.timelineStartMs): EditorProject {
        require(track >= 0)
        val tracks = project.videoTracks.toMutableList()
        while (tracks.size <= track) tracks.add(emptyList())
        val start = atMs.coerceAtLeast(0L)
        val shifted = tracks[track].map { existing ->
            if (existing.timelineStartMs >= start) existing.copy(timelineStartMs = existing.timelineStartMs + clip.timelineLengthMs)
            else existing
        }
        tracks[track] = (shifted + clip.copy(timelineStartMs = start)).sortedBy { it.timelineStartMs }
        return project.changed(videoTracks = tracks)
    }

    fun appendVideo(project: EditorProject, clip: VideoClip, track: Int = 0): EditorProject {
        val end = project.videoTracks.getOrNull(track)?.maxOfOrNull { it.timelineEndMs } ?: 0L
        return insertVideo(project, clip, track, end)
    }

    fun moveVideo(project: EditorProject, clipId: String, newStartMs: Long, ripple: Boolean = false): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track ->
            val moving = track.firstOrNull { it.id == clipId } ?: return@map track
            found = true
            val start = newStartMs.coerceAtLeast(0L)
            val delta = start - moving.timelineStartMs
            track.map { clip ->
                when {
                    clip.id == clipId -> clip.copy(timelineStartMs = start)
                    ripple && delta > 0 && clip.timelineStartMs >= moving.timelineEndMs ->
                        clip.copy(timelineStartMs = clip.timelineStartMs + delta)
                    ripple && delta < 0 && clip.timelineStartMs >= start + moving.timelineLengthMs ->
                        clip.copy(timelineStartMs = (clip.timelineStartMs + delta).coerceAtLeast(0L))
                    else -> clip
                }
            }.sortedBy { it.timelineStartMs }
        }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    /**
     * Reorders a primary-track clip by drop position. Main-track clips form a continuous
     * sequence, so inserting a clip pushes the intervening clips rather than leaving overlaps.
     * Secondary video tracks remain freely positioned and use moveVideo/moveVideoToTrack.
     */
    fun reorderVideo(project: EditorProject, clipId: String, proposedStartMs: Long): EditorProject {
        val tracks = project.videoTracks.toMutableList()
        val trackIndex = tracks.indexOfFirst { track -> track.any { it.id == clipId } }
        if (trackIndex < 0) return project
        val ordered = tracks[trackIndex].sortedBy { it.timelineStartMs }
        val moving = ordered.firstOrNull { it.id == clipId } ?: return project
        val remaining = ordered.filterNot { it.id == clipId }
        val dropCenter = proposedStartMs.coerceAtLeast(0L) + moving.timelineLengthMs / 2L
        val insertionIndex = remaining.indexOfFirst { other ->
            dropCenter <= other.timelineStartMs + other.timelineLengthMs / 2L
        }.let { if (it < 0) remaining.size else it }
        val reordered = remaining.toMutableList().apply { add(insertionIndex, moving) }
        var cursor = ordered.minOfOrNull { it.timelineStartMs } ?: 0L
        tracks[trackIndex] = reordered.map { clip ->
            clip.copy(timelineStartMs = cursor).also { cursor += clip.timelineLengthMs }
        }
        return project.changed(videoTracks = tracks)
    }

    fun trimVideo(project: EditorProject, clipId: String, sourceInMs: Long, sourceOutMs: Long): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                val start = sourceInMs.coerceIn(0L, clip.sourceDurationMs)
                val end = sourceOutMs.coerceIn(start, clip.sourceDurationMs)
                val oldOffset = (start - clip.sourceInMs).coerceIn(0L, clip.sourceLengthMs)
                val newLength = (end - start).coerceAtLeast(0L)
                val activeSpeed = clip.speedAtSourceOffset(oldOffset)
                val shiftedSpeedPoints = (
                    listOf(SpeedPoint(0L, activeSpeed)) +
                        clip.speedPoints.filter { it.timeMs > oldOffset && it.timeMs < oldOffset + newLength }
                            .map { SpeedPoint(it.timeMs - oldOffset, it.multiplier) }
                    ).distinctBy { it.timeMs }.sortedBy { it.timeMs }
                clip.copy(sourceInMs = start, sourceOutMs = end, speedPoints = shiftedSpeedPoints)
            }
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun splitVideo(project: EditorProject, clipId: String, timelinePositionMs: Long): EditorProject {
        var split = false
        val tracks = project.videoTracks.map { track -> track.flatMap { clip ->
            if (clip.id != clipId || timelinePositionMs <= clip.timelineStartMs || timelinePositionMs >= clip.timelineEndMs) {
                listOf(clip)
            } else {
                val offset = timelinePositionMs - clip.timelineStartMs
                val sourceSplit = (clip.sourceInMs + clip.sourceOffsetForTimelineOffset(offset)).coerceIn(clip.sourceInMs, clip.sourceOutMs)
                val (leftSpeed, rightSpeed) = clip.splitSpeedPoints(sourceSplit - clip.sourceInMs)
                split = true
                listOf(
                    clip.copy(sourceOutMs = sourceSplit, speedPoints = leftSpeed, transitionOut = TransitionKind.NONE),
                    clip.copy(
                        id = UUID.randomUUID().toString(),
                        sourceInMs = sourceSplit,
                        speedPoints = rightSpeed,
                        timelineStartMs = timelinePositionMs
                    )
                )
            }
        } } 
        return if (split) project.changed(videoTracks = tracks) else project
    }

    fun deleteVideo(project: EditorProject, clipId: String, ripple: Boolean = true): EditorProject {
        val target = project.videoTracks.flatten().firstOrNull { it.id == clipId } ?: return project
        val tracks = project.videoTracks.map { track ->
            val remaining = track.filterNot { it.id == clipId }
            if (!ripple) remaining else remaining.map { clip ->
                if (clip.timelineStartMs >= target.timelineEndMs) clip.copy(
                    timelineStartMs = (clip.timelineStartMs - target.timelineLengthMs).coerceAtLeast(0L)
                ) else clip
            }
        }
        if (!ripple) return project.changed(videoTracks = tracks)
        val delta = target.timelineLengthMs
        val audio = project.audioTracks.map { track -> track.map { clip ->
            if (clip.timelineStartMs >= target.timelineEndMs) clip.copy(timelineStartMs = (clip.timelineStartMs - delta).coerceAtLeast(0L)) else clip
        } }
        val texts = project.textLayers.map { layer ->
            if (layer.timelineStartMs >= target.timelineEndMs) layer.copy(timelineStartMs = (layer.timelineStartMs - delta).coerceAtLeast(0L)) else layer
        }
        val overlays = project.overlayLayers.map { layer ->
            if (layer.timelineStartMs >= target.timelineEndMs) layer.copy(timelineStartMs = (layer.timelineStartMs - delta).coerceAtLeast(0L)) else layer
        }
        val markers = project.markers.map { marker ->
            if (marker.positionMs >= target.timelineEndMs) marker.copy(positionMs = (marker.positionMs - delta).coerceAtLeast(0L)) else marker
        }
        return project.changed(videoTracks = tracks, audioTracks = audio, textLayers = texts, overlayLayers = overlays, markers = markers)
    }

    fun duplicateVideo(project: EditorProject, clipId: String, atMs: Long? = null): EditorProject {
        val pair = project.videoTracks.withIndex().firstNotNullOfOrNull { (trackIndex, track) ->
            track.firstOrNull { it.id == clipId }?.let { trackIndex to it }
        } ?: return project
        val (trackIndex, source) = pair
        val start = atMs ?: source.timelineEndMs
        return insertVideo(project, source.copy(id = UUID.randomUUID().toString()), trackIndex, start)
    }

    fun addAudio(project: EditorProject, clip: AudioClip, track: Int = 0): EditorProject {
        require(track >= 0)
        val tracks = project.audioTracks.toMutableList()
        while (tracks.size <= track) tracks.add(emptyList())
        tracks[track] = (tracks[track] + clip.copy(timelineStartMs = clip.timelineStartMs.coerceAtLeast(0L)))
            .sortedBy { it.timelineStartMs }
        return project.changed(audioTracks = tracks)
    }

    /** Trims the leading edge while keeping the clip's original trailing edge fixed. */
    fun trimVideoStartEdge(project: EditorProject, clipId: String, deltaTimelineMs: Long): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                val desiredStart = (clip.timelineStartMs + deltaTimelineMs).coerceAtLeast(0L)
                val actualDelta = desiredStart - clip.timelineStartMs
                val nextSourceIn = if (actualDelta >= 0L) {
                    (clip.sourceInMs + clip.sourceOffsetForTimelineOffset(actualDelta)).coerceAtMost(clip.sourceOutMs - 100L)
                } else {
                    val speed = clip.speedAtSourceOffset(0L).coerceIn(0.1f, 8f)
                    (clip.sourceInMs - (-actualDelta * speed).toLong()).coerceAtLeast(0L)
                }
                val adjustedStart = if (nextSourceIn >= clip.sourceInMs) {
                    clip.timelineStartMs + clip.timelineOffsetForSourceOffset(nextSourceIn - clip.sourceInMs)
                } else {
                    val addedSource = clip.sourceInMs - nextSourceIn
                    clip.timelineStartMs - (addedSource / clip.speedAtSourceOffset(0L).coerceIn(0.1f, 8f)).toLong()
                }.coerceAtLeast(0L)
                clip.copy(sourceInMs = nextSourceIn, timelineStartMs = adjustedStart)
            }
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    /** Trims the trailing edge using the clip's active speed curve. */
    fun trimVideoEndEdge(project: EditorProject, clipId: String, deltaTimelineMs: Long): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                val desiredTimelineLength = (clip.timelineLengthMs + deltaTimelineMs).coerceAtLeast(100L)
                val sourceLength = clip.sourceOffsetForTimelineOffset(desiredTimelineLength)
                clip.copy(sourceOutMs = (clip.sourceInMs + sourceLength).coerceIn(clip.sourceInMs + 100L, clip.sourceDurationMs))
            }
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun trimAudioStartEdge(project: EditorProject, clipId: String, deltaMs: Long): EditorProject {
        var found = false
        val tracks = project.audioTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                val nextIn = (clip.sourceInMs + deltaMs).coerceIn(0L, clip.sourceOutMs - 100L)
                clip.copy(sourceInMs = nextIn, timelineStartMs = (clip.timelineStartMs + nextIn - clip.sourceInMs).coerceAtLeast(0L))
            }
        } }
        return if (found) project.changed(audioTracks = tracks) else project
    }

    fun trimAudioEndEdge(project: EditorProject, clipId: String, deltaMs: Long): EditorProject {
        var found = false
        val tracks = project.audioTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                clip.copy(sourceOutMs = (clip.sourceOutMs + deltaMs).coerceIn(clip.sourceInMs + 100L, clip.sourceDurationMs))
            }
        } }
        return if (found) project.changed(audioTracks = tracks) else project
    }

    fun trimTextStartEdge(project: EditorProject, layerId: String, deltaMs: Long): EditorProject {
        val layer = project.textLayers.firstOrNull { it.id == layerId } ?: return project
        val end = layer.timelineStartMs + layer.durationMs
        val start = (layer.timelineStartMs + deltaMs).coerceIn(0L, end - 100L)
        return trimText(project, layerId, start, end - start)
    }

    fun trimTextEndEdge(project: EditorProject, layerId: String, deltaMs: Long): EditorProject {
        val layer = project.textLayers.firstOrNull { it.id == layerId } ?: return project
        return trimText(project, layerId, layer.timelineStartMs, (layer.durationMs + deltaMs).coerceAtLeast(100L))
    }

    fun trimOverlayStartEdge(project: EditorProject, layerId: String, deltaMs: Long): EditorProject {
        val layer = project.overlayLayers.firstOrNull { it.id == layerId } ?: return project
        val end = layer.timelineStartMs + layer.durationMs
        val start = (layer.timelineStartMs + deltaMs).coerceIn(0L, end - 100L)
        return trimOverlay(project, layerId, start, end - start)
    }

    fun trimOverlayEndEdge(project: EditorProject, layerId: String, deltaMs: Long): EditorProject {
        val layer = project.overlayLayers.firstOrNull { it.id == layerId } ?: return project
        return trimOverlay(project, layerId, layer.timelineStartMs, (layer.durationMs + deltaMs).coerceAtLeast(100L))
    }

    fun moveAudio(project: EditorProject, clipId: String, startMs: Long): EditorProject {
        var found = false
        val tracks = project.audioTracks.map { track -> track.map { clip ->
            if (clip.id == clipId) {
                found = true
                clip.copy(timelineStartMs = startMs.coerceAtLeast(0L))
            } else clip
        }.sortedBy { it.timelineStartMs } }
        return if (found) project.changed(audioTracks = tracks) else project
    }

    fun trimAudio(project: EditorProject, clipId: String, sourceInMs: Long, sourceOutMs: Long): EditorProject {
        var found = false
        val tracks = project.audioTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                val start = sourceInMs.coerceIn(0L, clip.sourceDurationMs)
                clip.copy(sourceInMs = start, sourceOutMs = sourceOutMs.coerceIn(start, clip.sourceDurationMs))
            }
        } }
        return if (found) project.changed(audioTracks = tracks) else project
    }

    fun setAudioMix(project: EditorProject, clipId: String, volume: Float? = null, muted: Boolean? = null,
                    fadeInMs: Long? = null, fadeOutMs: Long? = null): EditorProject {
        var found = false
        val tracks = project.audioTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                clip.copy(
                    volume = (volume ?: clip.volume).coerceIn(0f, 2f),
                    muted = muted ?: clip.muted,
                    fadeInMs = (fadeInMs ?: clip.fadeInMs).coerceIn(0L, clip.sourceLengthMs),
                    fadeOutMs = (fadeOutMs ?: clip.fadeOutMs).coerceIn(0L, clip.sourceLengthMs)
                )
            }
        } }
        return if (found) project.changed(audioTracks = tracks) else project
    }

    fun deleteAudio(project: EditorProject, clipId: String): EditorProject =
        project.changed(audioTracks = project.audioTracks.map { it.filterNot { clip -> clip.id == clipId } })

    fun addText(project: EditorProject, layer: TextLayer): EditorProject =
        project.changed(textLayers = project.textLayers + layer.copy(
            timelineStartMs = layer.timelineStartMs.coerceAtLeast(0L),
            durationMs = layer.durationMs.coerceAtLeast(1L)
        ))

    fun updateText(project: EditorProject, layer: TextLayer): EditorProject {
        if (project.textLayers.none { it.id == layer.id }) return project
        return project.changed(textLayers = project.textLayers.map { if (it.id == layer.id) layer else it })
    }

    fun deleteText(project: EditorProject, layerId: String): EditorProject =
        project.changed(textLayers = project.textLayers.filterNot { it.id == layerId })

    fun addOverlay(project: EditorProject, layer: OverlayLayer): EditorProject =
        project.changed(overlayLayers = project.overlayLayers + layer.copy(
            timelineStartMs = layer.timelineStartMs.coerceAtLeast(0L),
            durationMs = layer.durationMs.coerceAtLeast(1L)
        ))

    fun updateOverlay(project: EditorProject, layer: OverlayLayer): EditorProject {
        if (project.overlayLayers.none { it.id == layer.id }) return project
        return project.changed(overlayLayers = project.overlayLayers.map { if (it.id == layer.id) layer else it })
    }

    fun deleteOverlay(project: EditorProject, layerId: String): EditorProject =
        project.changed(overlayLayers = project.overlayLayers.filterNot { it.id == layerId })

    fun moveText(project: EditorProject, layerId: String, startMs: Long): EditorProject =
        project.changed(textLayers = project.textLayers.map { layer ->
            if (layer.id == layerId) layer.copy(timelineStartMs = startMs.coerceAtLeast(0L)) else layer
        })

    fun trimText(project: EditorProject, layerId: String, startMs: Long, durationMs: Long): EditorProject =
        project.changed(textLayers = project.textLayers.map { layer ->
            if (layer.id == layerId) layer.copy(
                timelineStartMs = startMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(100L)
            ) else layer
        })

    fun moveOverlay(project: EditorProject, layerId: String, startMs: Long): EditorProject =
        project.changed(overlayLayers = project.overlayLayers.map { layer ->
            if (layer.id == layerId) layer.copy(timelineStartMs = startMs.coerceAtLeast(0L)) else layer
        })

    fun trimOverlay(project: EditorProject, layerId: String, startMs: Long, durationMs: Long): EditorProject =
        project.changed(overlayLayers = project.overlayLayers.map { layer ->
            if (layer.id == layerId) layer.copy(
                timelineStartMs = startMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(100L)
            ) else layer
        })

    fun splitText(project: EditorProject, layerId: String, atMs: Long): EditorProject {
        val layer = project.textLayers.firstOrNull { it.id == layerId } ?: return project
        if (atMs <= layer.timelineStartMs || atMs >= layer.timelineStartMs + layer.durationMs) return project
        val left = atMs - layer.timelineStartMs
        val right = layer.durationMs - left
        val second = layer.copy(id = UUID.randomUUID().toString(), timelineStartMs = atMs, durationMs = right)
        return project.changed(textLayers = project.textLayers.filterNot { it.id == layerId } +
            layer.copy(durationMs = left) + second)
    }

    fun splitOverlay(project: EditorProject, layerId: String, atMs: Long): EditorProject {
        val layer = project.overlayLayers.firstOrNull { it.id == layerId } ?: return project
        if (atMs <= layer.timelineStartMs || atMs >= layer.timelineStartMs + layer.durationMs) return project
        val left = atMs - layer.timelineStartMs
        val right = layer.durationMs - left
        val second = layer.copy(id = UUID.randomUUID().toString(), timelineStartMs = atMs, durationMs = right)
        return project.changed(overlayLayers = project.overlayLayers.filterNot { it.id == layerId } +
            layer.copy(durationMs = left) + second)
    }

    /** Split the explicitly selected layer at the shared timeline playhead. */
    fun splitLayer(project: EditorProject, kind: TrackKind, layerId: String, timelinePositionMs: Long): EditorProject =
        when (kind) {
            TrackKind.VIDEO -> splitVideo(project, layerId, timelinePositionMs)
            TrackKind.AUDIO -> splitAudio(project, layerId, timelinePositionMs)
            TrackKind.TEXT -> splitText(project, layerId, timelinePositionMs)
            TrackKind.OVERLAY -> splitOverlay(project, layerId, timelinePositionMs)
        }

    /**
     * Reorders clips on their existing video track and recalculates contiguous timeline positions.
     * Existing outgoing transition overlaps are preserved; all clip source trims and effects remain
     * attached to their clip IDs.
     */
    fun reorderVideo(project: EditorProject, clipId: String, targetIndex: Int): EditorProject {
        val trackIndex = project.videoTracks.indexOfFirst { track -> track.any { it.id == clipId } }
        if (trackIndex < 0) return project
        val originalTrackStart = project.videoTracks[trackIndex].minOfOrNull { it.timelineStartMs }?.coerceAtLeast(0L) ?: 0L
        val ordered = project.videoTracks[trackIndex].sortedBy { it.timelineStartMs }.toMutableList()
        val fromIndex = ordered.indexOfFirst { it.id == clipId }
        if (fromIndex < 0) return project
        val moving = ordered.removeAt(fromIndex)
        ordered.add(targetIndex.coerceIn(0, ordered.size), moving)
        if (ordered.size <= 1) return project
        // Reordering must retain the track's original origin, not the moved clip's old offset.
        var nextStart = originalTrackStart
        val positioned = ordered.map { clip ->
            val placed = clip.copy(timelineStartMs = nextStart)
            val overlap = if (placed.transitionOut == TransitionKind.NONE) 0L
                else placed.transitionDurationMs.coerceAtMost(placed.timelineLengthMs)
            nextStart = (placed.timelineEndMs - overlap).coerceAtLeast(0L)
            placed
        }
        val tracks = project.videoTracks.toMutableList()
        tracks[trackIndex] = positioned
        return project.changed(videoTracks = tracks)
    }

    fun moveVideoToTrack(project: EditorProject, clipId: String, targetTrack: Int, newStartMs: Long): EditorProject {
        require(targetTrack >= 0)
        val sourceTrack = project.videoTracks.indexOfFirst { track -> track.any { it.id == clipId } }
        if (sourceTrack < 0) return project
        val clip = project.videoTracks[sourceTrack].first { it.id == clipId }
        val tracks = project.videoTracks.map { it.toMutableList() }.toMutableList()
        tracks[sourceTrack].removeAll { it.id == clipId }
        while (tracks.size <= targetTrack) tracks.add(mutableListOf())
        tracks[targetTrack].add(clip.copy(timelineStartMs = newStartMs.coerceAtLeast(0L)))
        return project.changed(videoTracks = tracks.map { it.sortedBy(VideoClip::timelineStartMs) })
    }

    fun splitAudio(project: EditorProject, clipId: String, timelinePositionMs: Long): EditorProject {
        var changed = false
        val tracks = project.audioTracks.map { track -> track.flatMap { clip ->
            if (clip.id != clipId || timelinePositionMs <= clip.timelineStartMs || timelinePositionMs >= clip.timelineEndMs) listOf(clip)
            else {
                changed = true
                val sourceSplit = clip.sourceInMs + (timelinePositionMs - clip.timelineStartMs)
                listOf(clip.copy(sourceOutMs = sourceSplit, fadeOutMs = 0L),
                    clip.copy(id = UUID.randomUUID().toString(), sourceInMs = sourceSplit, timelineStartMs = timelinePositionMs, fadeInMs = 0L))
            }
        } }
        return if (changed) project.changed(audioTracks = tracks) else project
    }

    fun duplicateAudio(project: EditorProject, clipId: String, atMs: Long? = null): EditorProject {
        val found = project.audioTracks.withIndex().firstNotNullOfOrNull { (index, track) ->
            track.firstOrNull { it.id == clipId }?.let { index to it }
        } ?: return project
        val (trackIndex, clip) = found
        val tracks = project.audioTracks.map { it.toMutableList() }.toMutableList()
        tracks[trackIndex].add(clip.copy(id = UUID.randomUUID().toString(), timelineStartMs = (atMs ?: clip.timelineEndMs).coerceAtLeast(0L)))
        return project.changed(audioTracks = tracks.map { it.sortedBy(AudioClip::timelineStartMs) })
    }

    fun addMarker(project: EditorProject, positionMs: Long, label: String = "Marker", colorArgb: Int = -1): EditorProject =
        project.changed(markers = project.markers + TimelineMarker(positionMs = positionMs.coerceIn(0L, project.durationMs), label = label.take(80), colorArgb = colorArgb))

    fun moveMarker(project: EditorProject, markerId: String, positionMs: Long): EditorProject =
        project.changed(markers = project.markers.map { marker ->
            if (marker.id == markerId) marker.copy(positionMs = positionMs.coerceIn(0L, project.durationMs)) else marker
        }.sortedBy { it.positionMs })

    fun deleteMarker(project: EditorProject, markerId: String): EditorProject =
        project.changed(markers = project.markers.filterNot { it.id == markerId })

    fun setAudioVolumeKeyframe(project: EditorProject, clipId: String, timeMs: Long, volume: Float): EditorProject {
        var found = false
        val tracks = project.audioTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                val frame = Keyframe(timeMs.coerceIn(0L, clip.sourceLengthMs), volume.coerceIn(0f, 2f))
                clip.copy(volumeKeyframes = (clip.volumeKeyframes.filterNot { it.timeMs == frame.timeMs } + frame).sortedBy { it.timeMs })
            }
        } }
        return if (found) project.changed(audioTracks = tracks) else project
    }

    fun setVideoTransform(project: EditorProject, clipId: String, transform: Transform2D): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id == clipId) { found = true; clip.copy(transform = transform.copy(
                scaleX = transform.scaleX.coerceIn(0.05f, 10f),
                scaleY = transform.scaleY.coerceIn(0.05f, 10f),
                opacity = transform.opacity.coerceIn(0f, 1f)
            )) } else clip
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun setSpeed(project: EditorProject, clipId: String, multiplier: Float): EditorProject {
        val speed = multiplier.coerceIn(0.1f, 8f)
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id == clipId) {
                found = true
                clip.copy(speedPoints = listOf(SpeedPoint(0L, speed)))
            } else clip
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun setTransition(project: EditorProject, clipId: String, kind: TransitionKind, durationMs: Long): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track ->
            val index = track.indexOfFirst { it.id == clipId }
            if (index < 0) return@map track
            found = true
            val ordered = track.sortedBy { it.timelineStartMs }.toMutableList()
            val targetIndex = ordered.indexOfFirst { it.id == clipId }
            val target = ordered[targetIndex]
            val nextDuration = if (kind == TransitionKind.NONE) 0L
                else durationMs.coerceIn(1L, min(5000L, target.timelineLengthMs / 2))
            val oldDuration = if (target.transitionOut == TransitionKind.NONE) 0L
                else target.transitionDurationMs.coerceAtMost(target.timelineLengthMs)
            ordered[targetIndex] = target.copy(transitionOut = kind, transitionDurationMs = nextDuration)
            // A transition is a real overlap, not just a decorative flag. Move the next clip
            // and following clips by the overlap delta while preserving their relative spacing.
            val delta = oldDuration - nextDuration
            if (delta != 0L) {
                for (i in targetIndex + 1 until ordered.size) {
                    val item = ordered[i]
                    ordered[i] = item.copy(timelineStartMs = (item.timelineStartMs + delta).coerceAtLeast(0L))
                }
            }
            ordered.sortedBy { it.timelineStartMs }
        }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun setColor(project: EditorProject, clipId: String, adjustments: ColorAdjustments): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id == clipId) { found = true; clip.copy(color = adjustments) } else clip
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun setAspectRatio(project: EditorProject, ratio: ProjectAspectRatio): EditorProject =
        project.copy(aspectRatio = ratio).touch()

    fun setExportSettings(project: EditorProject, settings: ExportSettings): EditorProject =
        project.copy(exportSettings = settings.copy(
            frameRate = settings.frameRate.coerceIn(12, 120),
            bitrateMbps = settings.bitrateMbps.coerceIn(1, 100)
        )).touch()

    fun setPlayhead(project: EditorProject, positionMs: Long): EditorProject =
        project.copy(playheadMs = positionMs.coerceIn(0L, max(project.durationMs, 0L)))

    /** Returns the closest edit boundary when it falls within the requested snap tolerance. */
    fun snapPosition(
        project: EditorProject,
        proposedMs: Long,
        toleranceMs: Long = 120L,
        excludeClipId: String? = null
    ): Long {
        val candidates = buildList {
            project.videoTracks.flatten().filterNot { it.id == excludeClipId }.forEach {
                add(it.timelineStartMs); add(it.timelineEndMs)
            }
            project.audioTracks.flatten().filterNot { it.id == excludeClipId }.forEach {
                add(it.timelineStartMs); add(it.timelineEndMs)
            }
            project.textLayers.filterNot { it.id == excludeClipId }.forEach {
                add(it.timelineStartMs); add(it.timelineStartMs + it.durationMs)
            }
            project.overlayLayers.filterNot { it.id == excludeClipId }.forEach {
                add(it.timelineStartMs); add(it.timelineStartMs + it.durationMs)
            }
            add(0L)
            add(project.durationMs)
        }
        val nearest = candidates.minByOrNull { kotlin.math.abs(it - proposedMs) }
            ?: return proposedMs.coerceAtLeast(0L)
        return if (kotlin.math.abs(nearest - proposedMs) <= toleranceMs.coerceAtLeast(0L)) nearest
        else proposedMs.coerceAtLeast(0L)
    }

    /** Adds or replaces a speed-ramp control point using clip-local source milliseconds. */
    fun setSpeedPoint(project: EditorProject, clipId: String, sourceOffsetMs: Long, multiplier: Float): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                val offset = sourceOffsetMs.coerceIn(0L, clip.sourceLengthMs)
                val points = (clip.speedPoints.filterNot { it.timeMs == offset } +
                    SpeedPoint(offset, multiplier.coerceIn(0.1f, 8f)))
                    .sortedBy { it.timeMs }
                clip.copy(speedPoints = points)
            }
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun removeSpeedPoint(project: EditorProject, clipId: String, sourceOffsetMs: Long): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                val points = clip.speedPoints.filterNot { it.timeMs == sourceOffsetMs }
                    .ifEmpty { listOf(SpeedPoint(0L, 1f)) }
                clip.copy(speedPoints = points)
            }
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun setReverse(project: EditorProject, clipId: String, reverse: Boolean): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id == clipId) { found = true; clip.copy(reverse = reverse) } else clip
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun setVideoOpacityKeyframe(project: EditorProject, clipId: String, timeMs: Long, opacity: Float): EditorProject {
        var found = false
        val tracks = project.videoTracks.map { track -> track.map { clip ->
            if (clip.id != clipId) clip else {
                found = true
                val frame = Keyframe(timeMs.coerceIn(0L, clip.timelineLengthMs), opacity.coerceIn(0f, 1f))
                clip.copy(opacityKeyframes = (clip.opacityKeyframes.filterNot { it.timeMs == frame.timeMs } + frame)
                    .sortedBy { it.timeMs })
            }
        } }
        return if (found) project.changed(videoTracks = tracks) else project
    }

    fun setTextOpacityKeyframe(project: EditorProject, layerId: String, timeMs: Long, opacity: Float): EditorProject {
        if (project.textLayers.none { it.id == layerId }) return project
        val layers = project.textLayers.map { layer ->
            if (layer.id != layerId) layer else {
                val frame = Keyframe(timeMs.coerceIn(0L, layer.durationMs), opacity.coerceIn(0f, 1f))
                layer.copy(opacityKeyframes = (layer.opacityKeyframes.filterNot { it.timeMs == frame.timeMs } + frame)
                    .sortedBy { it.timeMs })
            }
        }
        return project.changed(textLayers = layers)
    }

    fun setOverlayOpacityKeyframe(project: EditorProject, layerId: String, timeMs: Long, opacity: Float): EditorProject {
        if (project.overlayLayers.none { it.id == layerId }) return project
        val layers = project.overlayLayers.map { layer ->
            if (layer.id != layerId) layer else {
                val frame = Keyframe(timeMs.coerceIn(0L, layer.durationMs), opacity.coerceIn(0f, 1f))
                layer.copy(opacityKeyframes = (layer.opacityKeyframes.filterNot { it.timeMs == frame.timeMs } + frame)
                    .sortedBy { it.timeMs })
            }
        }
        return project.changed(overlayLayers = layers)
    }

    fun moveText(project: EditorProject, layerId: String, startMs: Long, durationMs: Long? = null): EditorProject {
        if (project.textLayers.none { it.id == layerId }) return project
        return project.changed(textLayers = project.textLayers.map { layer ->
            if (layer.id != layerId) layer else layer.copy(
                timelineStartMs = startMs.coerceAtLeast(0L),
                durationMs = (durationMs ?: layer.durationMs).coerceAtLeast(1L)
            )
        })
    }

    fun moveOverlay(project: EditorProject, layerId: String, startMs: Long, durationMs: Long? = null): EditorProject {
        if (project.overlayLayers.none { it.id == layerId }) return project
        return project.changed(overlayLayers = project.overlayLayers.map { layer ->
            if (layer.id != layerId) layer else layer.copy(
                timelineStartMs = startMs.coerceAtLeast(0L),
                durationMs = (durationMs ?: layer.durationMs).coerceAtLeast(1L)
            )
        })
    }
    /** Upserts transform/opacity animation values at a clip-local timeline timestamp. */
    fun setVideoTransformKeyframe(
        project: EditorProject,
        clipId: String,
        timeMs: Long,
        transform: Transform2D
    ): EditorProject {
        var found = false
        fun upsert(frames: List<Keyframe<Float>>, value: Float): List<Keyframe<Float>> {
            val frame = Keyframe(timeMs.coerceAtLeast(0L), value)
            return (frames.filterNot { it.timeMs == frame.timeMs } + frame).sortedBy { it.timeMs }
        }
        val tracks = project.videoTracks.map { track ->
            track.map { clip ->
                if (clip.id != clipId) clip else {
                    found = true
                    val at = timeMs.coerceIn(0L, clip.timelineLengthMs)
                    clip.copy(
                        positionXKeyframes = upsert(clip.positionXKeyframes, transform.x),
                        positionYKeyframes = upsert(clip.positionYKeyframes, transform.y),
                        scaleKeyframes = upsert(clip.scaleKeyframes, (transform.scaleX + transform.scaleY) / 2f),
                        rotationKeyframes = upsert(clip.rotationKeyframes, transform.rotationDegrees),
                        opacityKeyframes = upsert(clip.opacityKeyframes, transform.opacity)
                    )
                }
            }
        }
        return if (found) project.changed(videoTracks = tracks) else project
    }

}
