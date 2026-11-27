package com.mkscustomworks.proeditstudio

import android.content.ContentValues
import android.content.Intent
import android.media.MediaMetadataRetriever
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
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
    val id: Long = System.nanoTime()
) {
    val lengthMs: Long get() = (outMs - inMs).coerceAtLeast(0L)
}

class MainActivity : ComponentActivity() {
    private val clipState = mutableStateListOf<EditClip>()
    private val undoStates = ArrayDeque<List<EditClip>>()
    private val redoStates = ArrayDeque<List<EditClip>>()
    private var selectedClip by mutableIntStateOf(0)
    private var status by mutableStateOf("Import videos to start a project")
    private var exporting by mutableStateOf(false)
    private var exportProgress by mutableStateOf(0f)
    private var overlayText by mutableStateOf("")
    private var audioTrackUri by mutableStateOf<String?>(null)
    private var player: ExoPlayer? = null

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

    private fun rememberUndo() {
        undoStates.addLast(clipState.toList())
        while (undoStates.size > 80) undoStates.removeFirst()
        redoStates.clear()
    }

    private fun addVideos(uris: List<Uri>) {
        val fresh = uris.filter { uri -> clipState.none { it.uri == uri.toString() } }
        if (fresh.isEmpty()) return
        rememberUndo()
        fresh.forEach { uri ->
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            val duration = durationOf(uri)
            clipState.add(EditClip(uri.toString(), duration))
        }
        if (clipState.isNotEmpty()) {
            selectedClip = (clipState.size - fresh.size).coerceAtLeast(0)
            rebuildPlaylist(selectedClip, 0L)
            status = "${clipState.size} clips in timeline"
            saveProject()
        }
    }

    private fun rebuildPlaylist(index: Int = selectedClip, localPositionMs: Long = 0L, autoPlay: Boolean = false) {
        val p = player ?: return
        if (clipState.isEmpty()) {
            p.clearMediaItems()
            return
        }
        val items = clipState.map { clip ->
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(clip.inMs)
                .setEndPositionMs(clip.outMs)
                .build()
            MediaItem.Builder().setUri(Uri.parse(clip.uri)).setClippingConfiguration(clipping).build()
        }
        val target = index.coerceIn(0, items.lastIndex)
        p.setMediaItems(items, target, localPositionMs.coerceAtLeast(0L))
        p.prepare()
        if (autoPlay) p.play() else p.pause()
    }

    private fun seekTimeline(positionMs: Long) {
        if (clipState.isEmpty()) return
        var remaining = positionMs.coerceIn(0L, clipState.sumOf { it.lengthMs })
        var targetIndex = clipState.lastIndex
        var localPosition = clipState.last().lengthMs
        for (i in clipState.indices) {
            val length = clipState[i].lengthMs
            if (remaining <= length || i == clipState.lastIndex) {
                targetIndex = i
                localPosition = remaining.coerceIn(0L, length)
                break
            }
            remaining -= length
        }
        selectedClip = targetIndex
        player?.seekTo(targetIndex, localPosition)
    }

    private fun splitAtPlayhead() {
        val p = player ?: return
        val index = p.currentMediaItemIndex
        if (index !in clipState.indices) {
            status = "Select a clip and position the playhead inside it"
            return
        }
        val clip = clipState[index]
        val splitAt = (clip.inMs + p.currentPosition).coerceIn(clip.inMs, clip.outMs)
        if (splitAt - clip.inMs < 150L || clip.outMs - splitAt < 150L) {
            status = "Move the playhead farther inside the clip to split"
            return
        }
        rememberUndo()
        clipState[index] = clip.copy(outMs = splitAt)
        clipState.add(index + 1, clip.copy(inMs = splitAt, id = System.nanoTime()))
        selectedClip = index + 1
        rebuildPlaylist(selectedClip, 0L)
        saveProject()
        status = "Clip split at ${timeText(splitAt)}"
    }

    private fun trimSelected(newIn: Long? = null, newOut: Long? = null) {
        if (selectedClip !in clipState.indices) return
        val clip = clipState[selectedClip]
        val nextIn = (newIn ?: clip.inMs).coerceIn(0L, clip.outMs - 100L)
        val nextOut = (newOut ?: clip.outMs).coerceIn(nextIn + 100L, clip.durationMs)
        if (nextIn == clip.inMs && nextOut == clip.outMs) return
        rememberUndo()
        clipState[selectedClip] = clip.copy(inMs = nextIn, outMs = nextOut)
        rebuildPlaylist(selectedClip, 0L)
        saveProject()
        status = "Trim updated · ${timeText(nextOut - nextIn)}"
    }

    private fun deleteSelected() {
        if (selectedClip !in clipState.indices) return
        rememberUndo()
        clipState.removeAt(selectedClip)
        selectedClip = (selectedClip - 1).coerceAtLeast(0)
        rebuildPlaylist(selectedClip, 0L)
        saveProject()
        status = "Clip deleted"
    }

    private fun duplicateSelected() {
        if (selectedClip !in clipState.indices) return
        rememberUndo()
        val copy = clipState[selectedClip].copy(id = System.nanoTime())
        clipState.add(selectedClip + 1, copy)
        selectedClip++
        rebuildPlaylist(selectedClip, 0L)
        saveProject()
        status = "Clip duplicated"
    }

    private fun moveSelected(delta: Int) {
        val target = selectedClip + delta
        if (selectedClip !in clipState.indices || target !in clipState.indices) return
        rememberUndo()
        val item = clipState.removeAt(selectedClip)
        clipState.add(target, item)
        selectedClip = target
        rebuildPlaylist(selectedClip, 0L)
        saveProject()
        status = "Timeline order updated"
    }

    private fun undo() {
        if (undoStates.isEmpty()) return
        redoStates.addLast(clipState.toList())
        val prior = undoStates.removeLast()
        clipState.clear()
        clipState.addAll(prior)
        selectedClip = selectedClip.coerceIn(0, (clipState.size - 1).coerceAtLeast(0))
        rebuildPlaylist()
        saveProject()
        status = "Undo"
    }

    private fun redo() {
        if (redoStates.isEmpty()) return
        undoStates.addLast(clipState.toList())
        val next = redoStates.removeLast()
        clipState.clear()
        clipState.addAll(next)
        selectedClip = selectedClip.coerceIn(0, (clipState.size - 1).coerceAtLeast(0))
        rebuildPlaylist()
        saveProject()
        status = "Redo"
    }

    private fun saveProject() {
        val json = JSONArray()
        clipState.forEach { clip ->
            json.put(JSONObject().put("uri", clip.uri).put("duration", clip.durationMs)
                .put("in", clip.inMs).put("out", clip.outMs).put("id", clip.id))
        }
        getSharedPreferences("proeditstudio_project", MODE_PRIVATE).edit()
            .putString("clips", json.toString())
            .putString("audio_uri", audioTrackUri)
            .apply()
    }

    private fun restoreProject() {
        val preferences = getSharedPreferences("proeditstudio_project", MODE_PRIVATE)
        audioTrackUri = preferences.getString("audio_uri", null)
        val raw = preferences.getString("clips", null) ?: return
        try {
            val json = JSONArray(raw)
            for (i in 0 until json.length()) {
                val item = json.getJSONObject(i)
                val uri = item.getString("uri")
                clipState.add(EditClip(uri, item.getLong("duration"), item.getLong("in"), item.getLong("out"), item.optLong("id", System.nanoTime())))
            }
            status = if (clipState.isEmpty()) "Import videos to start a project" else "Project restored · ${clipState.size} clips"
        } catch (_: Exception) {
            clipState.clear()
            status = "Previous project could not be restored"
        }
    }

    private fun exportProject() {
        if (clipState.isEmpty() || exporting) return
        val outputDirectory = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: cacheDir
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            status = "Export failed: cannot create output folder"
            return
        }
        val output = File(outputDirectory, "ProEditStudio_${System.currentTimeMillis()}.mp4")
        val edited = clipState.map { clip ->
            val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(clip.inMs).setEndPositionMs(clip.outMs).build()
            val item = MediaItem.Builder().setUri(Uri.parse(clip.uri)).setClippingConfiguration(clipping).build()
            val builder = EditedMediaItem.Builder(item)
            if (overlayText.isNotBlank()) {
                val styled = android.text.SpannableString(overlayText)
                styled.setSpan(android.text.style.ForegroundColorSpan(android.graphics.Color.WHITE), 0, styled.length, android.text.SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
                val overlay = androidx.media3.effect.TextOverlay.createStaticTextOverlay(styled)
                builder.setEffects(androidx.media3.transformer.Effects(emptyList(), listOf(androidx.media3.effect.OverlayEffect(listOf(overlay)))))
            }
            builder.build()
        }
        val videoSequence = EditedMediaItemSequence.withAudioAndVideoFrom(edited)
        val sequences = mutableListOf(videoSequence)
        audioTrackUri?.let { trackUri ->
            val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.parse(trackUri)))
                .setRemoveVideo(true)
                .build()
            // A background music sequence must continue until the video sequence ends.
            // Without looping, short music files can make the composition terminate early
            // or produce an invalid duration when the edited video is longer.
            sequences.add(
                EditedMediaItemSequence.withAudioFrom(listOf(audioItem))
                    .buildUpon()
                    .setIsLooping(true)
                    .build()
            )
        }
        val composition = Composition.Builder(sequences).build()
        exporting = true
        status = "Preparing export…"
        exportProgress = 0f
        val transformer = Transformer.Builder(this).addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                runOnUiThread {
                    try {
                        if (!output.exists() || output.length() <= 0L) {
                            exporting = false
                            status = "Export failed: encoder produced an empty video file"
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
            override fun onProgress(composition: Composition, progress: androidx.media3.transformer.ProgressHolder) {
                runOnUiThread {
                    exportProgress = (progress.progress / 100f).coerceIn(0f, 1f)
                    status = "Exporting… ${progress.progress.coerceIn(0, 100)}%"
                }
            }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                runOnUiThread {
                    exporting = false
                    status = "Export failed: ${exportException.errorCodeName} · ${exportException.message ?: "unknown error"}"
                    output.delete()
                }
            }
        }).build()
        try {
            transformer.start(composition, output.absolutePath)
            status = "Exporting ${clipState.size} clips…"
        } catch (e: Exception) {
            exporting = false
            status = "Could not start export: ${e.message}"
        }
    }

    @Composable
    private fun EditorScreen() {
        val context = LocalContext.current
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) addVideos(uris)
        }
        val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
                audioTrackUri = uri.toString()
                saveProject()
                status = "Local music track added · included in export"
            }
        }
        val exo = remember {
            ExoPlayer.Builder(context).build().also { player = it }
        }
        DisposableEffect(exo) {
            onDispose { exo.release(); if (player === exo) player = null }
        }
        LaunchedEffect(clipState.size) {
            if (clipState.isNotEmpty() && exo.mediaItemCount == 0) rebuildPlaylist()
        }
        var isPlaying by remember { mutableStateOf(false) }
        var playhead by remember { mutableLongStateOf(0L) }
        LaunchedEffect(exo) {
            while (true) {
                isPlaying = exo.isPlaying
                val currentIndex = exo.currentMediaItemIndex
                playhead = if (currentIndex in clipState.indices) {
                    if (selectedClip != currentIndex) selectedClip = currentIndex
                    clipState.take(currentIndex).sumOf { it.lengthMs } + exo.currentPosition
                } else 0L
                delay(100L)
            }
        }
        val selected = clipState.getOrNull(selectedClip)
        val totalDuration = clipState.sumOf { it.lengthMs }
        Column(
            modifier = Modifier.fillMaxSize().background(Color(0xFF090D12)).safeDrawingPadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column {
                    Text("ProEditStudio", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("LOCAL VIDEO EDITOR", fontSize = 10.sp, color = Color(0xFF8B98A9), letterSpacing = 1.4.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallAction("↶", "Undo", undoStates.isNotEmpty()) { undo() }
                    SmallAction("↷", "Redo", redoStates.isNotEmpty()) { redo() }
                    Button(
                        onClick = { exportProject() },
                        enabled = clipState.isNotEmpty() && !exporting,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF20C5A0), contentColor = Color(0xFF06120F))
                    ) { Text(if (exporting) "Exporting…" else "Export") }
                }
            }

            Box(
                modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (clipState.isEmpty()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("▶", fontSize = 38.sp, color = Color(0xFF20C5A0))
                        Text("Your preview appears here", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("Import multiple videos to build your timeline", color = Color(0xFF9AA7B6), fontSize = 12.sp)
                    }
                } else {
                    AndroidView(
                        factory = { viewContext ->
                            PlayerView(viewContext).apply {
                                useController = false
                                player = exo
                                setShutterBackgroundColor(android.graphics.Color.BLACK)
                            }
                        },
                        update = { it.player = exo },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(timeText(playhead), color = Color.White, fontSize = 12.sp)
                Spacer(Modifier.width(16.dp))
                SmallAction("⏮", "Previous", clipState.isNotEmpty()) {
                    val index = (exo.currentMediaItemIndex - 1).coerceAtLeast(0)
                    exo.seekTo(index, 0L)
                }
                SmallAction(if (isPlaying) "Ⅱ" else "▶", "Play/Pause", clipState.isNotEmpty()) {
                    if (exo.isPlaying) exo.pause() else exo.play()
                }
                SmallAction("⏭", "Next", clipState.isNotEmpty()) {
                    val index = (exo.currentMediaItemIndex + 1).coerceAtMost((clipState.size - 1).coerceAtLeast(0))
                    exo.seekTo(index, 0L)
                }
                Spacer(Modifier.width(16.dp))
                Text(timeText(totalDuration), color = Color(0xFF9AA7B6), fontSize = 12.sp)
            }

            Divider(color = Color(0xFF27313D))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("TIMELINE", color = Color(0xFF8E9AAA), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Text("${clipState.size} clips · ${timeText(totalDuration)}", color = Color(0xFF9AA7B6), fontSize = 11.sp)
                Button(onClick = { picker.launch(arrayOf("video/*")) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF202A36))) {
                    Text("+ Add", color = Color.White)
                }
            }
            Slider(
                value = playhead.toFloat().coerceIn(0f, totalDuration.coerceAtLeast(1L).toFloat()),
                onValueChange = { seekTimeline(it.toLong()) },
                valueRange = 0f..totalDuration.coerceAtLeast(1L).toFloat(),
                enabled = clipState.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(22.dp)
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(100.dp)) {
                itemsIndexed(clipState, key = { _, clip -> clip.id }) { index, clip ->
                    val thumbnail by produceState<android.graphics.Bitmap?>(
                        initialValue = null, key1 = clip.uri, key2 = clip.inMs
                    ) {
                        value = withContext(Dispatchers.IO) {
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(context, Uri.parse(clip.uri))
                                retriever.getFrameAtTime(clip.inMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            } catch (_: Exception) {
                                null
                            } finally {
                                try { retriever.release() } catch (_: Exception) { }
                            }
                        }
                    }
                    Card(
                        modifier = Modifier.width(150.dp).height(92.dp).clickable {
                            selectedClip = index
                            exo.seekTo(index, 0L)
                            exo.pause()
                        }.then(if (index == selectedClip) Modifier.border(2.dp, Color(0xFF20C5A0), RoundedCornerShape(10.dp)) else Modifier),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B232D)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            if (thumbnail != null) {
                                Image(
                                    bitmap = thumbnail!!.asImageBitmap(),
                                    contentDescription = "Video clip ${index + 1} thumbnail",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(Modifier.fillMaxSize().background(Color(0xFF263341)), contentAlignment = Alignment.Center) {
                                    Text("VIDEO", color = Color(0xFF9AA7B6), fontSize = 10.sp)
                                }
                            }
                            Column(
                                modifier = Modifier.fillMaxSize().padding(6.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "${index + 1}",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(Color(0xCC090D12)).padding(horizontal = 6.dp, vertical = 3.dp)
                                )
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(Color(0xCC090D12)).padding(horizontal = 5.dp, vertical = 3.dp)) {
                                    Text(timeText(clip.lengthMs), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${timeText(clip.inMs)} – ${timeText(clip.outMs)}", color = Color(0xFFD5DEE8), fontSize = 8.sp)
                                }
                            }
                        }
                    }
                }
            }

            if (selected != null) {
                var draftIn by remember(selected.id, selected.inMs, selected.outMs) { mutableLongStateOf(selected.inMs) }
                var draftOut by remember(selected.id, selected.inMs, selected.outMs) { mutableLongStateOf(selected.outMs) }
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF151B23)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("TRIM SELECTED CLIP", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Text(timeText(selected.lengthMs), color = Color(0xFF20C5A0), fontSize = 12.sp)
                    }
                    Text("Start · ${timeText(selected.inMs)}", color = Color(0xFFB8C3D0), fontSize = 11.sp)
                    Slider(
                        value = draftIn.toFloat().coerceIn(0f, selected.durationMs.toFloat()),
                        onValueChange = { value -> draftIn = value.toLong().coerceIn(0L, draftOut - 100L) },
                        onValueChangeFinished = { trimSelected(newIn = draftIn) },
                        valueRange = 0f..selected.durationMs.toFloat()
                    )
                    Text("End · ${timeText(selected.outMs)}", color = Color(0xFFB8C3D0), fontSize = 11.sp)
                    Slider(
                        value = draftOut.toFloat().coerceIn(0f, selected.durationMs.toFloat()),
                        onValueChange = { value -> draftOut = value.toLong().coerceIn(draftIn + 100L, selected.durationMs) },
                        onValueChangeFinished = { trimSelected(newOut = draftOut) },
                        valueRange = 0f..selected.durationMs.toFloat()
                    )
                }
            } else {
                Text("Add videos to begin editing.", color = Color(0xFF9AA7B6), fontSize = 12.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { audioPicker.launch(arrayOf("audio/*")) }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF202A36))) {
                    Text(if (audioTrackUri == null) "+ Local music" else "Replace music", color = Color.White)
                }
                if (audioTrackUri != null) {
                    Text("Music track added", color = Color(0xFF20C5A0), fontSize = 11.sp, modifier = Modifier.weight(1f))
                    SmallAction("×", "Remove", true) {
                        audioTrackUri = null
                        saveProject()
                        status = "Music track removed"
                    }
                } else {
                    Text("Optional audio file · mixed into export", color = Color(0xFF9AA7B6), fontSize = 10.sp)
                }
            }
            OutlinedTextField(
                value = overlayText,
                onValueChange = { overlayText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Optional title overlay (included in export)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                ToolAction("Split", selected != null) { splitAtPlayhead() }
                ToolAction("Duplicate", selected != null) { duplicateSelected() }
                ToolAction("Delete", selected != null) { deleteSelected() }
                ToolAction("Move ←", selectedClip > 0) { moveSelected(-1) }
                ToolAction("Move →", selectedClip < clipState.lastIndex) { moveSelected(1) }
                ToolAction("Reset trim", selected != null) {
                    if (selected != null) trimSelected(newIn = 0L, newOut = selected.durationMs)
                }
            }
            Text(status, color = Color(0xFF9AA7B6), fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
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