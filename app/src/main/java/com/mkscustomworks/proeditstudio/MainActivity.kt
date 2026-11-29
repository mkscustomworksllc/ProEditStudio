package com.mkscustomworks.proeditstudio

import android.content.ContentValues
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.AudioAttributes
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private data class EditClip(
    val uri: String,
    val durationMs: Long,
    val inMs: Long = 0L,
    val outMs: Long = durationMs,
    val id: Long = System.nanoTime(),
    val speed: Float = 1f,
    val isImage: Boolean = false,
    val rotationDegrees: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val scale: Float = 1f,
    val muted: Boolean = false,
    val volume: Float = 1f,
    val cropInset: Float = 0f,
    val filterPreset: String = "None",
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 0f,
    val cropBottom: Float = 0f
) {
    val lengthMs: Long get() = ((outMs - inMs).coerceAtLeast(0L) / speed.coerceIn(0.25f, 4f)).toLong()
}

private data class EditorSnapshot(
    val project: EditorProject,
    val clips: List<EditClip>,
    val audioUris: List<String>,
    val audioVolumes: List<Float>,
    val audioFadeInMs: List<Long>,
    val audioFadeOutMs: List<Long>,
    val audioLooping: List<Boolean>,
    val overlayText: String,
    val overlayImageUri: String?,
    val overlayScale: Float,
    val overlayAlpha: Float,
    val overlayTextSizeSp: Float,
    val overlayTextColor: Int,
    val canvasRatio: String,
    val exportHeight: Int,
    val exportFps: Int
)

private data class CompositionVisualInput(
    val videoClip: VideoClip? = null,
    val overlayLayer: OverlayLayer? = null,
    val textLayer: TextLayer? = null,
    val trackIndex: Int = 0
)

@Composable
private fun TimelineVideoLayer(
    frame: VideoLayerFrame,
    playing: Boolean,
    isImage: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clip = frame.clip
    val layerPlayer = remember(clip.id) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    DisposableEffect(layerPlayer) {
        onDispose { layerPlayer.release() }
    }
    LaunchedEffect(clip.id, clip.sourceInMs, clip.sourceOutMs, isImage) {
        val builder = MediaItem.Builder().setUri(Uri.parse(clip.sourceUri))
        if (isImage) {
            builder.setImageDurationMs(clip.timelineLengthMs.coerceAtLeast(250L))
        } else {
            builder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.sourceInMs)
                    .setEndPositionMs(clip.sourceOutMs)
                    .build()
            )
        }
        layerPlayer.setMediaItem(builder.build())
        layerPlayer.setPlaybackSpeed(clip.speedPoints.firstOrNull()?.multiplier ?: 1f)
        layerPlayer.prepare()
    }
    LaunchedEffect(frame.sourcePositionMs, playing) {
        val sourceOffset = (frame.sourcePositionMs - clip.sourceInMs).coerceIn(0L, clip.sourceLengthMs)
        val target = sourceOffset
        // Keep secondary/PIP playback synchronized with the same authored speed curve
        // used by the timeline planner and primary preview, rather than freezing at point zero.
        if (!isImage && !clip.reverse) {
            val liveSpeed = clip.speedAtSourceOffset(sourceOffset).coerceIn(0.1f, 8f)
            if (kotlin.math.abs(layerPlayer.playbackParameters.speed - liveSpeed) > 0.01f) {
                layerPlayer.setPlaybackSpeed(liveSpeed)
            }
        }
        if (kotlin.math.abs(layerPlayer.currentPosition - target) > 300L) {
            layerPlayer.seekTo(target)
        }
        if (playing) layerPlayer.play() else layerPlayer.pause()
    }
    AndroidView(
        factory = { viewContext ->
            android.view.TextureView(viewContext).apply { layerPlayer.setVideoTextureView(this) }
        },
        // The player is attached once in the factory. Re-attaching the TextureView on every
        // recomposition (the playhead updates frequently) can detach the decoder surface and
        // cause PIP flicker or black frames.
        update = { },
        modifier = modifier
    )
}

// CapCut-inspired mobile workspace: compact monitor, timeline-first editing, and icon-based tool dock.
class MainActivity : ComponentActivity() {
    private val clipState = mutableStateListOf<EditClip>()
    private val undoStates = ArrayDeque<EditorSnapshot>()
    private val redoStates = ArrayDeque<EditorSnapshot>()
    private var selectedClip by mutableIntStateOf(0)
    private var status by mutableStateOf("Import videos to start a project")
    private var editorProject by mutableStateOf(EditorProject())
    private var projectHistory = ProjectHistory(editorProject)
    private var projectId by mutableStateOf(java.util.UUID.randomUUID().toString())
    private var projectName by mutableStateOf("Untitled project")
    private var projectNameDraft by mutableStateOf("Untitled project")
    private var showProjectManager by mutableStateOf(false)
    private var savedProjects by mutableStateOf(listOf<Pair<String, String>>())
    private var exporting by mutableStateOf(false)
    private var exportProgress by mutableStateOf(0f)
    private var overlayText by mutableStateOf("")
    private var overlayImageUri by mutableStateOf<String?>(null)
    private var overlayScale by mutableStateOf(0.28f)
    private var overlayAlpha by mutableStateOf(1f)
    private var overlayBitmap: android.graphics.Bitmap? = null
    private var overlayTextSizeSp by mutableStateOf(28f)
    private var overlayTextColor by mutableIntStateOf(android.graphics.Color.WHITE)
    private var canvasRatio by mutableStateOf("Original")
    private var exportHeight by mutableIntStateOf(1080)
    private var exportFps by mutableIntStateOf(30)
    private val audioTrackUris = mutableStateListOf<String>()
    private val audioTrackVolumes = mutableStateListOf<Float>()
    private val audioTrackFadeInMs = mutableStateListOf<Long>()
    private val audioTrackFadeOutMs = mutableStateListOf<Long>()
    private val audioTrackLooping = mutableStateListOf<Boolean>()
    private var player: ExoPlayer? = null
    private var previewEffectsApplied = false
    private var playbackDiagnostic by mutableStateOf("Player not initialized")
    private var activeTransformer: Transformer? = null
    private var activeExportFile: File? = null
    private var voiceRecorder: MediaRecorder? = null
    private var voiceoverFile: File? = null
    private var isRecordingVoiceover by mutableStateOf(false)

    override fun onDestroy() {
        try { voiceRecorder?.stop() } catch (_: Exception) { }
        try { voiceRecorder?.release() } catch (_: Exception) { }
        voiceRecorder = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreProject()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF20C5A0),
                secondary = Color(0xFF62DCC0),
                background = Color(0xFF090D12),
                surface = Color(0xFF151B23),
                onPrimary = Color(0xFF06120F),
                onBackground = Color.White,
                onSurface = Color.White
            )) {
                EditorScreen()
            }
        }
    }

    private fun durationOf(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(1L) ?: 1L
        } catch (_: Exception) {
            1L
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun captureEditorSnapshot() = EditorSnapshot(
        project = editorProject,
        clips = clipState.toList(),
        audioUris = audioTrackUris.toList(),
        audioVolumes = audioTrackVolumes.toList(),
        audioFadeInMs = audioTrackFadeInMs.toList(),
        audioFadeOutMs = audioTrackFadeOutMs.toList(),
        audioLooping = audioTrackLooping.toList(),
        overlayText = overlayText,
        overlayImageUri = overlayImageUri,
        overlayScale = overlayScale,
        overlayAlpha = overlayAlpha,
        overlayTextSizeSp = overlayTextSizeSp,
        overlayTextColor = overlayTextColor,
        canvasRatio = canvasRatio,
        exportHeight = exportHeight,
        exportFps = exportFps
    )

    private fun applyEditorSnapshot(snapshot: EditorSnapshot) {
        editorProject = snapshot.project
        projectHistory = ProjectHistory(editorProject)
        clipState.clear()
        clipState.addAll(snapshot.clips)
        audioTrackUris.clear()
        audioTrackUris.addAll(snapshot.audioUris)
        audioTrackVolumes.clear()
        audioTrackVolumes.addAll(snapshot.audioVolumes)
        audioTrackFadeInMs.clear()
        audioTrackFadeInMs.addAll(snapshot.audioFadeInMs)
        audioTrackFadeOutMs.clear()
        audioTrackFadeOutMs.addAll(snapshot.audioFadeOutMs)
        audioTrackLooping.clear()
        audioTrackLooping.addAll(snapshot.audioLooping)
        overlayText = snapshot.overlayText
        restoreOverlayImage(snapshot.overlayImageUri)
        overlayScale = snapshot.overlayScale
        overlayAlpha = snapshot.overlayAlpha
        overlayTextSizeSp = snapshot.overlayTextSizeSp
        overlayTextColor = snapshot.overlayTextColor
        canvasRatio = snapshot.canvasRatio
        exportHeight = snapshot.exportHeight
        exportFps = snapshot.exportFps
        selectedClip = selectedClip.coerceIn(0, (clipState.size - 1).coerceAtLeast(0))
        rebuildPlaylist(selectedClip, 0L)
        saveProject()
    }

    private fun rememberUndo() {
        undoStates.addLast(captureEditorSnapshot())
        while (undoStates.size > 80) undoStates.removeFirst()
        redoStates.clear()
    }

    private fun addVideos(uris: List<Uri>) {
        val fresh = uris.filter { uri -> clipState.none { it.uri == uri.toString() } }
        if (fresh.isEmpty()) return
        rememberUndo()
        fresh.forEach { uri ->
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            val isImage = contentResolver.getType(uri)?.startsWith("image/") == true
            val duration = if (isImage) 5_000L else durationOf(uri)
            clipState.add(EditClip(uri.toString(), duration, isImage = isImage))
        }
        if (clipState.isNotEmpty()) {
            selectedClip = (clipState.size - fresh.size).coerceAtLeast(0)
            rebuildPlaylist(selectedClip, 0L)
            status = "${clipState.size} clips in timeline"
            saveProject()
        }
    }

    private fun restoreOverlayImage(uri: String?) {
        overlayImageUri = uri?.takeIf { it.isNotBlank() }
        overlayBitmap = try {
            overlayImageUri?.let { saved -> contentResolver.openInputStream(Uri.parse(saved))?.use { android.graphics.BitmapFactory.decodeStream(it) } }
        } catch (_: Exception) { null }
    }

    private fun setOverlayImage(uri: Uri?) {
        if (uri == null) return
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
        rememberUndo()
        restoreOverlayImage(uri.toString())
        applySelectedPreviewEffects()
        saveProject()
        status = if (overlayBitmap != null) "Image overlay added" else "Could not load image overlay"
    }

    private fun videoEffectsFor(clip: EditClip): List<androidx.media3.common.Effect> {
        val effects = mutableListOf<androidx.media3.common.Effect>()
        if (clip.cropInset > 0f || clip.cropLeft > 0f || clip.cropTop > 0f || clip.cropRight > 0f || clip.cropBottom > 0f) {
            val left = (clip.cropLeft.takeIf { it > 0f } ?: clip.cropInset).coerceIn(0f, 0.45f)
            val top = (clip.cropTop.takeIf { it > 0f } ?: clip.cropInset).coerceIn(0f, 0.45f)
            val right = (clip.cropRight.takeIf { it > 0f } ?: clip.cropInset).coerceIn(0f, 0.45f)
            val bottom = (clip.cropBottom.takeIf { it > 0f } ?: clip.cropInset).coerceIn(0f, 0.45f)
            effects.add(androidx.media3.effect.Crop(-1f + 2f * left, 1f - 2f * right, -1f + 2f * bottom, 1f - 2f * top))
        }
        if (clip.rotationDegrees != 0f || clip.scale != 1f) effects.add(androidx.media3.effect.ScaleAndRotateTransformation.Builder()
            .setRotationDegrees(clip.rotationDegrees).setScale(clip.scale, clip.scale).build())
        if (clip.brightness != 0f) effects.add(androidx.media3.effect.Brightness(clip.brightness.coerceIn(-1f, 1f)))
        if (clip.contrast != 0f) effects.add(androidx.media3.effect.Contrast(clip.contrast.coerceIn(-1f, 1f)))
        when (clip.filterPreset) {
            "B&W" -> effects.add(androidx.media3.effect.RgbFilter.createGrayscaleFilter())
            "Invert" -> effects.add(androidx.media3.effect.RgbFilter.createInvertedFilter())
        }
        return effects
    }

    private fun applySelectedPreviewEffects() {
        val p = player ?: return
        val effects = clipState.getOrNull(selectedClip)?.let { videoEffectsFor(it) }.orEmpty()
        // Keep the common unfiltered playback path on the platform's direct decoder surface.
        if (effects.isNotEmpty()) {
            try {
                p.setVideoEffects(effects)
                previewEffectsApplied = true
            } catch (error: Exception) {
                previewEffectsApplied = false
                playbackDiagnostic = "Preview effect unavailable: ${error.message ?: error.javaClass.simpleName}"
            }
        } else if (previewEffectsApplied) {
            try { p.setVideoEffects(emptyList()) } catch (_: Exception) { }
            previewEffectsApplied = false
        }
    }

    private fun renderClipsFromProject(): List<EditClip> {
        val imagesByUri = clipState.associateBy({ it.uri }, { it.isImage })
        return editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }.map { clip ->
            EditClip(uri = clip.sourceUri, durationMs = clip.sourceDurationMs, inMs = clip.sourceInMs, outMs = clip.sourceOutMs,
                id = clip.id.toLongOrNull() ?: clip.id.hashCode().toLong(), speed = clip.speedPoints.firstOrNull()?.multiplier ?: 1f,
                isImage = imagesByUri[clip.sourceUri] == true, rotationDegrees = clip.transform.rotationDegrees,
                brightness = clip.color.brightness, contrast = clip.color.contrast - 1f, scale = clip.transform.scaleX,
                muted = clip.muted, volume = clip.volume)
        }
    }

    /** Rebuilds the compatibility preview list from the canonical primary video track. */
    private fun syncLegacyPrimaryClipsFromProject(selectedModelId: String? = null) {
        val previous = clipState.associateBy { it.id }
        val imageFlags = clipState.associate { it.uri to it.isImage }
        val primary = editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }
        val mapped = primary.map { model ->
            val legacyId = model.id.toLongOrNull() ?: model.id.hashCode().toLong()
            val old = previous[legacyId]
            EditClip(
                uri = model.sourceUri,
                durationMs = model.sourceDurationMs,
                inMs = model.sourceInMs,
                outMs = model.sourceOutMs,
                id = legacyId,
                speed = model.speedPoints.firstOrNull()?.multiplier ?: 1f,
                isImage = old?.isImage ?: imageFlags[model.sourceUri] ?: false,
                rotationDegrees = model.transform.rotationDegrees,
                brightness = model.color.brightness,
                contrast = model.color.contrast - 1f,
                scale = model.transform.scaleX,
                muted = model.muted,
                volume = model.volume,
                cropInset = old?.cropInset ?: 0f,
                filterPreset = old?.filterPreset ?: "None",
                cropLeft = old?.cropLeft ?: 0f,
                cropTop = old?.cropTop ?: 0f,
                cropRight = old?.cropRight ?: 0f,
                cropBottom = old?.cropBottom ?: 0f
            )
        }
        clipState.clear()
        clipState.addAll(mapped)
        val selectedLegacyId = selectedModelId?.let { it.toLongOrNull() ?: it.hashCode().toLong() }
        if (selectedLegacyId != null) {
            val index = clipState.indexOfFirst { it.id == selectedLegacyId }
            if (index >= 0) selectedClip = index
        }
        selectedClip = selectedClip.coerceIn(0, (clipState.size - 1).coerceAtLeast(0))
    }

    private fun applyPrimaryTimelineEdit(updated: EditorProject, selectedModelId: String? = null, message: String) {
        editorProject = updated
        syncLegacyPrimaryClipsFromProject(selectedModelId)
        projectHistory.commit(editorProject)
        rebuildPlaylist(selectedClip, 0L)
        saveProject()
        status = message
    }

    private fun rebuildPlaylist(index: Int = selectedClip, localPositionMs: Long = 0L, autoPlay: Boolean = false) {
        val p = player ?: run {
            status = "Preview player is not ready yet"
            return
        }
        editorProject = buildProjectModel()
        val renderClips = renderClipsFromProject()
        if (renderClips.isEmpty()) {
            p.playWhenReady = false
            p.clearMediaItems()
            playbackDiagnostic = "No media loaded"
            return
        }
        val items = renderClips.map { clip ->
            val builder = MediaItem.Builder().setUri(Uri.parse(clip.uri))
            if (clip.isImage) {
                builder.setImageDurationMs((clip.outMs - clip.inMs).coerceAtLeast(250L))
            } else {
                val clipping = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.inMs)
                    .setEndPositionMs(clip.outMs)
                    .build()
                builder.setClippingConfiguration(clipping)
            }
            builder.build()
        }
        val target = index.coerceIn(0, items.lastIndex)
        val effects = videoEffectsFor(renderClips[target])
        if (effects.isNotEmpty()) {
            try { p.setVideoEffects(effects); previewEffectsApplied = true }
            catch (error: Exception) {
                previewEffectsApplied = false
                playbackDiagnostic = "Preview effect unavailable: ${error.message ?: error.javaClass.simpleName}"
            }
        }
        p.volume = if (renderClips[target].muted) 0f else renderClips[target].volume
        p.playWhenReady = false
        p.setMediaItems(items, target, localPositionMs.coerceIn(0L, (renderClips[target].outMs - renderClips[target].inMs).coerceAtLeast(0L)))
        p.prepare()
        p.playWhenReady = autoPlay
        if (autoPlay) p.play() else p.pause()
        playbackDiagnostic = "Preparing ${items.size} clip(s)"
    }

    private fun seekTimeline(positionMs: Long) {
        if (clipState.isEmpty()) return
        val target = TimelinePlaybackMapper.locate(editorProject, positionMs)
        val p = player ?: return
        when {
            target.clipIndex != null -> {
                selectedClip = target.clipIndex.coerceIn(0, clipState.lastIndex)
                p.seekTo(target.clipIndex, target.sourceOffsetMs)
                playbackDiagnostic = "Seeking preview frame"
            }
            target.isGap -> {
                val nextIndex = target.nextClipIndex
                if (nextIndex != null) {
                    selectedClip = nextIndex.coerceIn(0, clipState.lastIndex)
                    p.seekTo(nextIndex, 0L)
                    playbackDiagnostic = "Gap skipped · positioned at next clip"
                } else {
                    p.pause()
                    playbackDiagnostic = "Timeline gap"
                }
            }
            else -> {
                p.pause()
                playbackDiagnostic = "At end of primary video"
            }
        }
    }

    private fun duplicateSelectedAsPip() {
        val base = buildProjectModel()
        val source = base.videoTracks.firstOrNull()?.getOrNull(selectedClip) ?: run {
            status = "Select a video clip before adding picture-in-picture"
            return
        }
        rememberUndo()
        val pip = source.copy(
            id = java.util.UUID.randomUUID().toString(),
            transform = source.transform.copy(x = 0.62f, y = -0.62f, scaleX = 0.34f, scaleY = 0.34f, opacity = 1f)
        )
        editorProject = TimelineEngine.insertVideo(base, pip, track = 1, atMs = source.timelineStartMs)
        projectHistory.commit(editorProject)
        saveProject()
        status = "Picture-in-picture layer added to Video 2"
    }

    private fun clearPipTracks() {
        var next = buildProjectModel()
        val pipIds = next.videoTracks.drop(1).flatten().map { it.id }
        if (pipIds.isEmpty()) return
        rememberUndo()
        pipIds.forEach { id -> next = TimelineEngine.deleteVideo(next, id, ripple = false) }
        editorProject = next
        projectHistory.commit(editorProject)
        saveProject()
        status = "Additional video layers removed"
    }

    private fun setSelectedTransition(kind: TransitionKind, durationMs: Long) {
        val base = buildProjectModel()
        val clip = base.videoTracks.firstOrNull()?.getOrNull(selectedClip) ?: return
        rememberUndo()
        editorProject = TimelineEngine.setTransition(base, clip.id, kind, durationMs)
        projectHistory.commit(editorProject)
        saveProject()
        status = if (kind == TransitionKind.NONE) "Transition removed" else "${kind.name.lowercase().replaceFirstChar { it.uppercase() }} transition added to export timeline"
    }

    private fun splitAtPlayhead() {
        val p = player ?: return
        val track = editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }
        val index = p.currentMediaItemIndex
        val clip = track.getOrNull(index) ?: run {
            status = "Select a clip and position the playhead inside it"
            return
        }
        val sourceOffset = p.currentPosition.coerceIn(0L, clip.sourceLengthMs)
        val localTimeline = clip.timelineOffsetForSourceOffset(sourceOffset)
        val splitAt = clip.timelineStartMs + localTimeline
        if (localTimeline < 150L || clip.timelineLengthMs - localTimeline < 150L) {
            status = "Move the playhead farther inside the clip to split"
            return
        }
        rememberUndo()
        val updated = TimelineEngine.splitVideo(editorProject, clip.id, splitAt)
        if (updated === editorProject) {
            status = "The playhead is not inside a splittable clip"
            return
        }
        val newClipId = updated.videoTracks.flatten().firstOrNull {
            it.id != clip.id && it.sourceUri == clip.sourceUri && it.timelineStartMs == splitAt
        }?.id
        applyPrimaryTimelineEdit(updated, newClipId, "Clip split at ${timeText(splitAt)}")
    }

    private fun setSelectedRotation(degrees: Float) {
        val rotation = ((degrees % 360f) + 360f) % 360f
        val target = editorProject.videoTracks.firstOrNull()?.sortedBy { it.timelineStartMs }?.getOrNull(selectedClip)
            ?: return
        if (target.transform.rotationDegrees == rotation) return
        rememberUndo()
        editorProject = TimelineEngine.setVideoTransform(
            editorProject, target.id, target.transform.copy(rotationDegrees = rotation)
        )
        projectHistory.commit(editorProject)
        syncLegacyPrimaryClipsFromProject(target.id)
        applySelectedPreviewEffects()
        saveProject()
        status = "Clip rotation set to ${rotation.toInt()}°"
    }

    private fun setSelectedClipVolume(volume: Float) {
        if (selectedClip !in clipState.indices) return
        val nextVolume = volume.coerceIn(0f, 1f)
        val current = clipState[selectedClip]
        if (current.volume == nextVolume) return
        rememberUndo()
        clipState[selectedClip] = current.copy(volume = nextVolume)
        if (!current.muted) player?.volume = nextVolume
        saveProject()
        status = "Clip audio volume updated"
    }

    private fun setSelectedMuted(muted: Boolean) {
        if (selectedClip !in clipState.indices) return
        if (clipState[selectedClip].muted == muted) return
        rememberUndo()
        clipState[selectedClip] = clipState[selectedClip].copy(muted = muted)
        player?.volume = if (muted) 0f else 1f
        saveProject()
        status = if (muted) "Original clip audio muted" else "Original clip audio enabled"
    }

    private fun addSelectedClipAudioTrack() {
        val clip = clipState.getOrNull(selectedClip) ?: return
        if (audioTrackUris.contains(clip.uri)) {
            status = "This clip audio is already on an audio track"
            return
        }
        rememberUndo()
        audioTrackUris.add(clip.uri)
        audioTrackVolumes.add(1f)
        audioTrackFadeInMs.add(0L)
        audioTrackFadeOutMs.add(0L)
        audioTrackLooping.add(false)
        clipState[selectedClip] = clip.copy(muted = true)
        player?.volume = 0f
        saveProject()
        status = "Clip audio added as a separate editable track"
    }

    private fun setSelectedCrop(inset: Float) {
        if (selectedClip !in clipState.indices) return
        val next = inset.coerceIn(0f, 0.4f)
        val current = clipState[selectedClip]
        if (current.cropInset == next) return
        rememberUndo()
        clipState[selectedClip] = current.copy(cropInset = next, cropLeft = 0f, cropTop = 0f, cropRight = 0f, cropBottom = 0f)
        applySelectedPreviewEffects()
        saveProject()
        status = "Clip crop updated"
    }

    private fun updateSelectedCropEdge(edge: String, delta: Float) {
        if (selectedClip !in clipState.indices) return
        val current = clipState[selectedClip]
        val left = if (current.cropLeft > 0f) current.cropLeft else current.cropInset
        val top = if (current.cropTop > 0f) current.cropTop else current.cropInset
        val right = if (current.cropRight > 0f) current.cropRight else current.cropInset
        val bottom = if (current.cropBottom > 0f) current.cropBottom else current.cropInset
        val updated = when (edge) {
            "left" -> current.copy(cropInset = 0f, cropLeft = (left + delta).coerceIn(0f, 0.45f), cropTop = top, cropRight = right, cropBottom = bottom)
            "top" -> current.copy(cropInset = 0f, cropLeft = left, cropTop = (top + delta).coerceIn(0f, 0.45f), cropRight = right, cropBottom = bottom)
            "right" -> current.copy(cropInset = 0f, cropLeft = left, cropTop = top, cropRight = (right + delta).coerceIn(0f, 0.45f), cropBottom = bottom)
            "bottom" -> current.copy(cropInset = 0f, cropLeft = left, cropTop = top, cropRight = right, cropBottom = (bottom + delta).coerceIn(0f, 0.45f))
            else -> current
        }
        if (updated == current) return
        clipState[selectedClip] = updated
        applySelectedPreviewEffects()
    }

    private fun setSelectedFilter(filter: String) {
        if (selectedClip !in clipState.indices) return
        val current = clipState[selectedClip]
        if (current.filterPreset == filter) return
        rememberUndo()
        clipState[selectedClip] = current.copy(filterPreset = filter)
        applySelectedPreviewEffects()
        saveProject()
        status = "Filter set to $filter"
    }

    private fun setSelectedScale(scale: Float) {
        if (selectedClip !in clipState.indices) return
        val nextScale = scale.coerceIn(0.1f, 5f)
        val current = clipState[selectedClip]
        if (current.scale == nextScale) return
        rememberUndo()
        clipState[selectedClip] = current.copy(scale = nextScale)
        applySelectedPreviewEffects()
        saveProject()
        status = "Clip zoom set to ${String.format(Locale.US, "%.2f", nextScale)}x"
    }

    private fun setSelectedColor(brightness: Float? = null, contrast: Float? = null) {
        if (selectedClip !in clipState.indices) return
        val current = clipState[selectedClip]
        val next = current.copy(
            brightness = (brightness ?: current.brightness).coerceIn(-1f, 1f),
            contrast = (contrast ?: current.contrast).coerceIn(-1f, 1f)
        )
        if (next == current) return
        rememberUndo()
        clipState[selectedClip] = next
        applySelectedPreviewEffects()
        saveProject()
        status = "Clip color adjustment updated"
    }

    private fun setSelectedSpeed(speed: Float) {
        if (selectedClip !in clipState.indices) return
        val nextSpeed = speed.coerceIn(0.25f, 4f)
        if (clipState[selectedClip].speed == nextSpeed) return
        rememberUndo()
        clipState[selectedClip] = clipState[selectedClip].copy(speed = nextSpeed)
        rebuildPlaylist(selectedClip, 0L)
        player?.setPlaybackSpeed(nextSpeed)
        saveProject()
        status = "Clip speed set to ${String.format(Locale.US, "%.2f", nextSpeed)}x"
    }

    private fun setSelectedSpeedRamp(multiplier: Float) {
        val base = buildProjectModel()
        val clip = base.videoTracks.firstOrNull()?.getOrNull(selectedClip) ?: return
        val midpoint = (clip.sourceLengthMs / 2L).coerceAtLeast(1L)
        rememberUndo()
        editorProject = TimelineEngine.setSpeedPoint(base, clip.id, midpoint, multiplier.coerceIn(0.1f, 8f))
        projectHistory.commit(editorProject)
        saveProject()
        status = "Custom speed ramp set · 1.0x to ${String.format(Locale.US, "%.2f", multiplier)}x"
    }

    private fun resetSelectedSpeedRamp() {
        val base = buildProjectModel()
        val clip = base.videoTracks.firstOrNull()?.getOrNull(selectedClip) ?: return
        rememberUndo()
        editorProject = TimelineEngine.setSpeed(base, clip.id, 1f)
        projectHistory.commit(editorProject)
        saveProject()
        rebuildPlaylist(selectedClip, 0L)
        status = "Speed curve reset to 1.0x"
    }

    private fun trimSelected(newIn: Long? = null, newOut: Long? = null) {
        val clip = editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }.getOrNull(selectedClip)
            ?: return
        val nextIn = (newIn ?: clip.sourceInMs).coerceIn(0L, clip.sourceOutMs - 100L)
        val nextOut = (newOut ?: clip.sourceOutMs).coerceIn(nextIn + 100L, clip.sourceDurationMs)
        if (nextIn == clip.sourceInMs && nextOut == clip.sourceOutMs) return
        rememberUndo()
        val updated = TimelineEngine.trimVideo(editorProject, clip.id, nextIn, nextOut)
        applyPrimaryTimelineEdit(updated, clip.id, "Trim updated · ${timeText(nextOut - nextIn)}")
    }

    private fun deleteSelected() {
        val track = editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }
        val target = track.getOrNull(selectedClip) ?: return
        rememberUndo()
        val next = track.getOrNull((selectedClip - 1).coerceAtLeast(0))?.id
        val updated = TimelineEngine.deleteVideo(editorProject, target.id, ripple = true)
        applyPrimaryTimelineEdit(updated, next, "Clip deleted · ripple edits synchronized")
    }

    private fun duplicateSelected() {
        val track = editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }
        val source = track.getOrNull(selectedClip) ?: return
        rememberUndo()
        val updated = TimelineEngine.duplicateVideo(editorProject, source.id, source.timelineEndMs)
        val duplicateId = updated.videoTracks.flatten().firstOrNull {
            it.id != source.id && it.sourceUri == source.sourceUri && it.timelineStartMs == source.timelineEndMs
        }?.id
        applyPrimaryTimelineEdit(updated, duplicateId, "Clip duplicated")
    }

    private fun moveClip(from: Int, to: Int) {
        val track = editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }
        val item = track.getOrNull(from) ?: return
        if (to !in track.indices || from == to) return
        rememberUndo()
        val updated = TimelineEngine.reorderVideo(editorProject, item.id, to)
        applyPrimaryTimelineEdit(updated, item.id, "Timeline order updated")
    }

    private fun moveSelected(delta: Int) = moveClip(selectedClip, selectedClip + delta)

    private fun undo() {
        if (undoStates.isEmpty()) return
        redoStates.addLast(captureEditorSnapshot())
        val prior = undoStates.removeLast()
        applyEditorSnapshot(prior)
        status = "Undo"
    }

    private fun redo() {
        if (redoStates.isEmpty()) return
        undoStates.addLast(captureEditorSnapshot())
        val next = redoStates.removeLast()
        applyEditorSnapshot(next)
        status = "Redo"
    }

    /** Reconcile legacy screen controls into the immutable project graph before persistence/render work. */
    private fun buildProjectModel(): EditorProject {
        var cursor = 0L
        val existingVideos = editorProject.videoTracks.flatten().associateBy {
            it.id.toLongOrNull() ?: it.id.hashCode().toLong()
        }
        val primaryVideo = clipState.map { clip ->
            val existing = existingVideos[clip.id]
            val speedPoints = if (existing?.speedPoints?.firstOrNull()?.multiplier == clip.speed) {
                existing.speedPoints
            } else listOf(SpeedPoint(0L, clip.speed.coerceIn(0.1f, 8f)))
            val model = VideoClip(
                id = existing?.id ?: clip.id.toString(),
                sourceUri = clip.uri, sourceDurationMs = clip.durationMs,
                sourceInMs = clip.inMs, sourceOutMs = clip.outMs,
                timelineStartMs = existing?.timelineStartMs ?: cursor,
                volume = clip.volume, muted = clip.muted,
                transform = (existing?.transform ?: Transform2D()).copy(
                    scaleX = clip.scale, scaleY = clip.scale, rotationDegrees = clip.rotationDegrees
                ),
                color = (existing?.color ?: ColorAdjustments()).copy(
                    brightness = clip.brightness,
                    contrast = (1f + clip.contrast).coerceAtLeast(0.01f)
                ),
                speedPoints = speedPoints,
                opacityKeyframes = existing?.opacityKeyframes.orEmpty(),
                positionXKeyframes = existing?.positionXKeyframes.orEmpty(),
                positionYKeyframes = existing?.positionYKeyframes.orEmpty(),
                scaleKeyframes = existing?.scaleKeyframes.orEmpty(),
                rotationKeyframes = existing?.rotationKeyframes.orEmpty(),
                reverse = existing?.reverse ?: false,
                transitionOut = existing?.transitionOut ?: TransitionKind.NONE,
                transitionDurationMs = existing?.transitionDurationMs ?: 500L
            )
            cursor = maxOf(cursor, model.timelineEndMs)
            model
        }
        val videoTracks = listOf(primaryVideo) + editorProject.videoTracks.drop(1)
        val existingAudio = editorProject.audioTracks.firstOrNull().orEmpty().associateBy { it.sourceUri }
        val primaryAudio = audioTrackUris.mapIndexed { index, uri ->
            val existing = existingAudio[uri]
            val duration = existing?.sourceDurationMs ?: try { durationOf(Uri.parse(uri)) } catch (_: Exception) { 1L }
            AudioClip(
                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                sourceUri = uri, sourceDurationMs = duration,
                sourceInMs = existing?.sourceInMs ?: 0L,
                sourceOutMs = existing?.sourceOutMs ?: duration,
                timelineStartMs = existing?.timelineStartMs ?: 0L,
                volume = audioTrackVolumes.getOrNull(index) ?: existing?.volume ?: 1f,
                muted = existing?.muted ?: false,
                fadeInMs = audioTrackFadeInMs.getOrNull(index) ?: existing?.fadeInMs ?: 0L,
                fadeOutMs = audioTrackFadeOutMs.getOrNull(index) ?: existing?.fadeOutMs ?: 0L,
                volumeKeyframes = existing?.volumeKeyframes.orEmpty()
            )
        }
        val audioTracks = if (primaryAudio.isEmpty()) editorProject.audioTracks.drop(1)
            else listOf(primaryAudio) + editorProject.audioTracks.drop(1)
        val textLayers = if (overlayText.isBlank()) editorProject.textLayers
            else {
                val existing = editorProject.textLayers.firstOrNull { it.text == overlayText }
                val updated = TextLayer(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    text = overlayText,
                    timelineStartMs = existing?.timelineStartMs ?: 0L,
                    durationMs = (existing?.durationMs ?: maxOf(cursor, 1L)).coerceAtLeast(1L),
                    fontSizeSp = overlayTextSizeSp,
                    colorArgb = overlayTextColor,
                    transform = existing?.transform ?: Transform2D(),
                    opacityKeyframes = existing?.opacityKeyframes.orEmpty()
                )
                listOf(updated) + editorProject.textLayers.filterNot { it.id == existing?.id }
            }
        val overlayLayers = overlayImageUri?.let { uri ->
            val existing = editorProject.overlayLayers.firstOrNull { it.sourceUri == uri }
            val updated = existing?.copy(transform = existing.transform.copy(
                scaleX = overlayScale, scaleY = overlayScale, opacity = overlayAlpha
            )) ?: OverlayLayer(
                sourceUri = uri, timelineStartMs = 0L, durationMs = maxOf(cursor, 1L),
                transform = Transform2D(scaleX = overlayScale, scaleY = overlayScale, opacity = overlayAlpha)
            )
            listOf(updated) + editorProject.overlayLayers.filterNot { it.id == existing?.id }
        } ?: editorProject.overlayLayers
        val ratio = when (canvasRatio) {
            "16:9" -> ProjectAspectRatio.LANDSCAPE_16_9
            "9:16" -> ProjectAspectRatio.PORTRAIT_9_16
            "1:1" -> ProjectAspectRatio.SQUARE_1_1
            "4:5" -> ProjectAspectRatio.PORTRAIT_4_5
            "4:3" -> ProjectAspectRatio.CLASSIC_4_3
            else -> ProjectAspectRatio.ORIGINAL
        }
        return editorProject.copy(
            id = projectId, name = projectName, videoTracks = videoTracks,
            audioTracks = audioTracks, textLayers = textLayers, overlayLayers = overlayLayers,
            aspectRatio = ratio, playheadMs = editorProject.playheadMs.coerceAtMost(maxOf(cursor, 0L)),
            exportSettings = ExportSettings(
                resolution = if (exportHeight <= 720) ExportResolution.HD_720 else ExportResolution.FULL_HD_1080,
                frameRate = exportFps, codec = ExportCodec.H264
            )
        ).touch()
    }

    private fun commitProjectModel() {
        editorProject = buildProjectModel()
        projectHistory.commit(editorProject)
    }

    private fun saveProject() {
        commitProjectModel()
        val json = JSONArray()
        clipState.forEach { clip ->
            json.put(JSONObject().put("uri", clip.uri).put("duration", clip.durationMs)
                .put("in", clip.inMs).put("out", clip.outMs).put("speed", clip.speed).put("id", clip.id).put("image", clip.isImage).put("rotation", clip.rotationDegrees).put("brightness", clip.brightness).put("contrast", clip.contrast).put("scale", clip.scale).put("muted", clip.muted).put("clip_volume", clip.volume).put("crop_inset", clip.cropInset).put("crop_left", clip.cropLeft).put("crop_top", clip.cropTop).put("crop_right", clip.cropRight).put("crop_bottom", clip.cropBottom).put("filter", clip.filterPreset))
        }
        val preferences = getSharedPreferences("proeditstudio_project", MODE_PRIVATE)
        val snapshot = JSONObject()
            .put("id", projectId)
            .put("name", projectName)
            .put("editor_model", EditorProjectCodec.encode(editorProject))
            .put("clips", json.toString())
            .put("audio_uris", JSONArray(audioTrackUris).toString())
            .put("audio_volumes", JSONArray(audioTrackVolumes).toString())
            .put("audio_fade_in", JSONArray(audioTrackFadeInMs).toString())
            .put("audio_fade_out", JSONArray(audioTrackFadeOutMs).toString())
            .put("audio_looping", JSONArray(audioTrackLooping).toString())
            .put("canvas_ratio", canvasRatio)
            .put("overlay_text", overlayText)
            .put("overlay_image_uri", overlayImageUri)
            .put("overlay_scale", overlayScale)
            .put("overlay_alpha", overlayAlpha)
            .put("text_size", overlayTextSizeSp)
            .put("text_color", overlayTextColor)
            .put("export_height", exportHeight)
            .put("export_fps", exportFps)
        val oldProjects = JSONArray(preferences.getString("projects", "[]") ?: "[]")
        val updatedProjects = JSONArray()
        var replaced = false
        for (i in 0 until oldProjects.length()) {
            val item = oldProjects.optJSONObject(i) ?: continue
            if (item.optString("id") == projectId) {
                updatedProjects.put(snapshot)
                replaced = true
            } else updatedProjects.put(item)
        }
        if (!replaced) updatedProjects.put(snapshot)
        preferences.edit()
            .putString("clips", json.toString())
            .putString("audio_uris", JSONArray(audioTrackUris).toString())
            .putString("audio_volumes", JSONArray(audioTrackVolumes).toString())
            .putString("audio_fade_in", JSONArray(audioTrackFadeInMs).toString())
            .putString("audio_fade_out", JSONArray(audioTrackFadeOutMs).toString())
            .putString("audio_looping", JSONArray(audioTrackLooping).toString())
            .putString("audio_uri", audioTrackUris.firstOrNull())
            .putString("canvas_ratio", canvasRatio)
            .putString("overlay_text", overlayText)
            .putString("overlay_image_uri", overlayImageUri)
            .putFloat("overlay_scale", overlayScale)
            .putFloat("overlay_alpha", overlayAlpha)
            .putFloat("text_size", overlayTextSizeSp)
            .putInt("text_color", overlayTextColor)
            .putInt("export_height", exportHeight)
            .putInt("export_fps", exportFps)
            .putString("active_project_id", projectId)
            .putString("projects", updatedProjects.toString())
            .apply()
    }

    private fun restoreProject() {
        val preferences = getSharedPreferences("proeditstudio_project", MODE_PRIVATE)
        val activeId = preferences.getString("active_project_id", null)
        if (!activeId.isNullOrBlank()) {
            val projects = JSONArray(preferences.getString("projects", "[]") ?: "[]")
            for (i in 0 until projects.length()) {
                val snapshot = projects.optJSONObject(i) ?: continue
                if (snapshot.optString("id") == activeId) {
                    restoreProjectSnapshot(snapshot)
                    return
                }
            }
        }
        audioTrackUris.clear()
        val savedAudio = preferences.getString("audio_uris", null)
        if (savedAudio != null) {
            try {
                val saved = JSONArray(savedAudio)
                for (i in 0 until saved.length()) {
                    val uri = saved.optString(i)
                    if (uri.isNotBlank() && !audioTrackUris.contains(uri)) audioTrackUris.add(uri)
                }
            } catch (_: Exception) { }
        } else {
            preferences.getString("audio_uri", null)?.let { audioTrackUris.add(it) }
        }
        val savedVolumes = preferences.getString("audio_volumes", null)
        if (savedVolumes != null) {
            try {
                val values = JSONArray(savedVolumes)
                for (i in 0 until values.length()) audioTrackVolumes.add(values.optDouble(i, 1.0).toFloat().coerceIn(0f, 1f))
            } catch (_: Exception) { audioTrackVolumes.clear() }
        }
        while (audioTrackVolumes.size < audioTrackUris.size) audioTrackVolumes.add(1f)
        audioTrackFadeInMs.clear()
        audioTrackFadeOutMs.clear()
        val fadesIn = JSONArray(preferences.getString("audio_fade_in", "[]") ?: "[]")
        val fadesOut = JSONArray(preferences.getString("audio_fade_out", "[]") ?: "[]")
        for (i in 0 until fadesIn.length()) audioTrackFadeInMs.add(fadesIn.optLong(i, 0L).coerceIn(0L, 10_000L))
        for (i in 0 until fadesOut.length()) audioTrackFadeOutMs.add(fadesOut.optLong(i, 0L).coerceIn(0L, 10_000L))
        while (audioTrackFadeInMs.size < audioTrackUris.size) audioTrackFadeInMs.add(0L)
        while (audioTrackFadeOutMs.size < audioTrackUris.size) audioTrackFadeOutMs.add(0L)
        audioTrackLooping.clear()
        val looping = JSONArray(preferences.getString("audio_looping", "[]") ?: "[]")
        for (i in 0 until looping.length()) audioTrackLooping.add(looping.optBoolean(i, true))
        while (audioTrackLooping.size < audioTrackUris.size) audioTrackLooping.add(true)
        overlayText = preferences.getString("overlay_text", "") ?: ""
        restoreOverlayImage(preferences.getString("overlay_image_uri", null))
        overlayScale = preferences.getFloat("overlay_scale", 0.28f).coerceIn(0.1f, 0.8f)
        overlayAlpha = preferences.getFloat("overlay_alpha", 1f).coerceIn(0.1f, 1f)
        overlayTextSizeSp = preferences.getFloat("text_size", 28f).coerceIn(12f, 72f)
        overlayTextColor = preferences.getInt("text_color", android.graphics.Color.WHITE)
        canvasRatio = preferences.getString("canvas_ratio", "Original") ?: "Original"
        exportHeight = preferences.getInt("export_height", 1080).coerceIn(720, 1080)
        exportFps = preferences.getInt("export_fps", 30).coerceIn(24, 60)
        val raw = preferences.getString("clips", null) ?: return
        try {
            val json = JSONArray(raw)
            for (i in 0 until json.length()) {
                val item = json.getJSONObject(i)
                val uri = item.getString("uri")
                clipState.add(EditClip(uri, item.getLong("duration"), item.getLong("in"), item.getLong("out"), item.optLong("id", System.nanoTime()), item.optDouble("speed", 1.0).toFloat().coerceIn(0.25f, 4f), item.optBoolean("image", false), item.optDouble("rotation", 0.0).toFloat(),
                item.optDouble("brightness", 0.0).toFloat(), item.optDouble("contrast", 0.0).toFloat(), item.optDouble("scale", 1.0).toFloat().coerceIn(0.5f, 2.5f), item.optBoolean("muted", false), item.optDouble("clip_volume", 1.0).toFloat().coerceIn(0f, 1f), item.optDouble("crop_inset", 0.0).toFloat().coerceIn(0f, 0.4f), item.optString("filter", "None"),
                item.optDouble("crop_left", 0.0).toFloat().coerceIn(0f, 0.45f), item.optDouble("crop_top", 0.0).toFloat().coerceIn(0f, 0.45f),
                item.optDouble("crop_right", 0.0).toFloat().coerceIn(0f, 0.45f), item.optDouble("crop_bottom", 0.0).toFloat().coerceIn(0f, 0.45f)))
            }
            status = if (clipState.isEmpty()) "Import videos to start a project" else "Project restored · ${clipState.size} clips"
        } catch (_: Exception) {
            clipState.clear()
            status = "Previous project could not be restored"
        }
    }

    private fun refreshProjectList() {
        val preferences = getSharedPreferences("proeditstudio_project", MODE_PRIVATE)
        val projects = JSONArray(preferences.getString("projects", "[]") ?: "[]")
        savedProjects = (0 until projects.length()).mapNotNull { index ->
            projects.optJSONObject(index)?.let { it.optString("id") to it.optString("name", "Untitled project") }
        }.reversed()
    }

    private fun restoreProjectSnapshot(snapshot: JSONObject) {
        snapshot.optString("editor_model").takeIf { it.isNotBlank() }?.let { raw ->
            try {
                editorProject = EditorProjectCodec.decode(raw)
                projectHistory = ProjectHistory(editorProject)
            } catch (_: Exception) { status = "Project model migration required" }
        }
        projectId = snapshot.optString("id", java.util.UUID.randomUUID().toString())
        projectName = snapshot.optString("name", "Untitled project")
        clipState.clear()
        val clips = JSONArray(snapshot.optString("clips", "[]"))
        for (i in 0 until clips.length()) {
            val item = clips.getJSONObject(i)
            clipState.add(EditClip(
                item.getString("uri"), item.getLong("duration"), item.getLong("in"), item.getLong("out"),
                item.optLong("id", System.nanoTime()),
                item.optDouble("speed", 1.0).toFloat().coerceIn(0.25f, 4f),
                item.optBoolean("image", false), item.optDouble("rotation", 0.0).toFloat(),
                item.optDouble("brightness", 0.0).toFloat(), item.optDouble("contrast", 0.0).toFloat(),
                item.optDouble("scale", 1.0).toFloat().coerceIn(0.5f, 2.5f),
                item.optBoolean("muted", false),
                item.optDouble("clip_volume", 1.0).toFloat().coerceIn(0f, 1f),
                item.optDouble("crop_inset", 0.0).toFloat().coerceIn(0f, 0.4f),
                item.optString("filter", "None")
            ))
        }
        audioTrackUris.clear()
        val uris = JSONArray(snapshot.optString("audio_uris", "[]"))
        for (i in 0 until uris.length()) audioTrackUris.add(uris.optString(i))
        audioTrackVolumes.clear()
        val volumes = JSONArray(snapshot.optString("audio_volumes", "[]"))
        for (i in 0 until volumes.length()) audioTrackVolumes.add(volumes.optDouble(i, 1.0).toFloat().coerceIn(0f, 1f))
        while (audioTrackVolumes.size < audioTrackUris.size) audioTrackVolumes.add(1f)
        audioTrackFadeInMs.clear()
        audioTrackFadeOutMs.clear()
        val fadesIn = JSONArray(snapshot.optString("audio_fade_in", "[]"))
        val fadesOut = JSONArray(snapshot.optString("audio_fade_out", "[]"))
        for (i in 0 until fadesIn.length()) audioTrackFadeInMs.add(fadesIn.optLong(i, 0L).coerceIn(0L, 10_000L))
        for (i in 0 until fadesOut.length()) audioTrackFadeOutMs.add(fadesOut.optLong(i, 0L).coerceIn(0L, 10_000L))
        while (audioTrackFadeInMs.size < audioTrackUris.size) audioTrackFadeInMs.add(0L)
        while (audioTrackFadeOutMs.size < audioTrackUris.size) audioTrackFadeOutMs.add(0L)
        audioTrackLooping.clear()
        val looping = JSONArray(snapshot.optString("audio_looping", "[]"))
        for (i in 0 until looping.length()) audioTrackLooping.add(looping.optBoolean(i, true))
        while (audioTrackLooping.size < audioTrackUris.size) audioTrackLooping.add(true)
        canvasRatio = snapshot.optString("canvas_ratio", "Original")
        overlayText = snapshot.optString("overlay_text", "")
        restoreOverlayImage(snapshot.optString("overlay_image_uri", null))
        overlayScale = snapshot.optDouble("overlay_scale", 0.28).toFloat().coerceIn(0.1f, 0.8f)
        overlayAlpha = snapshot.optDouble("overlay_alpha", 1.0).toFloat().coerceIn(0.1f, 1f)
        overlayTextSizeSp = snapshot.optDouble("text_size", 28.0).toFloat().coerceIn(12f, 72f)
        overlayTextColor = snapshot.optInt("text_color", android.graphics.Color.WHITE)
        exportHeight = snapshot.optInt("export_height", 1080).coerceIn(720, 1080)
        exportFps = snapshot.optInt("export_fps", 30).coerceIn(24, 60)
        selectedClip = 0
        undoStates.clear()
        redoStates.clear()
        projectHistory = ProjectHistory(editorProject)
        saveProject()
        rebuildPlaylist(0, 0L)
        status = "Project opened · $projectName"
    }

    private fun openProjectManager() {
        saveProject()
        refreshProjectList()
        projectNameDraft = projectName
        showProjectManager = true
    }

    private fun createNewProject() {
        saveProject()
        projectId = java.util.UUID.randomUUID().toString()
        projectName = "Untitled project"
        projectNameDraft = projectName
        clipState.clear()
        audioTrackUris.clear()
        audioTrackVolumes.clear()
        audioTrackFadeInMs.clear()
        audioTrackFadeOutMs.clear()
        audioTrackLooping.clear()
        overlayText = ""
        restoreOverlayImage(null)
        overlayScale = 0.28f
        overlayAlpha = 1f
        canvasRatio = "Original"
        exportHeight = 1080
        exportFps = 30
        selectedClip = 0
        undoStates.clear()
        redoStates.clear()
        player?.clearMediaItems()
        saveProject()
        refreshProjectList()
        status = "New project created"
    }

    private fun deleteProjectById(id: String) {
        if (id == projectId) {
            status = "Open another project before deleting the active project"
            return
        }
        val preferences = getSharedPreferences("proeditstudio_project", MODE_PRIVATE)
        val projects = JSONArray(preferences.getString("projects", "[]") ?: "[]")
        val remaining = JSONArray()
        for (i in 0 until projects.length()) {
            val snapshot = projects.optJSONObject(i) ?: continue
            if (snapshot.optString("id") != id) remaining.put(snapshot)
        }
        preferences.edit().putString("projects", remaining.toString()).apply()
        refreshProjectList()
        status = "Project deleted"
    }

    private fun openProjectById(id: String) {
        val preferences = getSharedPreferences("proeditstudio_project", MODE_PRIVATE)
        val projects = JSONArray(preferences.getString("projects", "[]") ?: "[]")
        for (i in 0 until projects.length()) {
            val snapshot = projects.optJSONObject(i) ?: continue
            if (snapshot.optString("id") == id) {
                restoreProjectSnapshot(snapshot)
                return
            }
        }
        status = "Project could not be opened"
    }

    private fun startVoiceover() {
        if (isRecordingVoiceover) return
        val output = File(filesDir, "voiceover_${System.currentTimeMillis()}.m4a")
        try {
            val recorder = MediaRecorder()
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioEncodingBitRate(128_000)
            recorder.setAudioSamplingRate(44_100)
            recorder.setOutputFile(output.absolutePath)
            recorder.prepare()
            recorder.start()
            voiceRecorder = recorder
            voiceoverFile = output
            isRecordingVoiceover = true
            status = "Recording voiceover…"
        } catch (error: Exception) {
            try { voiceRecorder?.release() } catch (_: Exception) { }
            voiceRecorder = null
            output.delete()
            status = "Could not start voiceover: ${error.message}"
        }
    }

    private fun stopVoiceover() {
        val recorder = voiceRecorder ?: return
        try {
            recorder.stop()
            status = "Voiceover recorded"
        } catch (error: Exception) {
            status = "Voiceover recording was too short or failed"
        } finally {
            try { recorder.release() } catch (_: Exception) { }
            voiceRecorder = null
            isRecordingVoiceover = false
        }
        val output = voiceoverFile
        voiceoverFile = null
        if (output != null && output.exists() && output.length() > 1_000L) {
            val uri = Uri.fromFile(output).toString()
            rememberUndo()
            audioTrackUris.add(uri)
            audioTrackVolumes.add(1f)
            audioTrackFadeInMs.add(0L)
            audioTrackFadeOutMs.add(0L)
            audioTrackLooping.add(false)
            saveProject()
            status = "Voiceover added as a new audio track"
        } else output?.delete()
    }

    private fun cancelExport() {
        val transformer = activeTransformer ?: return
        try {
            transformer.cancel()
        } catch (_: Exception) { }
        activeExportFile?.delete()
        activeTransformer = null
        activeExportFile = null
        exporting = false
        exportProgress = 0f
        status = "Export cancelled"
    }

    private fun hasAudioTrack(uri: String): Boolean {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, Uri.parse(uri))
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        } catch (_: Exception) {
            false
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun createAudioProcessors(
        gain: Float,
        fadeInMs: Long = 0L,
        fadeOutMs: Long = 0L,
        sourceDurationMs: Long = 0L
    ): List<androidx.media3.common.audio.AudioProcessor> {
        val gainBuilder = androidx.media3.common.audio.DefaultGainProvider.Builder(gain.coerceIn(0f, 1f))
        if (fadeInMs > 0L) gainBuilder.addFadeAt(0L, fadeInMs * 1_000L, androidx.media3.common.audio.DefaultGainProvider.FADE_IN_LINEAR)
        if (fadeOutMs > 0L && sourceDurationMs > 0L) {
            val fadeStartUs = (sourceDurationMs - fadeOutMs).coerceAtLeast(0L) * 1_000L
            gainBuilder.addFadeAt(fadeStartUs, fadeOutMs * 1_000L, androidx.media3.common.audio.DefaultGainProvider.FADE_OUT_LINEAR)
        }
        val channelMixer = androidx.media3.common.audio.ChannelMixingAudioProcessor().apply {
            for (inputChannels in 1..6) {
                putChannelMixingMatrix(androidx.media3.common.audio.ChannelMixingMatrix.createForConstantPower(inputChannels, 2))
            }
        }
        return listOf(
            androidx.media3.common.audio.ToInt16PcmAudioProcessor(),
            channelMixer,
            androidx.media3.common.audio.GainProcessor(gainBuilder.build())
        )
    }

    private fun createTextOverlayFile(layer: TextLayer): File {
        val width = 1920
        val height = 1080
        val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val textPaint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = layer.colorArgb
            textSize = (layer.fontSizeSp * resources.displayMetrics.scaledDensity).coerceIn(12f, 180f)
            typeface = android.graphics.Typeface.create(layer.fontFamily, android.graphics.Typeface.BOLD)
        }
        val maxTextWidth = (width * 0.88f).toInt()
        val layout = android.text.StaticLayout.Builder.obtain(
            layer.text, 0, layer.text.length, textPaint, maxTextWidth
        ).setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
        canvas.save()
        canvas.translate((width - maxTextWidth) / 2f, (height - layout.height) / 2f)
        if (layer.backgroundArgb != null) {
            val background = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = layer.backgroundArgb
            }
            canvas.drawRoundRect(0f, 0f, maxTextWidth.toFloat(), layout.height.toFloat(), 14f, 14f, background)
        }
        layout.draw(canvas)
        canvas.restore()
        val file = File(cacheDir, "text_layer_${layer.id.hashCode()}.png")
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file
    }

    private fun buildProjectComposition(): Composition {
        val project = buildProjectModel()
        editorProject = project
        val sequences = mutableListOf<EditedMediaItemSequence>()
        val visualInputs = mutableListOf<CompositionVisualInput>()

        fun addVisual(input: CompositionVisualInput, item: EditedMediaItem, startMs: Long) {
            val builder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO))
            if (startMs > 0L) builder.addGap(startMs * 1_000L)
            builder.addItem(item)
            sequences.add(builder.build())
            visualInputs.add(input)
        }

        // Foreground assets are inserted first because Media3's default compositor draws
        // earlier registered inputs above later inputs.
        project.overlayLayers.forEach { layer ->
            val mediaItem = MediaItem.Builder().setUri(Uri.parse(layer.sourceUri))
                .setImageDurationMs(layer.durationMs.coerceAtLeast(1L)).build()
            addVisual(
                CompositionVisualInput(overlayLayer = layer),
                EditedMediaItem.Builder(mediaItem).setRemoveAudio(true).setFrameRate(exportFps).build(),
                layer.timelineStartMs
            )
        }
        project.textLayers.forEach { layer ->
            val textFile = createTextOverlayFile(layer)
            val mediaItem = MediaItem.Builder().setUri(Uri.fromFile(textFile))
                .setImageDurationMs(layer.durationMs.coerceAtLeast(1L)).build()
            addVisual(
                CompositionVisualInput(textLayer = layer),
                EditedMediaItem.Builder(mediaItem).setRemoveAudio(true).setFrameRate(exportFps).build(),
                layer.timelineStartMs
            )
        }

        val imageUris = clipState.filter { it.isImage }.map { it.uri }.toSet()
        project.videoTracks.indices.reversed().forEach { trackIndex ->
            project.videoTracks[trackIndex].sortedBy { it.timelineStartMs }.forEach { clip ->
                val mediaBuilder = MediaItem.Builder().setUri(Uri.parse(clip.sourceUri))
                if (clip.sourceUri in imageUris) {
                    mediaBuilder.setImageDurationMs(clip.timelineLengthMs.coerceAtLeast(250L))
                } else {
                    mediaBuilder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.sourceInMs)
                            .setEndPositionMs(clip.sourceOutMs)
                            .build()
                    )
                }
                val legacy = clipState.firstOrNull {
                    it.id == (clip.id.toLongOrNull() ?: clip.id.hashCode().toLong())
                }
                val effects = mutableListOf<androidx.media3.common.Effect>()
                legacy?.let { old ->
                    if (old.cropInset > 0f || old.cropLeft > 0f || old.cropTop > 0f || old.cropRight > 0f || old.cropBottom > 0f) {
                        val left = (old.cropLeft.takeIf { it > 0f } ?: old.cropInset).coerceIn(0f, 0.45f)
                        val top = (old.cropTop.takeIf { it > 0f } ?: old.cropInset).coerceIn(0f, 0.45f)
                        val right = (old.cropRight.takeIf { it > 0f } ?: old.cropInset).coerceIn(0f, 0.45f)
                        val bottom = (old.cropBottom.takeIf { it > 0f } ?: old.cropInset).coerceIn(0f, 0.45f)
                        effects.add(androidx.media3.effect.Crop(-1f + 2f * left, 1f - 2f * right, -1f + 2f * bottom, 1f - 2f * top))
                    }
                    if (old.brightness != 0f) effects.add(androidx.media3.effect.Brightness(old.brightness.coerceIn(-1f, 1f)))
                    if (old.contrast != 0f) effects.add(androidx.media3.effect.Contrast(old.contrast.coerceIn(-1f, 1f)))
                    when (old.filterPreset) {
                        "B&W" -> effects.add(androidx.media3.effect.RgbFilter.createGrayscaleFilter())
                        "Invert" -> effects.add(androidx.media3.effect.RgbFilter.createInvertedFilter())
                    }
                }
                effects.add(androidx.media3.effect.Presentation.createForHeight(exportHeight))
                val ratio = when (canvasRatio) {
                    "16:9" -> 16f / 9f
                    "9:16" -> 9f / 16f
                    "1:1" -> 1f
                    "4:5" -> 4f / 5f
                    "4:3" -> 4f / 3f
                    else -> 0f
                }
                if (ratio > 0f) effects.add(androidx.media3.effect.Presentation.createForAspectRatio(
                    ratio, androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                ))
                val speedProvider = object : SpeedProvider {
                    override fun getSpeed(presentationTimeUs: Long): Float {
                        val localMs = presentationTimeUs / 1_000L
                        return clip.speedPoints.lastOrNull { it.timeMs <= localMs }?.multiplier
                            ?.coerceIn(0.1f, 8f)
                            ?: clip.speedPoints.firstOrNull()?.multiplier ?: 1f
                    }
                    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long =
                        clip.speedPoints.firstOrNull { it.timeMs * 1_000L > timeUs }?.timeMs?.times(1_000L) ?: C.TIME_UNSET
                }
                val edited = EditedMediaItem.Builder(mediaBuilder.build())
                     .setRemoveAudio(true)
                    .setFrameRate(exportFps)
                    .setSpeed(speedProvider)
                    .setEffects(androidx.media3.transformer.Effects(emptyList(), effects))
                    .build()
                addVisual(CompositionVisualInput(videoClip = clip, trackIndex = trackIndex), edited, clip.timelineStartMs)
            }
        }

        // Original clip audio remains independently mixed and follows its source clip's timeline.
        project.videoTracks.flatten().forEach { clip ->
            if (!clip.muted && clip.volume > 0f && clip.sourceUri !in imageUris && hasAudioTrack(clip.sourceUri)) {
                val source = MediaItem.Builder().setUri(Uri.parse(clip.sourceUri))
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.sourceInMs).setEndPositionMs(clip.sourceOutMs).build()).build()
                val audioSpeedProvider = object : SpeedProvider {
                    override fun getSpeed(presentationTimeUs: Long): Float =
                        clip.speedAtSourceOffset(presentationTimeUs / 1_000L).coerceIn(0.1f, 8f)
                    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long =
                        clip.speedPoints.firstOrNull { it.timeMs * 1_000L > timeUs }
                            ?.timeMs?.times(1_000L) ?: C.TIME_UNSET
                }
                val audioItem = EditedMediaItem.Builder(source).setRemoveVideo(true)
                    .setSpeed(audioSpeedProvider)
                    .setEffects(androidx.media3.transformer.Effects(createAudioProcessors(clip.volume), emptyList()))
                    .build()
                val builder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
                if (clip.timelineStartMs > 0L) builder.addGap(clip.timelineStartMs * 1_000L)
                builder.addItem(audioItem)
                sequences.add(builder.build())
            }
        }

        project.audioTracks.flatten().forEachIndexed { index, clip ->
            if (clip.muted || clip.sourceLengthMs <= 0L) return@forEachIndexed
            val gainSegments = TimelineRenderPlanner.audioGainSegments(clip)
            if (gainSegments.isEmpty()) return@forEachIndexed
            val builder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            if (clip.timelineStartMs > 0L) builder.addGap(clip.timelineStartMs * 1_000L)
            gainSegments.forEach { segment ->
                val source = MediaItem.Builder().setUri(Uri.parse(clip.sourceUri))
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(segment.sourceInMs)
                        .setEndPositionMs(segment.sourceOutMs)
                        .build()).build()
                val audioItem = EditedMediaItem.Builder(source).setRemoveVideo(true)
                    .setEffects(androidx.media3.transformer.Effects(
                        createAudioProcessors(segment.gain.coerceIn(0f, 1f)), emptyList()
                    )).build()
                builder.addItem(audioItem)
            }
            val looping = audioTrackLooping.getOrNull(index) == true
            sequences.add(builder.build().buildUpon().setIsLooping(looping).build())
        }

        val compositorSettings = object : androidx.media3.common.VideoCompositorSettings {
            override fun getOutputSize(inputSizes: MutableList<androidx.media3.common.util.Size>): androidx.media3.common.util.Size {
                val baseIndex = visualInputs.indexOfLast { input -> input.videoClip != null && input.trackIndex == 0 }
                val source = inputSizes.getOrNull(baseIndex) ?: inputSizes.lastOrNull()
                    ?: androidx.media3.common.util.Size(exportHeight * 16 / 9, exportHeight)
                val ratio = when (canvasRatio) {
                    "16:9" -> 16f / 9f
                    "9:16" -> 9f / 16f
                    "1:1" -> 1f
                    "4:5" -> 4f / 5f
                    "4:3" -> 4f / 3f
                    else -> source.width.toFloat() / source.height.coerceAtLeast(1)
                }
                val evenHeight = exportHeight.coerceAtLeast(2).let { if (it % 2 == 0) it else it - 1 }
                val rawWidth = (evenHeight * ratio).toInt().coerceAtLeast(2)
                val evenWidth = if (rawWidth % 2 == 0) rawWidth else rawWidth + 1
                return androidx.media3.common.util.Size(evenWidth, evenHeight)
            }

            override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): androidx.media3.common.OverlaySettings {
                val input = visualInputs.getOrNull(inputId)
                    ?: return androidx.media3.effect.StaticOverlaySettings.Builder().build()
                val timeMs = presentationTimeUs / 1_000L
                var transform = Transform2D()
                var opacity = 1f
                when {
                    input.videoClip != null -> {
                        val clip = input.videoClip
                        val frame = TimelineRenderPlanner.at(project, timeMs)
                        opacity = frame.video.firstOrNull { it.clip.id == clip.id }?.opacity ?: 0f
                        transform = frame.video.firstOrNull { it.clip.id == clip.id }?.transform
                            ?: clip.transform
                    }
                    input.overlayLayer != null -> {
                        val layer = input.overlayLayer
                        val frame = TimelineRenderPlanner.at(project, timeMs)
                        opacity = frame.overlays.firstOrNull { it.layer.id == layer.id }?.opacity ?: 0f
                        transform = layer.transform
                        if (transform.x == 0f && transform.y == 0f) transform = transform.copy(x = 0.68f, y = -0.68f)
                    }
                    input.textLayer != null -> {
                        val layer = input.textLayer
                        val frame = TimelineRenderPlanner.at(project, timeMs)
                        opacity = frame.text.firstOrNull { it.layer.id == layer.id }?.opacity ?: 0f
                        transform = layer.transform
                    }
                }
                return androidx.media3.effect.StaticOverlaySettings.Builder()
                    .setScale(transform.scaleX.coerceIn(0.01f, 10f), transform.scaleY.coerceIn(0.01f, 10f))
                    .setRotationDegrees(transform.rotationDegrees)
                    .setAlphaScale(opacity.coerceIn(0f, 1f))
                    .setOverlayFrameAnchor(0f, 0f)
                    .setBackgroundFrameAnchor(transform.x.coerceIn(-1f, 1f), transform.y.coerceIn(-1f, 1f))
                    .build()
            }
        }
        return Composition.Builder(sequences).setVideoCompositorSettings(compositorSettings).build()
    }

    /** Rejects corrupt or header-only MP4s before they are published to the user's gallery. */
    private fun validateExportOutput(file: File): String? {
        if (!file.exists() || file.length() <= 0L) return "The encoder produced an empty file"
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            when {
                duration <= 0L -> "The MP4 has no readable duration"
                width <= 0 || height <= 0 -> "The MP4 has no readable video stream"
                else -> null
            }
        } catch (error: Exception) {
            "The MP4 could not be decoded for validation: ${error.message ?: error.javaClass.simpleName}"
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun exportProject() {
        if (clipState.isEmpty() || exporting) return
        editorProject = buildProjectModel()
        val project = editorProject
        if (project.videoTracks.flatten().isEmpty()) {
            status = "Add a video clip before exporting"
            return
        }
        val outputDirectory = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: cacheDir
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            status = "Export failed: cannot create output folder"
            return
        }
        val output = File(outputDirectory, "ProEditStudio_${System.currentTimeMillis()}.mp4")
        val composition = try {
            buildProjectComposition()
        } catch (error: Exception) {
            status = "Export setup failed: ${error.javaClass.simpleName}: ${error.message ?: "No detail supplied"}"
            return
        }
        exporting = true
        status = "Preparing export…"
        exportProgress = 0f
        val requestedVideoBitrate = if (exportHeight >= 1080) 8_000_000 else 5_000_000
        val transformer = Transformer.Builder(this)
            // Force a sane mobile H.264 bitrate. Device encoders can reject Media3's
            // resolution-derived default (some devices report values above 100 Mbps).
            .setVideoMimeType(androidx.media3.common.MimeTypes.VIDEO_H264)
            .setAudioMimeType(androidx.media3.common.MimeTypes.AUDIO_AAC)
            .setPortraitEncodingEnabled(true)
            .setEncoderFactory(
                androidx.media3.transformer.DefaultEncoderFactory.Builder(this)
                    .setRequestedVideoEncoderSettings(
                        androidx.media3.transformer.VideoEncoderSettings.Builder()
                            .setBitrate(requestedVideoBitrate)
                            .build()
                    )
                    .setEnableFallback(true)
                    .build()
            )
            .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                runOnUiThread {
                    try {
                        val validationError = validateExportOutput(output)
                        if (validationError != null) {
                            exporting = false
                            activeTransformer = null
                            activeExportFile = null
                            status = "Export validation failed: $validationError"
                            output.delete()
                            return@runOnUiThread
                        }
                        val values = ContentValues().apply {
                            put(MediaStore.Video.Media.DISPLAY_NAME, output.name)
                            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ProEditStudio")
                            put(MediaStore.Video.Media.IS_PENDING, 1)
                        }
                        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        if (uri != null) {
                            try {
                                val destination = contentResolver.openOutputStream(uri, "w")
                                    ?: throw IllegalStateException("Android could not open the Movies destination")
                                destination.use { stream -> output.inputStream().use { input -> input.copyTo(stream) } }
                                values.clear()
                                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                                contentResolver.update(uri, values, null, null)
                            } catch (copyError: Exception) {
                                contentResolver.delete(uri, null, null)
                                throw copyError
                            }
                        }
                        exporting = false
                        activeTransformer = null
                        activeExportFile = null
                        exportProgress = 1f
                        status = if (uri != null) "Export complete · saved to Movies/ProEditStudio" else "Export complete · saved in app storage"
                        if (uri != null) {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "video/mp4"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(share, "Share video"))
                        }
                    } catch (e: Exception) {
                        exporting = false
                        status = "Gallery save failed: ${e.message}"
                    }
                }
            }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                runOnUiThread {
                    exporting = false
                    activeTransformer = null
                    activeExportFile = null
                    status = "Export failed: ${exportException.errorCodeName} · ${exportException.message ?: "unknown error"}" +
                        (exportException.cause?.let { " · ${it.javaClass.simpleName}: ${it.message}" } ?: "")
                    output.delete()
                }
            }
        }).build()
        activeTransformer = transformer
        activeExportFile = output
        try {
            // Avoid competing decoder/encoder resource pressure on mobile devices.
            player?.pause()
            transformer.start(composition, output.absolutePath)
            status = "Exporting multi-track project…"
        } catch (e: Exception) {
            exporting = false
            activeTransformer = null
            activeExportFile = null
            status = "Could not start export: ${e.message}"
        }
    }

    @Composable
    private fun EditorScreen() {
        val context = LocalContext.current
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) addVideos(uris)
        }
        val overlayPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> setOverlayImage(uri) }
        val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startVoiceover() else status = "Microphone permission is required for voiceover"
        }
        val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
                if (!audioTrackUris.contains(uri.toString())) {
                    rememberUndo()
                    audioTrackUris.add(uri.toString())
                    audioTrackVolumes.add(1f)
                    audioTrackFadeInMs.add(0L)
                    audioTrackFadeOutMs.add(0L)
                    audioTrackLooping.add(true)
                }
                saveProject()
                status = "${audioTrackUris.size} local audio track(s) added"
            }
        }
        val exo = remember {
            ExoPlayer.Builder(context).build().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true
                )
                repeatMode = Player.REPEAT_MODE_OFF
                playWhenReady = false
                player = this
            }
        }
        val audioPlayers = remember { mutableStateListOf<ExoPlayer>() }
        LaunchedEffect(audioTrackUris.toList()) {
            audioPlayers.forEach { it.release() }
            audioPlayers.clear()
            audioTrackUris.forEach { uri ->
                try {
                    val audioPlayer = ExoPlayer.Builder(context).build()
                    audioPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(uri)))
                    audioPlayer.repeatMode = if (audioTrackLooping.getOrNull(audioPlayers.size) == true) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    audioPlayer.volume = 1f
                    audioPlayer.prepare()
                    audioPlayers.add(audioPlayer)
                } catch (_: Exception) { }
            }
        }
        DisposableEffect(exo) {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    playbackDiagnostic = when (playbackState) {
                        Player.STATE_IDLE -> "Player idle"
                        Player.STATE_BUFFERING -> "Buffering…"
                        Player.STATE_READY -> if (exo.playWhenReady) "Ready to play" else "Ready · paused"
                        Player.STATE_ENDED -> "Playback complete"
                        else -> "Player state $playbackState"
                    }
                }
                override fun onIsPlayingChanged(isPlayingNow: Boolean) {
                    if (isPlayingNow) playbackDiagnostic = "Playing"
                }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val index = exo.currentMediaItemIndex
                    if (index in clipState.indices) {
                        selectedClip = index
                        exo.volume = if (clipState[index].muted) 0f else clipState[index].volume
                        applySelectedPreviewEffects()
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    playbackDiagnostic = "Playback error ${error.errorCodeName}: ${error.message ?: "Unsupported media"}"
                    status = playbackDiagnostic
                }
            }
            exo.addListener(listener)
            onDispose {
                exo.removeListener(listener)
                audioPlayers.forEach { it.release() }
                audioPlayers.clear()
                exo.release()
                if (player === exo) player = null
            }
        }
        LaunchedEffect(clipState.size) { if (clipState.isNotEmpty() && exo.mediaItemCount == 0) rebuildPlaylist() }
        var isPlaying by remember { mutableStateOf(false) }
        var timelinePlaybackActive by remember { mutableStateOf(false) }
        var playhead by remember { mutableLongStateOf(0L) }
        LaunchedEffect(exporting) {
            while (exporting) {
                val currentTransformer = activeTransformer
                if (currentTransformer != null) {
                    try {
                        val holder = ProgressHolder()
                        if (currentTransformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                            exportProgress = (holder.progress / 100f).coerceIn(0f, 1f)
                        }
                    } catch (_: Exception) { }
                }
                delay(500L)
            }
        }
        LaunchedEffect(exo) {
            var fallbackClockStartedAt = 0L
            var fallbackClockStartPosition = 0L
            while (true) {
                // Include audio, titles and overlays after the last video frame in playback time.
                val timelineEnd = editorProject.durationMs
                val primaryEnd = editorProject.videoTracks.firstOrNull().orEmpty()
                    .maxOfOrNull { it.timelineEndMs } ?: 0L
                if (!timelinePlaybackActive) {
                    fallbackClockStartedAt = 0L
                } else if (exo.isPlaying) {
                    fallbackClockStartedAt = 0L
                } else if (exo.playbackState == Player.STATE_ENDED && playhead < timelineEnd && timelineEnd > primaryEnd) {
                    if (fallbackClockStartedAt == 0L) {
                        fallbackClockStartedAt = android.os.SystemClock.elapsedRealtime()
                        fallbackClockStartPosition = maxOf(playhead, primaryEnd)
                    }
                    val elapsed = android.os.SystemClock.elapsedRealtime() - fallbackClockStartedAt
                    playhead = (fallbackClockStartPosition + elapsed).coerceAtMost(timelineEnd)
                    if (playhead >= timelineEnd) timelinePlaybackActive = false
                }
                isPlaying = exo.isPlaying || timelinePlaybackActive
                audioPlayers.forEach { audioPlayer ->
                    val audioIndex = audioPlayers.indexOf(audioPlayer)
                    val audioClip = editorProject.audioTracks.flatten().getOrNull(audioIndex)
                    val timelineStart = audioClip?.timelineStartMs ?: 0L
                    val localTimelineMs = playhead - timelineStart
                    val sourceLength = audioClip?.sourceLengthMs ?: audioPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
                    val looping = audioTrackLooping.getOrNull(audioIndex) == true
                    if (timelinePlaybackActive && localTimelineMs >= 0L &&
                        (sourceLength <= 0L || localTimelineMs < sourceLength || looping)) {
                        val sourceOffset = if (looping && sourceLength > 0L) localTimelineMs % sourceLength else localTimelineMs
                        val target = (audioClip?.sourceInMs ?: 0L) + sourceOffset
                        val baseGain = audioClip?.volume ?: audioTrackVolumes.getOrNull(audioIndex) ?: 1f
                        val keyframedGain = audioClip?.let {
                            TimelineRenderPlanner.evaluate(it.volumeKeyframes, localTimelineMs, baseGain)
                        } ?: baseGain
                        val audioDurationMs = audioClip?.sourceOutMs ?: audioPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
                        val fadeIn = audioClip?.fadeInMs ?: audioTrackFadeInMs.getOrNull(audioIndex) ?: 0L
                        val fadeOut = audioClip?.fadeOutMs ?: audioTrackFadeOutMs.getOrNull(audioIndex) ?: 0L
                        var fadeGain = 1f
                        if (fadeIn > 0L && sourceOffset < fadeIn) fadeGain *= (sourceOffset.toFloat() / fadeIn).coerceIn(0f, 1f)
                        if (fadeOut > 0L && audioDurationMs > 0L && target > audioDurationMs - fadeOut) {
                            fadeGain *= ((audioDurationMs - target).toFloat() / fadeOut).coerceIn(0f, 1f)
                        }
                        audioPlayer.volume = keyframedGain * fadeGain
                        if (!audioPlayer.isPlaying || kotlin.math.abs(audioPlayer.currentPosition - target) > 350L) {
                            audioPlayer.seekTo(target)
                        }
                        if (!audioPlayer.isPlaying) audioPlayer.play()
                    } else if (audioPlayer.isPlaying) {
                        audioPlayer.pause()
                    }
                }
                val index = exo.currentMediaItemIndex
                val primaryTrack = editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }
                val modelClip = primaryTrack.getOrNull(index)
                if (exo.isPlaying) playhead = if (index in clipState.indices && modelClip != null) {
                    if (selectedClip != index) {
                        val desiredTimelineOffset = (playhead - modelClip.timelineStartMs)
                            .coerceIn(0L, modelClip.timelineLengthMs)
                        val desiredSourceOffset = modelClip.sourceOffsetForTimelineOffset(desiredTimelineOffset)
                        if (kotlin.math.abs(exo.currentPosition - desiredSourceOffset) > 350L) {
                            exo.seekTo(index, desiredSourceOffset)
                        }
                        selectedClip = index
                        clipState.getOrNull(index)?.let { clip ->
                            exo.volume = if (clip.muted) 0f else clip.volume
                            applySelectedPreviewEffects()
                        }
                    }
                    val sourceOffset = exo.currentPosition.coerceIn(0L, modelClip.sourceLengthMs)
                    val liveSpeed = modelClip.speedAtSourceOffset(sourceOffset)
                    if (kotlin.math.abs(exo.playbackParameters.speed - liveSpeed) > 0.01f) {
                        exo.setPlaybackSpeed(liveSpeed)
                    }
                    val globalPosition = modelClip.timelineStartMs + modelClip.timelineOffsetForSourceOffset(sourceOffset)
                    val projectEnd = editorProject.videoTracks.flatten().maxOfOrNull { it.timelineEndMs } ?: globalPosition
                    if (globalPosition >= projectEnd && exo.isPlaying) {
                        exo.pause()
                        timelinePlaybackActive = false
                    }
                    globalPosition.coerceAtMost(projectEnd)
                } else playhead
                delay(100L)
            }
        }
        val selected = clipState.getOrNull(selectedClip)
        val timelineFrame = remember(editorProject, playhead) {
            TimelineRenderPlanner.at(editorProject, playhead)
        }
        val selectedModelClip = editorProject.videoTracks.firstOrNull()?.sortedBy { it.timelineStartMs }?.getOrNull(selectedClip)
        val previewAspectRatio = when (canvasRatio) {
            "16:9" -> 16f / 9f
            "9:16" -> 9f / 16f
            "1:1" -> 1f
            "4:5" -> 4f / 5f
            "4:3" -> 4f / 3f
            else -> {
                val width = exo.videoSize.width
                val height = exo.videoSize.height
                if (width > 0 && height > 0) width.toFloat() / height.toFloat() else 16f / 9f
            }
        }
        val selectedFrameTransform = selectedModelClip?.let { model ->
            timelineFrame.video.firstOrNull { it.clip.id == model.id }?.transform
        } ?: selectedModelClip?.transform ?: Transform2D()
        val mainVideoOpacity = selectedModelClip?.let { model ->
            timelineFrame.video.firstOrNull { it.clip.id == model.id }?.opacity
        } ?: 1f
        LaunchedEffect(selected?.id, selected?.speed) { exo.setPlaybackSpeed(selected?.speed ?: 1f) }
        val total = (editorProject.videoTracks.flatten().maxOfOrNull { it.timelineEndMs }
            ?: clipState.sumOf { it.lengthMs }).coerceAtLeast(1L)
        var activeTool by remember { mutableStateOf("Edit") }
        var selectedPipClipId by remember { mutableStateOf<String?>(null) }
        var selectedLaneType by remember { mutableStateOf("Video") }
        var selectedLaneClipId by remember { mutableStateOf<String?>(null) }
        var selectedLaneTrack by remember { mutableIntStateOf(0) }
        var timelineZoom by remember { mutableStateOf(1f) }
        var rippleEditMode by remember { mutableStateOf(false) }
        var draftIn by remember(selected?.id, selected?.inMs) { mutableLongStateOf(selected?.inMs ?: 0L) }
        var draftOut by remember(selected?.id, selected?.outMs) { mutableLongStateOf(selected?.outMs ?: 1L) }
        var draftBrightness by remember(selected?.id, selected?.brightness) { mutableStateOf(selected?.brightness ?: 0f) }
        var draftContrast by remember(selected?.id, selected?.contrast) { mutableStateOf(selected?.contrast ?: 0f) }

        Column(Modifier.fillMaxSize().background(Color(0xFF08090D)).safeDrawingPadding()) {
            // Project toolbar
            Row(
                Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("‹", color = Color.White, fontSize = 30.sp, modifier = Modifier.clickable { openProjectManager() })
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("ProEditStudio", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(projectName, color = Color(0xFF89909C), fontSize = 10.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("↶", color = if (undoStates.isNotEmpty()) Color.White else Color.DarkGray, fontSize = 22.sp,
                        modifier = Modifier.clickable(enabled = undoStates.isNotEmpty()) { undo() })
                    Text("↷", color = if (redoStates.isNotEmpty()) Color.White else Color.DarkGray, fontSize = 22.sp,
                        modifier = Modifier.clickable(enabled = redoStates.isNotEmpty()) { redo() })
                    Button(
                        onClick = { if (exporting) cancelExport() else exportProject() },
                        enabled = exporting || clipState.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (exporting) Color(0xFF9A3E45) else Color(0xFF21D4A2),
                            contentColor = if (exporting) Color.White else Color.Black
                        ),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 5.dp)
                    ) { Text(if (exporting) "Cancel" else "Export", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                }
            }

            // Large monitor / preview
            Box(Modifier.fillMaxWidth().weight(1.35f).heightIn(min = 220.dp, max = 480.dp).padding(horizontal = 12.dp, vertical = 5.dp)
                .clip(RoundedCornerShape(8.dp)).background(Color.Black)
                .pointerInput(selectedLaneType, selectedLaneClipId) {
                    while (true) {
                        var changedByGesture = false
                        detectTransformGestures { _, pan, zoomChange, rotationChange ->
                            val dx = pan.x / size.width.coerceAtLeast(1) * 2f
                            val dy = -pan.y / size.height.coerceAtLeast(1) * 2f
                            when (selectedLaneType) {
                                "Text" -> editorProject.textLayers.firstOrNull { it.id == selectedLaneClipId }?.let { layer ->
                                    if (!changedByGesture) rememberUndo()
                                    changedByGesture = true
                                    editorProject = TimelineEngine.updateText(editorProject, layer.copy(transform = layer.transform.copy(
                                        x = (layer.transform.x + dx).coerceIn(-1f, 1f), y = (layer.transform.y + dy).coerceIn(-1f, 1f),
                                        scaleX = (layer.transform.scaleX * zoomChange).coerceIn(0.2f, 6f),
                                        scaleY = (layer.transform.scaleY * zoomChange).coerceIn(0.2f, 6f),
                                        rotationDegrees = layer.transform.rotationDegrees + rotationChange)))
                                }
                                "Overlay" -> editorProject.overlayLayers.firstOrNull { it.id == selectedLaneClipId }?.let { layer ->
                                    if (!changedByGesture) rememberUndo()
                                    changedByGesture = true
                                    val updatedTransform = layer.transform.copy(
                                        x = (layer.transform.x + dx).coerceIn(-1f, 1f), y = (layer.transform.y + dy).coerceIn(-1f, 1f),
                                        scaleX = (layer.transform.scaleX * zoomChange).coerceIn(0.05f, 4f),
                                        scaleY = (layer.transform.scaleY * zoomChange).coerceIn(0.05f, 4f),
                                        rotationDegrees = layer.transform.rotationDegrees + rotationChange)
                                    overlayScale = updatedTransform.scaleX
                                    editorProject = TimelineEngine.updateOverlay(editorProject, layer.copy(transform = updatedTransform))
                                }
                                else -> {
                                    val target = editorProject.videoTracks.flatten().firstOrNull { it.id == selectedLaneClipId } ?: selectedModelClip
                                    if (target != null) {
                                        if (!changedByGesture) rememberUndo()
                                        changedByGesture = true
                                        val updatedTransform = target.transform.copy(
                                            x = (target.transform.x + dx).coerceIn(-2f, 2f), y = (target.transform.y + dy).coerceIn(-2f, 2f),
                                            scaleX = (target.transform.scaleX * zoomChange).coerceIn(0.05f, 10f),
                                            scaleY = (target.transform.scaleY * zoomChange).coerceIn(0.05f, 10f),
                                            rotationDegrees = target.transform.rotationDegrees + rotationChange)
                                        editorProject = TimelineEngine.setVideoTransform(editorProject, target.id, updatedTransform)
                                        val legacyId = target.id.toLongOrNull() ?: target.id.hashCode().toLong()
                                        val legacyIndex = clipState.indexOfFirst { it.id == legacyId }
                                        if (legacyIndex >= 0) clipState[legacyIndex] = clipState[legacyIndex].copy(
                                            scale = updatedTransform.scaleX, rotationDegrees = updatedTransform.rotationDegrees)
                                    }
                                }
                            }
                        }
                        if (changedByGesture) { projectHistory.commit(editorProject); saveProject() }
                    }
                }, contentAlignment = Alignment.Center) {
                if (clipState.isEmpty()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("＋", color = Color(0xFF21D4A2), fontSize = 42.sp)
                        Text("Add clips to start editing", color = Color.White, fontSize = 14.sp)
                        Text("Your video preview will appear here", color = Color(0xFF89909C), fontSize = 11.sp)
                    }
                } else {
                    AndroidView(factory = { viewContext ->
                        PlayerView(viewContext).apply {
                            useController = false
                            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            player = exo
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                        }
                    }, update = { it.player = exo },
                        modifier = Modifier.fillMaxHeight().aspectRatio(previewAspectRatio).graphicsLayer {
                            alpha = mainVideoOpacity
                            scaleX = selectedFrameTransform.scaleX
                            scaleY = selectedFrameTransform.scaleY
                            rotationZ = selectedFrameTransform.rotationDegrees
                            translationX = selectedFrameTransform.x * size.width / 2f
                            translationY = -selectedFrameTransform.y * size.height / 2f
                        })
                    if (activeTool == "Adjust" && selected != null) {
                        val leftCrop = if (selected.cropLeft > 0f) selected.cropLeft else selected.cropInset
                        val topCrop = if (selected.cropTop > 0f) selected.cropTop else selected.cropInset
                        val rightCrop = if (selected.cropRight > 0f) selected.cropRight else selected.cropInset
                        val bottomCrop = if (selected.cropBottom > 0f) selected.cropBottom else selected.cropInset
                        Box(Modifier.fillMaxHeight().aspectRatio(previewAspectRatio), contentAlignment = Alignment.Center) {
                            Box(Modifier.align(Alignment.Center)
                                .fillMaxWidth((1f - leftCrop - rightCrop).coerceIn(0.1f, 1f))
                                .fillMaxHeight((1f - topCrop - bottomCrop).coerceIn(0.1f, 1f))
                                .border(2.dp, Color(0xFF25E0B2))) {
                                listOf(
                                    Triple("left", Alignment.CenterStart, 0),
                                    Triple("right", Alignment.CenterEnd, 1),
                                    Triple("top", Alignment.TopCenter, 2),
                                    Triple("bottom", Alignment.BottomCenter, 3)
                                ).forEach { (edge, alignment, _) ->
                                    Box(Modifier.align(alignment).size(if (edge == "left" || edge == "right") 18.dp else 34.dp,
                                        if (edge == "top" || edge == "bottom") 18.dp else 34.dp)
                                        .clip(RoundedCornerShape(5.dp)).background(Color.White)
                                        .pointerInput(selected.id, edge) {
                                            var recorded = false
                                            detectDragGestures(onDragEnd = {
                                                if (recorded) { saveProject(); status = "Manual crop applied" }
                                            }) { change, drag ->
                                                if (!recorded) { rememberUndo(); recorded = true }
                                                val amount = when (edge) {
                                                    "left" -> drag.x / size.width.coerceAtLeast(1)
                                                    "right" -> -drag.x / size.width.coerceAtLeast(1)
                                                    "top" -> drag.y / size.height.coerceAtLeast(1)
                                                    else -> -drag.y / size.height.coerceAtLeast(1)
                                                } * 0.75f
                                                updateSelectedCropEdge(edge, amount)
                                                change.consume()
                                            }
                                        })
                                }
                            }
                        }
                    }
                    timelineFrame.video.filter { it.clip.id != selectedModelClip?.id }
                        .sortedBy { it.trackIndex }.forEach { layerFrame ->
                            val legacyId = layerFrame.clip.id.toLongOrNull() ?: layerFrame.clip.id.hashCode().toLong()
                            val imageLayer = clipState.firstOrNull { it.id == legacyId }?.isImage == true
                            key(layerFrame.clip.id) {
                                TimelineVideoLayer(
                                    frame = layerFrame,
                                    playing = isPlaying,
                                    isImage = imageLayer,
                                    modifier = Modifier.fillMaxSize().graphicsLayer {
                                        alpha = layerFrame.opacity
                                        scaleX = layerFrame.transform.scaleX
                                        scaleY = layerFrame.transform.scaleY
                                        rotationZ = layerFrame.transform.rotationDegrees
                                        translationX = layerFrame.transform.x * size.width / 2f
                                        translationY = -layerFrame.transform.y * size.height / 2f
                                    }
                                )
                            }
                        }
                    timelineFrame.overlays.forEach { overlayFrame ->
                        if (overlayFrame.layer.sourceUri == overlayImageUri && overlayBitmap != null) {
                            Image(
                                bitmap = overlayBitmap!!.asImageBitmap(),
                                contentDescription = "Timed image overlay",
                                modifier = Modifier.align(Alignment.Center)
                                    .fillMaxWidth(overlayFrame.layer.transform.scaleX.coerceIn(0.1f, 0.9f))
                                    .aspectRatio(overlayBitmap!!.width.toFloat() / overlayBitmap!!.height.coerceAtLeast(1))
                                    .graphicsLayer {
                                        alpha = overlayFrame.opacity
                                        scaleY = overlayFrame.layer.transform.scaleY
                                        rotationZ = overlayFrame.layer.transform.rotationDegrees
                                        translationX = overlayFrame.layer.transform.x * size.width / 2f
                                        translationY = -overlayFrame.layer.transform.y * size.height / 2f
                                    },
                                contentScale = ContentScale.Fit,
                                alpha = overlayFrame.opacity
                            )
                        }
                    }
                    timelineFrame.text.forEach { textFrame ->
                        val layer = textFrame.layer
                        Text(
                            text = layer.text,
                            color = Color(layer.colorArgb).copy(alpha = textFrame.opacity),
                            fontSize = layer.fontSizeSp.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.Center).fillMaxHeight().aspectRatio(previewAspectRatio)
                                .graphicsLayer {
                                    alpha = textFrame.opacity
                                    scaleX = layer.transform.scaleX
                                    scaleY = layer.transform.scaleY
                                    rotationZ = layer.transform.rotationDegrees
                                    translationX = layer.transform.x * size.width / 2f
                                    translationY = -layer.transform.y * size.height / 2f
                                }
                                .background(Color(layer.backgroundArgb ?: 0x55000000).copy(alpha = textFrame.opacity), RoundedCornerShape(5.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Transport controls and timecode
            Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(timeText(playhead), color = Color.White, fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    Text("⏮", color = Color.White, modifier = Modifier.clickable(enabled = clipState.isNotEmpty()) {
                        val ordered = editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }
                        val index = (exo.currentMediaItemIndex - 1).coerceAtLeast(0)
                        ordered.getOrNull(index)?.let { clip ->
                            playhead = clip.timelineStartMs
                            seekTimeline(playhead)
                        }
                    })
                    Text(if (isPlaying) "Ⅱ" else "▶", color = Color.White, fontSize = 22.sp,
                        modifier = Modifier.clickable(enabled = clipState.isNotEmpty()) {
                            if (timelinePlaybackActive || exo.isPlaying || exo.playWhenReady) {
                                timelinePlaybackActive = false
                                exo.pause()
                            } else {
                                if (exo.mediaItemCount == 0) rebuildPlaylist(selectedClip, 0L)
                                val target = TimelinePlaybackMapper.locate(editorProject, playhead)
                                when {
                                    target.clipIndex != null -> exo.seekTo(target.clipIndex, target.sourceOffsetMs)
                                    target.nextClipIndex != null -> {
                                        // Resume after a primary-track gap at the next authored clip.
                                        playhead = target.nextClip!!.timelineStartMs
                                        exo.seekTo(target.nextClipIndex, 0L)
                                    }
                                    exo.playbackState == Player.STATE_ENDED || playhead >= total -> {
                                        playhead = 0L
                                        exo.seekTo(0, 0L)
                                    }
                                }
                                timelinePlaybackActive = true
                                if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
                                exo.playWhenReady = true
                                exo.play()
                            }
                        })
                    Text("⏭", color = Color.White, modifier = Modifier.clickable(enabled = clipState.isNotEmpty()) {
                        val ordered = editorProject.videoTracks.firstOrNull().orEmpty().sortedBy { it.timelineStartMs }
                        val index = (exo.currentMediaItemIndex + 1).coerceAtMost((ordered.size - 1).coerceAtLeast(0))
                        ordered.getOrNull(index)?.let { clip ->
                            playhead = clip.timelineStartMs
                            seekTimeline(playhead)
                        }
                    })
                }
                Text(timeText(total), color = Color(0xFF9299A5), fontSize = 12.sp)
            }
            Text(playbackDiagnostic, color = if (playbackDiagnostic.startsWith("Playback error")) Color(0xFFFF7D7D) else Color(0xFF7F8997),
                fontSize = 9.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp))

            // Timeline panel
            Column(Modifier.fillMaxWidth().heightIn(max = 330.dp).verticalScroll(rememberScrollState())
                .background(Color(0xFF111318)).padding(top = 8.dp, bottom = 6.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("TIMELINE", color = Color(0xFFB8BEC8), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                    Text("${clipState.size} clips  ·  ${timeText(total)}", color = Color(0xFF858D99), fontSize = 10.sp)
                    Text("+ Add", color = Color(0xFF21D4A2), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { picker.launch(arrayOf("video/*", "image/*")) })
                }
                Slider(value = playhead.toFloat().coerceIn(0f, total.toFloat()),
                    onValueChange = { value ->
                        playhead = value.toLong()
                        seekTimeline(playhead)
                    }, valueRange = 0f..total.toFloat(),
                    enabled = clipState.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 8.dp))
                // Additional lanes use the same time scale so clips line up by timeline position.
                val lanePixelsPerSecond = 34f * timelineZoom
                val timelineScrollState = rememberScrollState()
                val laneDensity = androidx.compose.ui.platform.LocalDensity.current
                LaunchedEffect(playhead, timelineZoom, total) {
                    val contentWidthPx = (total / 1000f * lanePixelsPerSecond + 100f) * laneDensity.density
                    val viewportWidthPx = (contentWidthPx - timelineScrollState.maxValue).coerceAtLeast(1f)
                    val desired = (playhead / 1000f * lanePixelsPerSecond * laneDensity.density - viewportWidthPx / 2f)
                        .toInt().coerceIn(0, timelineScrollState.maxValue)
                    timelineScrollState.animateScrollTo(desired)
                }
                TimelineTracks(
                    project = editorProject,
                    context = context,
                    scrollState = timelineScrollState,
                    pixelsPerSecond = lanePixelsPerSecond,
                    density = laneDensity,
                    total = total,
                    playhead = playhead,
                    selectedClipId = selectedLaneClipId
                ) { action, clipId, trackIndex, delta, vertical ->
                    when (action) {
                        "selectVideo" -> editorProject.videoTracks.getOrNull(trackIndex)?.firstOrNull { it.id == clipId }?.let { clip ->
                            selectedLaneType = "Video"; selectedLaneClipId = clip.id; selectedLaneTrack = trackIndex
                            selectedPipClipId = if (trackIndex > 0) clip.id else null
                            playhead = clip.timelineStartMs; seekTimeline(clip.timelineStartMs); activeTool = "Edit"
                            status = "Selected video clip on V${trackIndex + 1}"
                        }
                        "moveVideo" -> editorProject.videoTracks.getOrNull(trackIndex)?.firstOrNull { it.id == clipId }?.let { clip ->
                            rememberUndo()
                            val targetTrack = (trackIndex + (vertical / 44f).toInt()).coerceIn(0, 7)
                            val snapped = TimelineEngine.snapPosition(editorProject, clip.timelineStartMs + delta, 120L, clip.id)
                            editorProject = when {
                                targetTrack != trackIndex -> TimelineEngine.moveVideoToTrack(editorProject, clip.id, targetTrack, snapped)
                                trackIndex == 0 -> TimelineEngine.reorderVideo(editorProject, clip.id, snapped)
                                else -> TimelineEngine.moveVideo(editorProject, clip.id, snapped, ripple = rippleEditMode)
                            }
                            selectedLaneTrack = targetTrack
                            projectHistory.commit(editorProject); syncLegacyPrimaryClipsFromProject(clip.id); saveProject()
                            playhead = snapped
                        }
                        "trimVideoStart", "trimVideoEnd" -> editorProject.videoTracks.flatten().firstOrNull { it.id == clipId }?.let { clip ->
                            rememberUndo()
                            editorProject = if (action == "trimVideoStart") TimelineEngine.trimVideoStartEdge(editorProject, clip.id, delta)
                                else TimelineEngine.trimVideoEndEdge(editorProject, clip.id, delta)
                            projectHistory.commit(editorProject); syncLegacyPrimaryClipsFromProject(clip.id); saveProject()
                        }
                        "selectAudio" -> editorProject.audioTracks.getOrNull(trackIndex)?.firstOrNull { it.id == clipId }?.let { clip ->
                            selectedLaneType = "Audio"; selectedLaneClipId = clip.id; selectedLaneTrack = trackIndex
                            playhead = clip.timelineStartMs; seekTimeline(clip.timelineStartMs); activeTool = "Audio"
                            status = "Selected audio clip · ${timeText(clip.timelineStartMs)}"
                        }
                        "moveAudio", "trimAudioStart", "trimAudioEnd" -> editorProject.audioTracks.flatten().firstOrNull { it.id == clipId }?.let { clip ->
                            rememberUndo()
                            editorProject = when (action) {
                                "moveAudio" -> TimelineEngine.moveAudio(editorProject, clip.id, TimelineEngine.snapPosition(editorProject, clip.timelineStartMs + delta, 120L, clip.id))
                                "trimAudioStart" -> TimelineEngine.trimAudioStartEdge(editorProject, clip.id, delta)
                                else -> TimelineEngine.trimAudioEndEdge(editorProject, clip.id, delta)
                            }
                            projectHistory.commit(editorProject); saveProject()
                            if (action == "moveAudio") playhead = (clip.timelineStartMs + delta).coerceAtLeast(0L)
                        }
                        "selectText" -> editorProject.textLayers.firstOrNull { it.id == clipId }?.let { layer ->
                            selectedLaneType = "Text"; selectedLaneClipId = layer.id; overlayText = layer.text; activeTool = "Text"
                            playhead = layer.timelineStartMs; seekTimeline(layer.timelineStartMs); status = "Selected text · drag or pinch in preview"
                        }
                        "moveText", "trimTextStart", "trimTextEnd" -> editorProject.textLayers.firstOrNull { it.id == clipId }?.let { layer ->
                            rememberUndo()
                            editorProject = when (action) {
                                "moveText" -> TimelineEngine.moveText(editorProject, layer.id, TimelineEngine.snapPosition(editorProject, layer.timelineStartMs + delta, 120L, layer.id))
                                "trimTextStart" -> TimelineEngine.trimTextStartEdge(editorProject, layer.id, delta)
                                else -> TimelineEngine.trimTextEndEdge(editorProject, layer.id, delta)
                            }
                            projectHistory.commit(editorProject); saveProject()
                            if (action == "moveText") playhead = (layer.timelineStartMs + delta).coerceAtLeast(0L)
                        }
                        "selectOverlay" -> editorProject.overlayLayers.firstOrNull { it.id == clipId }?.let { layer ->
                            selectedLaneType = "Overlay"; selectedLaneClipId = layer.id; restoreOverlayImage(layer.sourceUri); activeTool = "Overlay"
                            playhead = layer.timelineStartMs; seekTimeline(layer.timelineStartMs); status = "Selected overlay · drag or pinch in preview"
                        }
                        "moveOverlay", "trimOverlayStart", "trimOverlayEnd" -> editorProject.overlayLayers.firstOrNull { it.id == clipId }?.let { layer ->
                            rememberUndo()
                            editorProject = when (action) {
                                "moveOverlay" -> TimelineEngine.moveOverlay(editorProject, layer.id, TimelineEngine.snapPosition(editorProject, layer.timelineStartMs + delta, 120L, layer.id))
                                "trimOverlayStart" -> TimelineEngine.trimOverlayStartEdge(editorProject, layer.id, delta)
                                else -> TimelineEngine.trimOverlayEndEdge(editorProject, layer.id, delta)
                            }
                            projectHistory.commit(editorProject); saveProject()
                            if (action == "moveOverlay") playhead = (layer.timelineStartMs + delta).coerceAtLeast(0L)
                        }
                    }
                }
                val selectedPip = editorProject.videoTracks.drop(1).flatten().firstOrNull { it.id == selectedPipClipId }
                if (selectedPip != null) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(7.dp)).background(Color(0xFF191522)).padding(8.dp)) {
                        Text("PIP layer controls · V-track clip", color = Color(0xFFD5C8F3), fontSize = 10.sp)
                        var pipStart by remember(selectedPip.id, selectedPip.timelineStartMs) {
                            mutableStateOf(selectedPip.timelineStartMs.toFloat())
                        }
                        var pipIn by remember(selectedPip.id, selectedPip.sourceInMs) {
                            mutableStateOf(selectedPip.sourceInMs.toFloat())
                        }
                        var pipOut by remember(selectedPip.id, selectedPip.sourceOutMs) {
                            mutableStateOf(selectedPip.sourceOutMs.toFloat())
                        }
                        var pipScale by remember(selectedPip.id, selectedPip.transform.scaleX) {
                            mutableStateOf(if (selectedPip.transform == Transform2D()) 0.34f else selectedPip.transform.scaleX)
                        }
                        var pipOpacity by remember(selectedPip.id, selectedPip.transform.opacity) {
                            mutableStateOf(selectedPip.transform.opacity)
                        }
                        Text("Layer start · ${timeText(pipStart.toLong())}", color = Color(0xFFB8C1CC), fontSize = 9.sp)
                        Slider(value = pipStart, onValueChange = { pipStart = it }, valueRange = 0f..total.toFloat(),
                            onValueChangeFinished = {
                                rememberUndo()
                                editorProject = TimelineEngine.moveVideo(editorProject, selectedPip.id,
                                    TimelineEngine.snapPosition(editorProject, pipStart.toLong()))
                                projectHistory.commit(editorProject); saveProject()
                            })
                        Text("Source in · ${timeText(pipIn.toLong())}", color = Color(0xFFB8C1CC), fontSize = 9.sp)
                        Slider(value = pipIn, onValueChange = { pipIn = it.coerceAtMost(pipOut - 100f) },
                            valueRange = 0f..selectedPip.sourceDurationMs.toFloat(), onValueChangeFinished = {
                                rememberUndo()
                                editorProject = TimelineEngine.trimVideo(editorProject, selectedPip.id, pipIn.toLong(), pipOut.toLong())
                                projectHistory.commit(editorProject); saveProject()
                            })
                        Text("Source out · ${timeText(pipOut.toLong())}", color = Color(0xFFB8C1CC), fontSize = 9.sp)
                        Slider(value = pipOut, onValueChange = { pipOut = it.coerceAtLeast(pipIn + 100f) },
                            valueRange = 100f..selectedPip.sourceDurationMs.toFloat(), onValueChangeFinished = {
                                rememberUndo()
                                editorProject = TimelineEngine.trimVideo(editorProject, selectedPip.id, pipIn.toLong(), pipOut.toLong())
                                projectHistory.commit(editorProject); saveProject()
                            })
                        Text("PIP size · ${(pipScale * 100).toInt()}%", color = Color(0xFFB8C1CC), fontSize = 9.sp)
                        Slider(value = pipScale, onValueChange = { pipScale = it }, valueRange = 0.1f..1f,
                            onValueChangeFinished = {
                                rememberUndo()
                                val baseTransform = if (selectedPip.transform == Transform2D())
                                    Transform2D(x = 0.62f, y = -0.62f, scaleX = pipScale, scaleY = pipScale)
                                else selectedPip.transform.copy(scaleX = pipScale, scaleY = pipScale)
                                editorProject = TimelineEngine.setVideoTransform(editorProject, selectedPip.id,
                                    baseTransform.copy(opacity = pipOpacity))
                                projectHistory.commit(editorProject); saveProject()
                            })
                        Text("PIP opacity · ${(pipOpacity * 100).toInt()}%", color = Color(0xFFB8C1CC), fontSize = 9.sp)
                        Slider(value = pipOpacity, onValueChange = { pipOpacity = it }, valueRange = 0f..1f,
                            onValueChangeFinished = {
                                rememberUndo()
                                val baseTransform = if (selectedPip.transform == Transform2D())
                                    Transform2D(x = 0.62f, y = -0.62f, scaleX = pipScale, scaleY = pipScale)
                                else selectedPip.transform.copy(scaleX = pipScale, scaleY = pipScale)
                                editorProject = TimelineEngine.setVideoTransform(editorProject, selectedPip.id,
                                    baseTransform.copy(opacity = pipOpacity))
                                projectHistory.commit(editorProject); saveProject()
                            })
                        ToolAction("Delete PIP layer", true) {
                            rememberUndo()
                            editorProject = TimelineEngine.deleteVideo(editorProject, selectedPip.id, ripple = false)
                            selectedPipClipId = null
                            projectHistory.commit(editorProject); saveProject()
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Timeline zoom", color = Color(0xFF8993A1), fontSize = 9.sp)
                    Slider(value = timelineZoom, onValueChange = { timelineZoom = it },
                        valueRange = 0.5f..3.5f, modifier = Modifier.width(120.dp).height(22.dp))
                    Text("${timelineZoom}x", color = Color(0xFF8993A1), fontSize = 9.sp)
                    Text(if (rippleEditMode) "RIPPLE ON" else "RIPPLE OFF",
                        color = if (rippleEditMode) Color(0xFF35D7AC) else Color(0xFF8993A1),
                        fontSize = 9.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(5.dp))
                            .background(Color(0xFF242932)).clickable { rippleEditMode = !rippleEditMode }
                            .padding(horizontal = 7.dp, vertical = 5.dp))
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(timelineScrollState).padding(start = 42.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                    val tickCount = (total / 5000L).toInt().coerceIn(1, 120)
                    (0..tickCount).forEach { tick ->
                        Column(Modifier.width((5f * lanePixelsPerSecond).dp), horizontalAlignment = Alignment.Start) {
                            Box(Modifier.width(1.dp).height(7.dp).background(Color(0xFF59616D)))
                            Text(timeText((tick * 5000L).coerceAtMost(total)), color = Color(0xFF8993A1), fontSize = 8.sp)
                        }
                    }
                }
                audioTrackUris.forEachIndexed { index, uri ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).height(30.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("♫ ${index + 1}", color = Color(0xFF5CCB9F), fontSize = 9.sp,
                            modifier = Modifier.width(34.dp))
                        Box(Modifier.weight(1f).height(26.dp).clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF173B35)).border(1.dp, Color(0xFF287B68), RoundedCornerShape(4.dp))
                            .clickable { activeTool = "Audio" }.padding(horizontal = 7.dp),
                            contentAlignment = Alignment.CenterStart) {
                            Text(Uri.parse(uri).lastPathSegment?.take(28) ?: "Audio ${index + 1}",
                                color = Color(0xFF9AE4CE), fontSize = 9.sp, maxLines = 1)
                        }
                    }
                }
                if (overlayText.isNotBlank()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).height(26.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("T", color = Color(0xFFE4C77A), fontSize = 10.sp, modifier = Modifier.width(34.dp))
                        Box(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF44391D)).clickable { activeTool = "Text" }.padding(horizontal = 7.dp),
                            contentAlignment = Alignment.CenterStart) {
                            Text(overlayText.take(42), color = Color(0xFFF0D99A), fontSize = 9.sp, maxLines = 1)
                        }
                    }
                }
                if (overlayImageUri != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).height(26.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("▧", color = Color(0xFFB7A2EA), fontSize = 10.sp, modifier = Modifier.width(34.dp))
                        Box(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF302747)).clickable { activeTool = "Overlay" }.padding(horizontal = 7.dp),
                            contentAlignment = Alignment.CenterStart) {
                            Text("Image overlay · full project", color = Color(0xFFD5C8F3), fontSize = 9.sp)
                        }
                    }
                }
                audioTrackUris.forEachIndexed { index, _ ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                        val timelineAudio = editorProject.audioTracks.flatten().getOrNull(index)
                        var draftAudioStart by remember(timelineAudio?.id, timelineAudio?.timelineStartMs) {
                            mutableStateOf((timelineAudio?.timelineStartMs ?: 0L).toFloat())
                        }
                        Text("♫  Audio track ${index + 1} · ${(audioTrackVolumes.getOrNull(index) ?: 1f).times(100).toInt()}%", color = Color(0xFF5CCB9F), fontSize = 10.sp)
                        Text("Track start · ${timeText(draftAudioStart.toLong())}", color = Color(0xFF8993A1), fontSize = 9.sp)
                        Slider(value = draftAudioStart, onValueChange = { draftAudioStart = it },
                            onValueChangeFinished = {
                                timelineAudio?.let { clip ->
                                    rememberUndo()
                                    editorProject = TimelineEngine.moveAudio(editorProject, clip.id, draftAudioStart.toLong())
                                    projectHistory.commit(editorProject)
                                    saveProject()
                                }
                            }, valueRange = 0f..total.toFloat(), modifier = Modifier.height(20.dp),
                            enabled = timelineAudio != null)
                        var volumeUndoRecorded by remember(index) { mutableStateOf(false) }
                        Slider(value = audioTrackVolumes.getOrNull(index) ?: 1f, onValueChange = { value ->
                            if (!volumeUndoRecorded) { rememberUndo(); volumeUndoRecorded = true }
                            if (index in audioTrackVolumes.indices) audioTrackVolumes[index] = value
                            audioPlayers.getOrNull(index)?.volume = value
                        }, onValueChangeFinished = { volumeUndoRecorded = false; saveProject() }, valueRange = 0f..1f, modifier = Modifier.height(22.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ToolAction("Set volume keyframe", timelineAudio != null) {
                                timelineAudio?.let { clip ->
                                    val localTime = (playhead - clip.timelineStartMs).coerceIn(0L, clip.sourceLengthMs)
                                    rememberUndo()
                                    editorProject = TimelineEngine.setAudioVolumeKeyframe(
                                        editorProject, clip.id, localTime, audioTrackVolumes.getOrNull(index) ?: clip.volume
                                    )
                                    projectHistory.commit(editorProject)
                                    saveProject()
                                    status = "Audio volume keyframe added at ${timeText(playhead)}"
                                }
                            }
                            ToolAction("Clear volume keyframes", timelineAudio?.volumeKeyframes?.isNotEmpty() == true) {
                                timelineAudio?.let { clip ->
                                    rememberUndo()
                                    val tracks = editorProject.audioTracks.map { track ->
                                        track.map { if (it.id == clip.id) it.copy(volumeKeyframes = emptyList()) else it }
                                    }
                                    editorProject = editorProject.copy(audioTracks = tracks).touch()
                                    projectHistory.commit(editorProject)
                                    saveProject()
                                    status = "Audio volume keyframes cleared"
                                }
                            }
                        }
                        Text("Volume keyframes animate playback; export currently uses the clip's base volume and fades.", color = Color(0xFF8993A1), fontSize = 9.sp)
                        Text("Fade in", color = Color(0xFF8993A1), fontSize = 9.sp)
                        var fadeInUndoRecorded by remember(index) { mutableStateOf(false) }
                        Slider(value = (audioTrackFadeInMs.getOrNull(index) ?: 0L).toFloat(), onValueChange = { value ->
                            if (!fadeInUndoRecorded) { rememberUndo(); fadeInUndoRecorded = true }
                            if (index in audioTrackFadeInMs.indices) audioTrackFadeInMs[index] = value.toLong()
                        }, onValueChangeFinished = { fadeInUndoRecorded = false; saveProject() }, valueRange = 0f..5_000f, modifier = Modifier.height(20.dp))
                        Text("Fade out", color = Color(0xFF8993A1), fontSize = 9.sp)
                        var fadeOutUndoRecorded by remember(index) { mutableStateOf(false) }
                        Slider(value = (audioTrackFadeOutMs.getOrNull(index) ?: 0L).toFloat(), onValueChange = { value ->
                            if (!fadeOutUndoRecorded) { rememberUndo(); fadeOutUndoRecorded = true }
                            if (index in audioTrackFadeOutMs.indices) audioTrackFadeOutMs[index] = value.toLong()
                        }, onValueChangeFinished = { fadeOutUndoRecorded = false; saveProject() }, valueRange = 0f..5_000f, modifier = Modifier.height(20.dp))
                        ToolAction(if (audioTrackLooping.getOrNull(index) == true) "Loop: on" else "Loop: off", true) {
                            rememberUndo()
                            val nextLoop = audioTrackLooping.getOrNull(index) != true
                            if (index in audioTrackLooping.indices) audioTrackLooping[index] = nextLoop
                            audioPlayers.getOrNull(index)?.repeatMode = if (nextLoop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                            saveProject()
                        }
                    }
                }
            }

            // Contextual edit controls
            Column(Modifier.fillMaxWidth().heightIn(max = 210.dp).verticalScroll(rememberScrollState())
                .background(Color(0xFF0B0D11)).padding(top = 6.dp, bottom = 4.dp)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 5.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf("Edit", "Audio", "Text", "Overlay", "Speed", "Adjust", "Keyframes", "Canvas", "Export").forEach { tool ->
                        val active = activeTool == tool
                        val glyph = when (tool) {
                            "Edit" -> "✂"
                            "Audio" -> "♫"
                            "Text" -> "T"
                            "Overlay" -> "▧"
                            "Speed" -> "◷"
                            "Adjust" -> "☼"
                            "Keyframes" -> "◇"
                            "Canvas" -> "▣"
                            else -> "⇧"
                        }
                        Column(
                            Modifier.width(62.dp).clip(RoundedCornerShape(8.dp))
                                .background(if (active) Color(0xFF183B34) else Color.Transparent)
                                .clickable { activeTool = tool }.padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(glyph, color = if (active) Color(0xFF35D7AC) else Color(0xFFCFD3DA),
                                fontSize = 19.sp, fontWeight = FontWeight.Bold)
                            Text(tool, color = if (active) Color(0xFF35D7AC) else Color(0xFFB5BBC5),
                                fontSize = 9.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1)
                            Box(Modifier.width(22.dp).height(2.dp)
                                .background(if (active) Color(0xFF35D7AC) else Color.Transparent))
                        }
                    }
                }
                when (activeTool) {
                    "Edit" -> Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp)) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            ToolAction("Duplicate", selected != null) { duplicateSelected() }
                            ToolAction("Delete", selected != null) { deleteSelected() }
                            ToolAction("Resize video", selected != null) { activeTool = "Adjust" }
                            ToolAction("Move ‹", selectedClip > 0) { moveSelected(-1) }
                            ToolAction("Move ›", selectedClip < clipState.lastIndex) { moveSelected(1) }
                            ToolAction("Trim reset", selected != null) { selected?.let { trimSelected(0L, it.durationMs) } }
                            ToolAction(if (selected?.muted == true) "Unmute" else "Mute", selected != null) { setSelectedMuted(selected?.muted != true) }
                            ToolAction("Extract audio", selected != null && selected?.isImage == false) { addSelectedClipAudioTrack() }
                            ToolAction("＋ PIP copy", selected != null && selected?.isImage == false) { duplicateSelectedAsPip() }
                            ToolAction("Clear PIP", editorProject.videoTracks.drop(1).any { it.isNotEmpty() }) { clearPipTracks() }
                            listOf(
                                "Fade" to TransitionKind.FADE,
                                "Dissolve" to TransitionKind.DISSOLVE,
                                "Slide" to TransitionKind.SLIDE,
                                "Zoom" to TransitionKind.ZOOM,
                                "Wipe*" to TransitionKind.WIPE
                            ).forEach { (label, kind) ->
                                ToolAction(label, selected != null && selectedClip < clipState.lastIndex) {
                                    setSelectedTransition(kind, 500L)
                                }
                            }
                            ToolAction("No transition", selected != null) { setSelectedTransition(TransitionKind.NONE, 0L) }
                        }
                        if (selected != null) {
                            Text("Trim start  ·  ${timeText(draftIn)}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                            Slider(value = draftIn.toFloat(), onValueChange = { draftIn = it.toLong().coerceIn(0L, (draftOut - 100L).coerceAtLeast(0L)) }, valueRange = 0f..selected.durationMs.toFloat())
                            Text("Trim end  ·  ${timeText(draftOut)}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                            Slider(value = draftOut.toFloat(), onValueChange = { draftOut = it.toLong().coerceIn(draftIn + 100L, selected.durationMs) }, valueRange = 100f..selected.durationMs.toFloat())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ToolAction("Apply trim", true) { trimSelected(draftIn, draftOut) }
                                ToolAction("Set start here", true) { val p = exo.currentPosition; draftIn = (selected.inMs + p).coerceIn(0L, draftOut - 100L) }
                                ToolAction("Set end here", true) { val p = exo.currentPosition; draftOut = (selected.inMs + p).coerceIn(draftIn + 100L, selected.durationMs) }
                            }
                        }
                    }
                    "Audio" -> Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp)) {
                        var draftClipVolume by remember(selected?.id, selected?.volume) { mutableStateOf(selected?.volume ?: 1f) }
                        Text("Selected clip audio · ${(draftClipVolume * 100).toInt()}%", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = draftClipVolume, onValueChange = { draftClipVolume = it }, onValueChangeFinished = {
                            setSelectedClipVolume(draftClipVolume)
                        }, valueRange = 0f..1f, enabled = selected != null && selected?.muted != true)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        ToolAction("＋ Add audio", true) { audioPicker.launch(arrayOf("audio/*")) }
                        ToolAction(if (isRecordingVoiceover) "Stop voiceover" else "Record voiceover", true) {
                            if (isRecordingVoiceover) stopVoiceover() else microphonePermission.launch(android.Manifest.permission.RECORD_AUDIO)
                        }
                        ToolAction("Remove last", audioTrackUris.isNotEmpty()) { rememberUndo(); audioTrackUris.removeAt(audioTrackUris.lastIndex); if (audioTrackVolumes.isNotEmpty()) audioTrackVolumes.removeAt(audioTrackVolumes.lastIndex); if (audioTrackFadeInMs.isNotEmpty()) audioTrackFadeInMs.removeAt(audioTrackFadeInMs.lastIndex); if (audioTrackFadeOutMs.isNotEmpty()) audioTrackFadeOutMs.removeAt(audioTrackFadeOutMs.lastIndex); if (audioTrackLooping.isNotEmpty()) audioTrackLooping.removeAt(audioTrackLooping.lastIndex); saveProject(); status = "Audio track removed" }
                        ToolAction("Remove all", audioTrackUris.isNotEmpty()) { rememberUndo(); audioTrackUris.clear(); audioTrackVolumes.clear(); audioTrackFadeInMs.clear(); audioTrackFadeOutMs.clear(); audioTrackLooping.clear(); saveProject(); status = "All audio tracks removed" }
                        }
                    }
                    "Text" -> Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp)) {
                        OutlinedTextField(value = overlayText, onValueChange = { if (it != overlayText) rememberUndo(); overlayText = it; saveProject() },
                            modifier = Modifier.fillMaxWidth(), label = { Text("Text overlay") },
                            singleLine = true, shape = RoundedCornerShape(9.dp))
                        val activeTextLayer = editorProject.textLayers.firstOrNull { it.id == selectedLaneClipId }
                            ?: editorProject.textLayers.firstOrNull { it.text == overlayText }
                        var draftTextStart by remember(activeTextLayer?.id, activeTextLayer?.timelineStartMs) {
                            mutableStateOf((activeTextLayer?.timelineStartMs ?: 0L).toFloat())
                        }
                        var draftTextDuration by remember(activeTextLayer?.id, activeTextLayer?.durationMs) {
                            mutableStateOf((activeTextLayer?.durationMs ?: total).coerceAtLeast(1L).toFloat())
                        }
                        Text("Text start · ${timeText(draftTextStart.toLong())}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = draftTextStart, onValueChange = { draftTextStart = it },
                            onValueChangeFinished = {
                                activeTextLayer?.let { layer ->
                                    rememberUndo()
                                    editorProject = TimelineEngine.moveText(editorProject, layer.id,
                                        draftTextStart.toLong(), draftTextDuration.toLong())
                                    projectHistory.commit(editorProject)
                                    saveProject()
                                }
                            }, valueRange = 0f..total.toFloat(), enabled = activeTextLayer != null)
                        Text("Text duration · ${timeText(draftTextDuration.toLong())}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        var textX by remember(activeTextLayer?.id, activeTextLayer?.transform?.x) {
                            mutableStateOf(activeTextLayer?.transform?.x ?: 0f)
                        }
                        var textY by remember(activeTextLayer?.id, activeTextLayer?.transform?.y) {
                            mutableStateOf(activeTextLayer?.transform?.y ?: 0f)
                        }
                        var textScale by remember(activeTextLayer?.id, activeTextLayer?.transform?.scaleX) {
                            mutableStateOf(activeTextLayer?.transform?.scaleX ?: 1f)
                        }
                        var textRotation by remember(activeTextLayer?.id, activeTextLayer?.transform?.rotationDegrees) {
                            mutableStateOf(activeTextLayer?.transform?.rotationDegrees ?: 0f)
                        }
                        Text("Text position X · ${String.format(Locale.US, "%.2f", textX)}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = textX, onValueChange = { textX = it }, valueRange = -1f..1f,
                            enabled = activeTextLayer != null, onValueChangeFinished = {
                                activeTextLayer?.let { layer ->
                                    rememberUndo()
                                    editorProject = TimelineEngine.updateText(editorProject, layer.copy(
                                        transform = layer.transform.copy(x = textX)
                                    ))
                                    projectHistory.commit(editorProject); saveProject()
                                }
                            })
                        Text("Text position Y · ${String.format(Locale.US, "%.2f", textY)}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = textY, onValueChange = { textY = it }, valueRange = -1f..1f,
                            enabled = activeTextLayer != null, onValueChangeFinished = {
                                activeTextLayer?.let { layer ->
                                    rememberUndo()
                                    editorProject = TimelineEngine.updateText(editorProject, layer.copy(
                                        transform = layer.transform.copy(y = textY)
                                    ))
                                    projectHistory.commit(editorProject); saveProject()
                                }
                            })
                        Text("Text scale · ${String.format(Locale.US, "%.2f", textScale)}x", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = textScale, onValueChange = { textScale = it }, valueRange = 0.2f..4f,
                            enabled = activeTextLayer != null, onValueChangeFinished = {
                                activeTextLayer?.let { layer ->
                                    rememberUndo()
                                    editorProject = TimelineEngine.updateText(editorProject, layer.copy(
                                        transform = layer.transform.copy(scaleX = textScale, scaleY = textScale)
                                    ))
                                    projectHistory.commit(editorProject); saveProject()
                                }
                            })
                        Text("Text rotation · ${textRotation.toInt()}°", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = textRotation, onValueChange = { textRotation = it }, valueRange = -180f..180f,
                            enabled = activeTextLayer != null, onValueChangeFinished = {
                                activeTextLayer?.let { layer ->
                                    rememberUndo()
                                    editorProject = TimelineEngine.updateText(editorProject, layer.copy(
                                        transform = layer.transform.copy(rotationDegrees = textRotation)
                                    ))
                                    projectHistory.commit(editorProject); saveProject()
                                }
                            })
                        Slider(value = draftTextDuration, onValueChange = { draftTextDuration = it },
                            onValueChangeFinished = {
                                activeTextLayer?.let { layer ->
                                    rememberUndo()
                                    editorProject = TimelineEngine.moveText(editorProject, layer.id,
                                        draftTextStart.toLong(), draftTextDuration.toLong())
                                    projectHistory.commit(editorProject)
                                    saveProject()
                                }
                            }, valueRange = 100f..total.toFloat().coerceAtLeast(100f), enabled = activeTextLayer != null)
                        Text("Text size · ${overlayTextSizeSp.toInt()} sp", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        var draftTextSize by remember(overlayTextSizeSp) { mutableStateOf(overlayTextSizeSp) }
                        Slider(value = draftTextSize, onValueChange = { draftTextSize = it }, onValueChangeFinished = {
                            rememberUndo(); overlayTextSizeSp = draftTextSize; saveProject()
                        }, valueRange = 12f..72f)
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf("White" to android.graphics.Color.WHITE, "Yellow" to android.graphics.Color.YELLOW,
                                "Red" to android.graphics.Color.RED, "Cyan" to android.graphics.Color.CYAN).forEach { (name, color) ->
                                ToolAction(name, true) { rememberUndo(); overlayTextColor = color; saveProject() }
                            }
                            ToolAction("Delete text", activeTextLayer != null) {
                                val layer = activeTextLayer ?: return@ToolAction
                                rememberUndo()
                                editorProject = TimelineEngine.deleteText(editorProject, layer.id)
                                if (overlayText == layer.text) overlayText = ""
                                if (selectedLaneClipId == layer.id) selectedLaneClipId = null
                                projectHistory.commit(editorProject); saveProject()
                                status = "Text layer deleted"
                            }
                        }
                    }
                    "Overlay" -> Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            ToolAction("＋ Add image", true) { overlayPicker.launch(arrayOf("image/*")) }
                            ToolAction("Remove image", (selectedLaneType == "Overlay" && selectedLaneClipId != null) || overlayImageUri != null) {
                                val id = selectedLaneClipId ?: editorProject.overlayLayers.firstOrNull { it.sourceUri == overlayImageUri }?.id
                                rememberUndo()
                                if (id != null) editorProject = TimelineEngine.deleteOverlay(editorProject, id)
                                restoreOverlayImage(null)
                                if (selectedLaneType == "Overlay") selectedLaneClipId = null
                                projectHistory.commit(editorProject); saveProject(); status = "Image overlay removed"
                            }
                        }
                        val activeImageLayer = editorProject.overlayLayers.firstOrNull { it.sourceUri == overlayImageUri }
                        var draftOverlayStart by remember(activeImageLayer?.id, activeImageLayer?.timelineStartMs) {
                            mutableStateOf((activeImageLayer?.timelineStartMs ?: 0L).toFloat())
                        }
                        var draftOverlayDuration by remember(activeImageLayer?.id, activeImageLayer?.durationMs) {
                            mutableStateOf((activeImageLayer?.durationMs ?: total).coerceAtLeast(1L).toFloat())
                        }
                        Text("Overlay start · ${timeText(draftOverlayStart.toLong())}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = draftOverlayStart, onValueChange = { draftOverlayStart = it },
                            onValueChangeFinished = {
                                activeImageLayer?.let { layer ->
                                    rememberUndo()
                                    editorProject = TimelineEngine.moveOverlay(editorProject, layer.id,
                                        draftOverlayStart.toLong(), draftOverlayDuration.toLong())
                                    projectHistory.commit(editorProject)
                                    saveProject()
                                }
                            }, valueRange = 0f..total.toFloat(), enabled = activeImageLayer != null)
                        Text("Overlay duration · ${timeText(draftOverlayDuration.toLong())}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = draftOverlayDuration, onValueChange = { draftOverlayDuration = it },
                            onValueChangeFinished = {
                                activeImageLayer?.let { layer ->
                                    rememberUndo()
                                    editorProject = TimelineEngine.moveOverlay(editorProject, layer.id,
                                        draftOverlayStart.toLong(), draftOverlayDuration.toLong())
                                    projectHistory.commit(editorProject)
                                    saveProject()
                                }
                            }, valueRange = 100f..total.toFloat().coerceAtLeast(100f), enabled = activeImageLayer != null)
                        var draftOverlayScale by remember(overlayImageUri, overlayScale) { mutableStateOf(overlayScale) }
                        var draftOverlayAlpha by remember(overlayImageUri, overlayAlpha) { mutableStateOf(overlayAlpha) }
                        Text("Overlay size · ${(draftOverlayScale * 100).toInt()}%", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = draftOverlayScale, onValueChange = { draftOverlayScale = it }, onValueChangeFinished = {
                            rememberUndo(); overlayScale = draftOverlayScale; applySelectedPreviewEffects(); saveProject()
                        }, valueRange = 0.1f..0.8f, enabled = overlayImageUri != null)
                        Text("Overlay opacity · ${(draftOverlayAlpha * 100).toInt()}%", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = draftOverlayAlpha, onValueChange = { draftOverlayAlpha = it }, onValueChangeFinished = {
                            rememberUndo(); overlayAlpha = draftOverlayAlpha; applySelectedPreviewEffects(); saveProject()
                        }, valueRange = 0.1f..1f, enabled = overlayImageUri != null)
                    }
                    "Speed" -> Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Playback speed  ·  ${String.format(Locale.US, "%.2f", selected?.speed ?: 1f)}x", color = Color.White, fontSize = 12.sp)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f).forEach { rate ->
                                ToolAction("${rate}x", selected != null) { setSelectedSpeed(rate) }
                            }
                        }
                        var rampRate by remember(selectedModelClip?.id) {
                            mutableStateOf(selectedModelClip?.speedPoints?.lastOrNull()?.multiplier ?: 2f)
                        }
                        Text("Custom speed curve · midpoint ${String.format(Locale.US, "%.2f", rampRate)}x", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = rampRate, onValueChange = { rampRate = it }, valueRange = 0.1f..8f,
                            enabled = selectedModelClip != null)
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            ToolAction("Apply 2-point ramp", selectedModelClip != null) { setSelectedSpeedRamp(rampRate) }
                            ToolAction("Reset curve", selectedModelClip != null) { resetSelectedSpeedRamp() }
                        }
                        Text("The ramp changes speed halfway through the source clip. Playback and export use the same source-time speed points. Pitch correction and optical-flow frame interpolation are not included.", color = Color(0xFF8993A1), fontSize = 10.sp)
                    }
                    "Adjust" -> Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Rotation · ${selected?.rotationDegrees?.toInt() ?: 0}°", color = Color.White, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf(0f, 90f, 180f, 270f).forEach { degrees ->
                                ToolAction("${degrees.toInt()}°", selected != null) { setSelectedRotation(degrees) }
                            }
                        }
                        var draftScale by remember(selected?.id, selected?.scale) { mutableStateOf(selected?.scale ?: 1f) }
                        Text("Video size / zoom · ${String.format(Locale.US, "%.2f", draftScale)}x", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = draftScale, onValueChange = { draftScale = it }, onValueChangeFinished = { setSelectedScale(draftScale) }, valueRange = 0.1f..5f, enabled = selected != null)
                        Text("Brightness · ${String.format(Locale.US, "%.2f", selected?.brightness ?: 0f)}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = draftBrightness, onValueChange = { draftBrightness = it }, onValueChangeFinished = { setSelectedColor(brightness = draftBrightness) }, valueRange = -1f..1f, enabled = selected != null)
                        Text("Contrast · ${String.format(Locale.US, "%.2f", selected?.contrast ?: 0f)}", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = draftContrast, onValueChange = { draftContrast = it }, onValueChangeFinished = { setSelectedColor(contrast = draftContrast) }, valueRange = -1f..1f, enabled = selected != null)
                        Text("Manual crop · drag the four preview handles to trim each edge independently", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        ToolAction("Reset crop", selected != null && (selected.cropInset > 0f || selected.cropLeft > 0f || selected.cropTop > 0f || selected.cropRight > 0f || selected.cropBottom > 0f)) {
                            setSelectedCrop(0f)
                        }
                        Text("Filter", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf("None", "B&W", "Invert").forEach { filter ->
                                ToolAction(filter, selected != null) { setSelectedFilter(filter) }
                            }
                        }
                        Text("Rotation, zoom, crop, brightness, contrast and basic filters are applied in preview and export.", color = Color(0xFF8993A1), fontSize = 10.sp)
                    }
                    "Keyframes" -> Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        var keyX by remember(selectedModelClip?.id, playhead) { mutableStateOf(selectedFrameTransform.x) }
                        var keyY by remember(selectedModelClip?.id, playhead) { mutableStateOf(selectedFrameTransform.y) }
                        var keyScale by remember(selectedModelClip?.id, playhead) { mutableStateOf((selectedFrameTransform.scaleX + selectedFrameTransform.scaleY) / 2f) }
                        var keyRotation by remember(selectedModelClip?.id, playhead) { mutableStateOf(selectedFrameTransform.rotationDegrees) }
                        var keyOpacity by remember(selectedModelClip?.id, playhead) { mutableStateOf(selectedFrameTransform.opacity) }
                        Text("Transform keyframes · " + timeText(playhead), color = Color.White, fontSize = 12.sp)
                        Text("Position X · " + String.format(Locale.US, "%.2f", keyX), color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = keyX, onValueChange = { keyX = it }, valueRange = -1f..1f, enabled = selectedModelClip != null)
                        Text("Position Y · " + String.format(Locale.US, "%.2f", keyY), color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = keyY, onValueChange = { keyY = it }, valueRange = -1f..1f, enabled = selectedModelClip != null)
                        Text("Scale · " + String.format(Locale.US, "%.2f", keyScale) + "x", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = keyScale, onValueChange = { keyScale = it }, valueRange = 0.1f..4f, enabled = selectedModelClip != null)
                        Text("Rotation · " + keyRotation.toInt() + "°", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = keyRotation, onValueChange = { keyRotation = it }, valueRange = -180f..180f, enabled = selectedModelClip != null)
                        Text("Opacity · " + (keyOpacity * 100).toInt() + "%", color = Color(0xFFB8C1CC), fontSize = 10.sp)
                        Slider(value = keyOpacity, onValueChange = { keyOpacity = it }, valueRange = 0f..1f, enabled = selectedModelClip != null)
                        ToolAction("＋ Add keyframe at playhead", selectedModelClip != null) {
                            selectedModelClip?.let { clip ->
                                rememberUndo()
                                val local = (playhead - clip.timelineStartMs).coerceIn(0L, clip.timelineLengthMs)
                                editorProject = TimelineEngine.setVideoTransformKeyframe(
                                    editorProject, clip.id, local,
                                    Transform2D(x = keyX, y = keyY, scaleX = keyScale, scaleY = keyScale,
                                        rotationDegrees = keyRotation, opacity = keyOpacity,
                                        fitMode = selectedFrameTransform.fitMode)
                                )
                                projectHistory.commit(editorProject)
                                saveProject()
                                status = "Transform keyframe added at " + timeText(playhead)
                            }
                        }
                        val keyedTextLayer = editorProject.textLayers.firstOrNull { it.text == overlayText }
                        val keyedImageLayer = editorProject.overlayLayers.firstOrNull { it.sourceUri == overlayImageUri }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ToolAction("Text opacity keyframe", keyedTextLayer != null) {
                                keyedTextLayer?.let { layer ->
                                    rememberUndo()
                                    val local = (playhead - layer.timelineStartMs).coerceIn(0L, layer.durationMs)
                                    editorProject = TimelineEngine.setTextOpacityKeyframe(editorProject, layer.id, local, keyOpacity)
                                    projectHistory.commit(editorProject); saveProject()
                                    status = "Text opacity keyframe added"
                                }
                            }
                            ToolAction("Image opacity keyframe", keyedImageLayer != null) {
                                keyedImageLayer?.let { layer ->
                                    rememberUndo()
                                    val local = (playhead - layer.timelineStartMs).coerceIn(0L, layer.durationMs)
                                    editorProject = TimelineEngine.setOverlayOpacityKeyframe(editorProject, layer.id, local, keyOpacity)
                                    projectHistory.commit(editorProject); saveProject()
                                    status = "Image opacity keyframe added"
                                }
                            }
                        }
                        Text("Keyframes interpolate position, scale, rotation and opacity between points. Move the playhead, change values, then add another keyframe.", color = Color(0xFF8993A1), fontSize = 10.sp)
                    }
                    "Export" -> Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Export resolution · ${exportHeight}p", color = Color.White, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf(720, 1080).forEach { height ->
                                ToolAction("${height}p", true) { exportHeight = height; saveProject(); status = "Export resolution set to ${height}p" }
                            }
                        }
                        Text("Frame rate · ${exportFps} fps", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf(24, 30, 60).forEach { fps ->
                                ToolAction("${fps} fps", true) { exportFps = fps; saveProject(); status = "Export frame rate set to ${fps} fps" }
                            }
                        }
                        Text("H.264 MP4 · local export · 720p/1080p compatibility presets", color = Color(0xFF8993A1), fontSize = 10.sp)
                    }
                    "Canvas" -> Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text("Canvas aspect ratio  ·  $canvasRatio", color = Color.White, fontSize = 12.sp)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf("Original", "16:9", "9:16", "1:1", "4:5", "4:3").forEach { ratioName ->
                                ToolAction(ratioName, true) {
                                    rememberUndo()
                                    canvasRatio = ratioName
                                    saveProject()
                                    status = "Preview canvas changed to $ratioName"
                                }
                            }
                        }
                        Text("The preview monitor now uses the selected canvas proportions. Source footage is fitted inside the canvas; use Adjust to zoom, rotate or crop the selected clip.", color = Color(0xFF8993A1), fontSize = 10.sp)
                    }
                }
                // Persistent editing tray: clip operations always target the selected canonical layer.
                val selectedVideoLayer = editorProject.videoTracks.flatten().firstOrNull { it.id == selectedLaneClipId }
                val selectedAudioLayer = editorProject.audioTracks.flatten().firstOrNull { it.id == selectedLaneClipId }
                val selectedTextLayer = editorProject.textLayers.firstOrNull { it.id == selectedLaneClipId }
                val selectedOverlayLayer = editorProject.overlayLayers.firstOrNull { it.id == selectedLaneClipId }
                Column(Modifier.fillMaxWidth().background(Color(0xFF111821)).padding(vertical = 5.dp)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        ToolAction("Import", true) { picker.launch(arrayOf("video/*", "image/*")) }
                        ToolAction("Audio", true) { audioPicker.launch(arrayOf("audio/*")) }
                        ToolAction("Text", true) { activeTool = "Text" }
                        ToolAction("Overlay", true) { overlayPicker.launch(arrayOf("image/*")) }
                        ToolAction("Speed", selectedVideoLayer != null) { activeTool = "Speed" }
                        ToolAction("Effects", selectedVideoLayer != null) { activeTool = "Effects" }
                        ToolAction("Export", true) { activeTool = "Export" }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${selectedLaneType} · ${selectedLaneClipId?.take(7) ?: "No clip selected"}",
                            color = Color(0xFF9AA7B6), fontSize = 9.sp, modifier = Modifier.padding(end = 4.dp))
                        ToolAction("Split", selectedLaneClipId != null && when (selectedLaneType) {
                            "Video" -> selectedVideoLayer?.let { playhead > it.timelineStartMs && playhead < it.timelineEndMs } == true
                            "Audio" -> selectedAudioLayer?.let { playhead > it.timelineStartMs && playhead < it.timelineEndMs } == true
                            "Text" -> selectedTextLayer?.let { playhead > it.timelineStartMs && playhead < it.timelineStartMs + it.durationMs } == true
                            "Overlay" -> selectedOverlayLayer?.let { playhead > it.timelineStartMs && playhead < it.timelineStartMs + it.durationMs } == true
                            else -> false
                        }) {
                            val id = selectedLaneClipId ?: return@ToolAction
                            rememberUndo()
                            val beforeSplit = editorProject
                            val splitPosition = playhead
                            val selectedKind = when (selectedLaneType) {
                                "Video" -> TrackKind.VIDEO
                                "Audio" -> TrackKind.AUDIO
                                "Text" -> TrackKind.TEXT
                                "Overlay" -> TrackKind.OVERLAY
                                else -> null
                            }
                            editorProject = selectedKind?.let {
                                TimelineEngine.splitLayer(beforeSplit, it, id, splitPosition)
                            } ?: beforeSplit
                            if (editorProject === beforeSplit || editorProject == beforeSplit) {
                                status = "Place the playhead inside the selected clip to split it"
                            } else {
                                projectHistory.commit(editorProject)
                                if (selectedLaneType == "Video") {
                                    val sourceUri = beforeSplit.videoTracks.flatten().firstOrNull { it.id == id }?.sourceUri
                                    val rightPart = editorProject.videoTracks.flatten().firstOrNull {
                                        it.id != id && it.sourceUri == sourceUri && it.timelineStartMs == splitPosition
                                    }
                                    if (rightPart != null) selectedLaneClipId = rightPart.id
                                    syncLegacyPrimaryClipsFromProject(selectedLaneClipId)
                                } else if (selectedLaneType == "Audio") {
                                    selectedLaneClipId = editorProject.audioTracks.flatten().firstOrNull {
                                        it.id != id && it.timelineStartMs == splitPosition
                                    }?.id ?: id
                                }
                                saveProject()
                                status = "Split $selectedLaneType at ${timeText(splitPosition)}"
                            }
                        }
                        ToolAction("Trim −0.5s", selectedVideoLayer != null || selectedAudioLayer != null ||
                            selectedTextLayer != null || selectedOverlayLayer != null) {
                            rememberUndo()
                            editorProject = when {
                                selectedVideoLayer != null -> TimelineEngine.trimVideo(editorProject, selectedVideoLayer.id,
                                    (selectedVideoLayer.sourceInMs + 500L).coerceAtMost(selectedVideoLayer.sourceOutMs - 100L),
                                    selectedVideoLayer.sourceOutMs)
                                selectedAudioLayer != null -> TimelineEngine.trimAudio(editorProject, selectedAudioLayer.id,
                                    (selectedAudioLayer.sourceInMs + 500L).coerceAtMost(selectedAudioLayer.sourceOutMs - 100L),
                                    selectedAudioLayer.sourceOutMs)
                                selectedTextLayer != null -> TimelineEngine.trimText(editorProject, selectedTextLayer.id,
                                    selectedTextLayer.timelineStartMs + 500L, selectedTextLayer.durationMs - 500L)
                                selectedOverlayLayer != null -> TimelineEngine.trimOverlay(editorProject, selectedOverlayLayer.id,
                                    selectedOverlayLayer.timelineStartMs + 500L, selectedOverlayLayer.durationMs - 500L)
                                else -> editorProject
                            }
                            projectHistory.commit(editorProject)
                            if (selectedVideoLayer != null) syncLegacyPrimaryClipsFromProject(selectedVideoLayer.id)
                            saveProject(); status = "Trimmed selected layer"
                        }
                        ToolAction("Trim +0.5s", selectedVideoLayer != null || selectedAudioLayer != null ||
                            selectedTextLayer != null || selectedOverlayLayer != null) {
                            rememberUndo()
                            editorProject = when {
                                selectedVideoLayer != null -> TimelineEngine.trimVideo(editorProject, selectedVideoLayer.id,
                                    selectedVideoLayer.sourceInMs, (selectedVideoLayer.sourceOutMs - 500L).coerceAtLeast(selectedVideoLayer.sourceInMs + 100L))
                                selectedAudioLayer != null -> TimelineEngine.trimAudio(editorProject, selectedAudioLayer.id,
                                    selectedAudioLayer.sourceInMs, (selectedAudioLayer.sourceOutMs - 500L).coerceAtLeast(selectedAudioLayer.sourceInMs + 100L))
                                selectedTextLayer != null -> TimelineEngine.trimText(editorProject, selectedTextLayer.id,
                                    selectedTextLayer.timelineStartMs, selectedTextLayer.durationMs + 500L)
                                selectedOverlayLayer != null -> TimelineEngine.trimOverlay(editorProject, selectedOverlayLayer.id,
                                    selectedOverlayLayer.timelineStartMs, selectedOverlayLayer.durationMs + 500L)
                                else -> editorProject
                            }
                            projectHistory.commit(editorProject)
                            if (selectedVideoLayer != null) syncLegacyPrimaryClipsFromProject(selectedVideoLayer.id)
                            saveProject(); status = "Adjusted selected layer duration"
                        }
                        ToolAction("Delete", selectedLaneClipId != null) {
                            val id = selectedLaneClipId ?: return@ToolAction
                            val kind = selectedLaneType
                            rememberUndo()
                            editorProject = when (kind) {
                                "Video" -> TimelineEngine.deleteVideo(editorProject, id, ripple = false)
                                "Audio" -> TimelineEngine.deleteAudio(editorProject, id)
                                "Text" -> TimelineEngine.deleteText(editorProject, id)
                                "Overlay" -> TimelineEngine.deleteOverlay(editorProject, id)
                                else -> editorProject
                            }
                            if (kind == "Text" && overlayText.isNotBlank()) overlayText = ""
                            if (kind == "Overlay") restoreOverlayImage(null)
                            projectHistory.commit(editorProject)
                            if (kind == "Video") syncLegacyPrimaryClipsFromProject()
                            selectedLaneClipId = null; selectedPipClipId = null
                            saveProject(); status = "Deleted selected layer"
                        }
                    }
                }
                if (isRecordingVoiceover) Text("● Recording voiceover · tap Stop voiceover when finished", color = Color(0xFFFF7373), fontSize = 10.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp))
                if (exporting) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { exportProgress },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                        color = Color(0xFF21D4A2),
                        trackColor = Color(0xFF303640)
                    )
                    Text(
                        if (exportProgress > 0f) "Exporting · ${(exportProgress * 100).toInt()}%" else "Preparing export…",
                        color = Color(0xFFB8C1CC), fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                    )
                }
                Text(status, color = Color(0xFF9299A5), fontSize = 10.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp))
            }
        }
        if (showProjectManager) {
            AlertDialog(
                onDismissRequest = { showProjectManager = false },
                title = { Text("Projects") },
                text = {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        OutlinedTextField(
                            value = projectNameDraft,
                            onValueChange = { projectNameDraft = it },
                            label = { Text("Project name") },
                            singleLine = true
                        )
                        TextButton(onClick = {
                            projectName = projectNameDraft.trim().ifBlank { "Untitled project" }
                            saveProject()
                            refreshProjectList()
                            status = "Project renamed"
                        }) { Text("Save name") }
                        Text("Saved projects", color = Color(0xFF8993A1), fontSize = 11.sp)
                        savedProjects.forEach { (id, name) ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (id == projectId) "✓  $name" else name,
                                    color = Color.White,
                                    modifier = Modifier.weight(1f).clickable {
                                        if (id != projectId) openProjectById(id)
                                        showProjectManager = false
                                    }.padding(vertical = 9.dp)
                                )
                                TextButton(onClick = { deleteProjectById(id) }, enabled = id != projectId) {
                                    Text("Delete")
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { createNewProject(); showProjectManager = false }) { Text("New project") }
                },
                dismissButton = {
                    TextButton(onClick = { showProjectManager = false }) { Text("Close") }
                }
            )
        }
    }


    @Composable
    private fun TimelineTracks(
        project: EditorProject,
        context: android.content.Context,
        scrollState: androidx.compose.foundation.ScrollState,
        pixelsPerSecond: Float,
        density: androidx.compose.ui.unit.Density,
        total: Long,
        playhead: Long,
        selectedClipId: String?,
        onAction: (String, String, Int, Long, Float) -> Unit
    ) {
        project.videoTracks.forEachIndexed { trackIndex, track ->
            val clips = track.sortedBy { it.timelineStartMs }
            TimelineLane(context, scrollState, pixelsPerSecond, density, total, playhead, selectedClipId,
                "V${trackIndex + 1}", if (trackIndex == 0) Color(0xFF4FA8F5) else Color(0xFFB69AF0),
                clips.map { Triple(it.timelineStartMs, it.timelineLengthMs, "${it.id}|${it.sourceUri.substringAfterLast('/').take(12)}|${it.sourceUri}|${it.sourceInMs}|${it.sourceOutMs}") },
                onSelect = { i -> clips.getOrNull(i)?.let { onAction("selectVideo", it.id, trackIndex, 0L, 0f) } },
                onMove = { i, delta, vertical -> clips.getOrNull(i)?.let { onAction("moveVideo", it.id, trackIndex, delta, vertical) } },
                onTrimStart = { i, delta -> clips.getOrNull(i)?.let { onAction("trimVideoStart", it.id, trackIndex, delta, 0f) } },
                onTrimEnd = { i, delta -> clips.getOrNull(i)?.let { onAction("trimVideoEnd", it.id, trackIndex, delta, 0f) } }
            )
        }
        project.audioTracks.forEachIndexed { trackIndex, track ->
            val clips = track.sortedBy { it.timelineStartMs }
            TimelineLane(context, scrollState, pixelsPerSecond, density, total, playhead, selectedClipId,
                "A${trackIndex + 1}", Color(0xFF55C99A),
                clips.map { Triple(it.timelineStartMs, it.sourceLengthMs, "${it.id}|${it.sourceUri.substringAfterLast('/').take(12)}") },
                onSelect = { i -> clips.getOrNull(i)?.let { onAction("selectAudio", it.id, trackIndex, 0L, 0f) } },
                onMove = { i, delta, _ -> clips.getOrNull(i)?.let { onAction("moveAudio", it.id, trackIndex, delta, 0f) } },
                onTrimStart = { i, delta -> clips.getOrNull(i)?.let { onAction("trimAudioStart", it.id, trackIndex, delta, 0f) } },
                onTrimEnd = { i, delta -> clips.getOrNull(i)?.let { onAction("trimAudioEnd", it.id, trackIndex, delta, 0f) } }
            )
        }
        val texts = project.textLayers.sortedBy { it.timelineStartMs }
        if (texts.isNotEmpty()) TimelineLane(context, scrollState, pixelsPerSecond, density, total, playhead, selectedClipId,
            "TEXT", Color(0xFFE3B85C), texts.map { Triple(it.timelineStartMs, it.durationMs, "${it.id}|T · ${it.text.take(16)}") },
            onSelect = { i -> texts.getOrNull(i)?.let { onAction("selectText", it.id, 0, 0L, 0f) } },
            onMove = { i, delta, _ -> texts.getOrNull(i)?.let { onAction("moveText", it.id, 0, delta, 0f) } },
            onTrimStart = { i, delta -> texts.getOrNull(i)?.let { onAction("trimTextStart", it.id, 0, delta, 0f) } },
            onTrimEnd = { i, delta -> texts.getOrNull(i)?.let { onAction("trimTextEnd", it.id, 0, delta, 0f) } }
        )
        val overlays = project.overlayLayers.sortedBy { it.timelineStartMs }
        if (overlays.isNotEmpty()) TimelineLane(context, scrollState, pixelsPerSecond, density, total, playhead, selectedClipId,
            "OVER", Color(0xFFB69AF0), overlays.map { Triple(it.timelineStartMs, it.durationMs, "${it.id}|▧ Overlay") },
            onSelect = { i -> overlays.getOrNull(i)?.let { onAction("selectOverlay", it.id, 0, 0L, 0f) } },
            onMove = { i, delta, _ -> overlays.getOrNull(i)?.let { onAction("moveOverlay", it.id, 0, delta, 0f) } },
            onTrimStart = { i, delta -> overlays.getOrNull(i)?.let { onAction("trimOverlayStart", it.id, 0, delta, 0f) } },
            onTrimEnd = { i, delta -> overlays.getOrNull(i)?.let { onAction("trimOverlayEnd", it.id, 0, delta, 0f) } }
        )
    }

    @Composable
    private fun TimelineLane(
                    context: android.content.Context,
                    timelineScrollState: androidx.compose.foundation.ScrollState,
                    lanePixelsPerSecond: Float,
                    laneDensity: androidx.compose.ui.unit.Density,
                    total: Long,
                    playhead: Long,
                    selectedLaneClipId: String?,
                    label: String,
                    tint: Color,
                    blocks: List<Triple<Long, Long, String>>,
                    onSelect: (Int) -> Unit,
                    onMove: (Int, Long, Float) -> Unit,
                    onTrimStart: (Int, Long) -> Unit,
                    onTrimEnd: (Int, Long) -> Unit
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, color = tint, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(34.dp))
                        Box(Modifier.weight(1f).height(36.dp).clipToBounds()) {
                            Row(
                                Modifier.fillMaxSize().horizontalScroll(timelineScrollState),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                            var previousEnd = 0L
                            blocks.forEachIndexed { blockIndex, block ->
                                val gap = (block.first - previousEnd).coerceAtLeast(0L)
                                if (gap > 0L) Spacer(Modifier.width(
                                    (gap / 1000f * lanePixelsPerSecond).coerceIn(0f, 12000f).dp
                                ))
                                var dragPx by remember(block.third) { mutableFloatStateOf(0f) }
                                var dragVerticalPx by remember(block.third) { mutableFloatStateOf(0f) }
                                var dragVisualPx by remember(block.third) { mutableFloatStateOf(0f) }
                                Box(
                                    Modifier.width((block.second.coerceAtLeast(800L) / 1000f * lanePixelsPerSecond)
                                        .coerceIn(38f, 12000f).dp)
                                        .height(32.dp)
                                        .graphicsLayer {
                                            translationX = dragVisualPx
                                            val lifted = if (dragVisualPx != 0f || dragVerticalPx != 0f) 1.045f else 1f
                                            scaleX = lifted
                                            scaleY = lifted
                                        }
                                        .zIndex(if (dragVisualPx != 0f || dragVerticalPx != 0f) 3f else 0f)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(tint.copy(alpha = if (selectedLaneClipId == block.third.substringBefore("|")) 0.42f else 0.22f))
                                        .border(if (selectedLaneClipId == block.third.substringBefore("|")) 2.dp else 1.dp,
                                            tint.copy(alpha = 0.85f), RoundedCornerShape(5.dp))
                                        .pointerInput(blockIndex, block.first, block.third, lanePixelsPerSecond) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { dragPx = 0f; dragVerticalPx = 0f; dragVisualPx = 0f; onSelect(blockIndex) },
                                                onDragEnd = {
                                                    val delta = (dragPx / (lanePixelsPerSecond * laneDensity.density) * 1000f).toLong()
                                                    val vertical = dragVerticalPx / laneDensity.density
                                                    dragVisualPx = 0f
                                                    dragVerticalPx = 0f
                                                    if (kotlin.math.abs(delta) >= 80L || kotlin.math.abs(vertical) >= 25f)
                                                        onMove(blockIndex, delta, vertical)
                                                    dragPx = 0f
                                                },
                                                onDragCancel = { dragPx = 0f; dragVerticalPx = 0f; dragVisualPx = 0f },
                                                onDrag = { change, amount ->
                                                    change.consume()
                                                    dragPx += amount.x
                                                    dragVerticalPx += amount.y
                                                    dragVisualPx = dragPx
                                                }
                                            )
                                        }
                                        .clickable { onSelect(blockIndex) }
                                        .padding(horizontal = 6.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (label.startsWith("V")) {
                                        val mediaParts = block.third.split("|")
                                        val mediaUri = mediaParts.getOrNull(2).orEmpty()
                                        val sourceInMs = mediaParts.getOrNull(3)?.toLongOrNull() ?: 0L
                                        val sourceOutMs = mediaParts.getOrNull(4)?.toLongOrNull() ?: (sourceInMs + block.second)
                                        val thumbnailFrames by produceState<List<android.graphics.Bitmap>>(emptyList(), mediaUri, sourceInMs, sourceOutMs) {
                                            value = withContext(Dispatchers.IO) {
                                                val frames = mutableListOf<android.graphics.Bitmap>()
                                                val retriever = MediaMetadataRetriever()
                                                try {
                                                    if (mediaUri.isNotBlank()) {
                                                        val parsed = Uri.parse(mediaUri)
                                                        if (mediaUri.startsWith("content://") || mediaUri.startsWith("file://")) {
                                                            retriever.setDataSource(context, parsed)
                                                            listOf(0.12f, 0.5f, 0.88f).forEach { fraction ->
                                                                retriever.getFrameAtTime(
                                                                    (sourceInMs + ((sourceOutMs - sourceInMs).coerceAtLeast(0L) * fraction).toLong()) * 1000L,
                                                                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                                                                )?.let { frames.add(it) }
                                                            }
                                                        }
                                                    }
                                                } catch (_: Exception) {
                                                } finally {
                                                    try { retriever.release() } catch (_: Exception) { }
                                                }
                                                frames
                                            }
                                        }
                                        if (thumbnailFrames.isNotEmpty()) {
                                            Row(Modifier.fillMaxSize()) {
                                                thumbnailFrames.forEach { frame ->
                                                    Image(frame.asImageBitmap(), null,
                                                        Modifier.weight(1f).fillMaxHeight(),
                                                        contentScale = ContentScale.Crop)
                                                }
                                            }
                                        } else {
                                            Text(block.third.substringAfter("|").substringBefore("|"),
                                                color = Color.White, fontSize = 8.sp, maxLines = 1,
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp))
                                        }
                                    } else {
                                        Text(block.third.substringAfter("|"), color = Color.White, fontSize = 8.sp, maxLines = 1,
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp))
                                    }
                                    var leftHandlePx = 0f
                                    var rightHandlePx = 0f
                                    Box(Modifier.align(Alignment.CenterStart).width(8.dp).fillMaxHeight()
                                        .background(tint.copy(alpha = 0.95f))
                                        .pointerInput(blockIndex, block.first, block.third) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { leftHandlePx = 0f; onSelect(blockIndex) },
                                                onDragEnd = {
                                                    val delta = (leftHandlePx / (lanePixelsPerSecond * laneDensity.density) * 1000f).toLong()
                                                    if (kotlin.math.abs(delta) >= 40L) onTrimStart(blockIndex, delta)
                                                    leftHandlePx = 0f
                                                },
                                                onDragCancel = { leftHandlePx = 0f },
                                                onDrag = { change, amount -> change.consume(); leftHandlePx += amount.x }
                                            )
                                        })
                                    Box(Modifier.align(Alignment.CenterEnd).width(8.dp).fillMaxHeight()
                                        .background(tint.copy(alpha = 0.95f))
                                        .pointerInput(blockIndex, block.second, block.third) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { rightHandlePx = 0f; onSelect(blockIndex) },
                                                onDragEnd = {
                                                    val delta = (rightHandlePx / (lanePixelsPerSecond * laneDensity.density) * 1000f).toLong()
                                                    if (kotlin.math.abs(delta) >= 40L) onTrimEnd(blockIndex, delta)
                                                    rightHandlePx = 0f
                                                },
                                                onDragCancel = { rightHandlePx = 0f },
                                                onDrag = { change, amount -> change.consume(); rightHandlePx += amount.x }
                                            )
                                        })
                                }
                                previousEnd = block.first + block.second
                            }
                            Spacer(Modifier.width((total / 1000f * lanePixelsPerSecond + 100f).dp))
                            }
                            val playheadDp = (playhead / 1000f * lanePixelsPerSecond).dp -
                                with(laneDensity) { timelineScrollState.value.toDp() }
                            Box(Modifier.offset(x = playheadDp).width(2.dp).fillMaxHeight()
                                .background(Color(0xFFFF5967)))
                        }
                    }
                }

    @Composable
    private fun SmallAction(symbol: String, label: String, enabled: Boolean = true, action: () -> Unit) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(46.dp).clickable(enabled = enabled, onClick = action).padding(vertical = 3.dp)) {
            Text(symbol, color = if (enabled) Color.White else Color(0xFF596575), fontSize = 19.sp)
            Text(label, color = if (enabled) Color(0xFF9AA7B6) else Color(0xFF596575), fontSize = 8.sp)
        }
    }

    @Composable
    private fun ToolAction(label: String, enabled: Boolean, action: () -> Unit) {
        Button(
            onClick = action,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF202A36), disabledContainerColor = Color(0xFF151B23)),
            shape = RoundedCornerShape(10.dp)
        ) { Text(label, fontSize = 11.sp, color = if (enabled) Color.White else Color(0xFF596575)) }
    }

    private fun timeText(ms: Long): String {
        val seconds = (ms.coerceAtLeast(0L) / 1000L)
        return String.format(Locale.US, "%02d:%02d", seconds / 60L, seconds % 60L)
    }
}