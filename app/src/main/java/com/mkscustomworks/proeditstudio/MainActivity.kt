package com.mkscustomworks.proeditstudio

import android.app.Activity
import android.content.ClipData
import android.view.DragEvent
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.widget.ImageView
import android.util.LruCache
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.transformer.Effects
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

@UnstableApi
class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var playerView: PlayerView
    private lateinit var timeline: SeekBar
    private lateinit var timeLabel: TextView
    private lateinit var clipLabel: TextView
    private lateinit var statusLabel: TextView
    private lateinit var exportButton: Button
    private lateinit var playButton: Button
    private lateinit var progress: ProgressBar
    private lateinit var toolPanel: LinearLayout
    private lateinit var trimStartSeek: SeekBar
    private lateinit var trimEndSeek: SeekBar
    private var isChangingTrim = false
    private var player: ExoPlayer? = null
    private var selectedUri: Uri? = null
    private val clipUris = mutableListOf<Uri>()
    private val clipStartMs = mutableListOf<Long>()
    private val clipEndMs = mutableListOf<Long>()
    private val clipSourceDurationMs = mutableListOf<Long>()
    private data class EditSnapshot(val uris: List<Uri>, val starts: List<Long>, val ends: List<Long>, val durations: List<Long>, val selected: Int)
    private val undoHistory = ArrayDeque<EditSnapshot>()
    private val redoHistory = ArrayDeque<EditSnapshot>()
    private var lastStableSnapshot: EditSnapshot? = null
    private var selectedClipIndex = 0
    private val transitionTypes = mutableMapOf<Int, String>()
    private var overlayText: String = ""
    private lateinit var clipListPanel: LinearLayout
    private lateinit var timelineViewport: FrameLayout
    private lateinit var timelineScroll: HorizontalScrollView
    private lateinit var timelineContent: LinearLayout
    private lateinit var timelinePlayhead: View
    private var durationMs = 0L
    private var transitionFadeBoundary = -1
    private var trimStartMs = 0L
    private var trimEndMs = 0L
    private var isScrubbing = false
    private var lastTimelineLabelUpdateMs = 0L

    private class FadeToBlackOverlay(
        private val clipDurationUs: Long,
        private val fadeOut: Boolean,
        private val fadeDurationUs: Long = 450_000L
    ) : CanvasOverlay(true) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
            val activeFadeDurationUs = if (clipDurationUs > 0L) minOf(fadeDurationUs, clipDurationUs) else fadeDurationUs
            val alphaFraction = if (fadeOut) {
                val fadeStartUs = (clipDurationUs - activeFadeDurationUs).coerceAtLeast(0L)
                ((presentationTimeUs - fadeStartUs).toFloat() / activeFadeDurationUs).coerceIn(0f, 1f)
            } else {
                (1f - presentationTimeUs.toFloat() / activeFadeDurationUs).coerceIn(0f, 1f)
            }
            paint.alpha = (alphaFraction * 255f).toInt()
            canvas.drawRect(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat(), paint)
        }
    }
    private var transformer: Transformer? = null
    private val handler = Handler(Looper.getMainLooper())
    // Decode timeline previews off the UI thread and keep only small, reusable frames in memory.
    private val thumbnailExecutor = Executors.newFixedThreadPool(2)
    private val thumbnailCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val ticker = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && durationMs > 0 && !isScrubbing) {
                val windowIndex = p.currentMediaItemIndex.coerceAtLeast(0)
                val windowPosition = p.currentPosition.coerceAtLeast(0L)
                val position = projectPositionMs(p, windowIndex, windowPosition)
                // Drive the playhead at display cadence; update text/SeekBar less often to avoid UI churn.
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastTimelineLabelUpdateMs >= 100L || !p.isPlaying) {
                    timeline.progress = ((position.toDouble() / durationMs) * 1000).toInt().coerceIn(0, 1000)
                    timeLabel.text = "${formatTime(position)} / ${formatTime(durationMs)}"
                    lastTimelineLabelUpdateMs = now
                }
                if (::timelineViewport.isInitialized) updateTimelinePlayhead(position, p.isPlaying)
                val windowDuration = getWindowDurationMs(p, windowIndex)
                val remaining = windowDuration - windowPosition
                if (clipUris.size == 1 && trimEndMs > 0L && position >= trimEndMs && p.isPlaying) {
                    p.pause()
                    p.seekTo(trimStartMs)
                    playButton.text = "Play"
                }
                if (p.isPlaying && windowIndex < clipUris.lastIndex &&
                    transitionTypes[windowIndex] == "Fade" && remaining > 0L && remaining <= 450L &&
                    transitionFadeBoundary != windowIndex) {
                    transitionFadeBoundary = windowIndex
                    playerView.animate().cancel()
                    playerView.animate().alpha(0f).setDuration(remaining.coerceAtLeast(100L)).start()
                }
            }
            val activePlayer = player
            handler.postDelayed(this, if (activePlayer?.isPlaying == true && !isScrubbing) 16L else 120L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
        handler.post(ticker)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun makeText(value: String, size: Float = 14f, color: Int = Color.WHITE): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
        }

    private fun makeButton(value: String, action: () -> Unit): Button =
        Button(this).apply {
            text = value
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            minHeight = dp(42)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.rgb(43, 50, 62))
                setStroke(dp(1), Color.rgb(65, 76, 92))
            }
            elevation = dp(1).toFloat()
            setOnClickListener { action() }
        }

    private fun baseScreen(titleText: String) {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(20))
            setBackgroundColor(Color.rgb(16, 19, 24))
        }
        val title = makeText(titleText, 25f)
        title.setTypeface(null, android.graphics.Typeface.BOLD)
        root.addView(title)
        val subtitle = makeText("Offline-first video editing", 13f, Color.LTGRAY)
        subtitle.setPadding(0, dp(3), 0, dp(16))
        root.addView(subtitle)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        scroll.addView(root)
        setContentView(scroll)
    }

    private fun showHome() {
        baseScreen("ProEditStudio")
        root.addView(makeText("Your next video starts here", 18f))
        root.addView(makeText("Import a video from your phone to start editing. Your source video stays on your device.", 14f, Color.LTGRAY).apply {
            setPadding(0, dp(8), 0, dp(20))
        })
        root.addView(makeButton("＋  Create project · Import videos") { openVideoPicker() }, matchWidth())
        if (getSharedPreferences("editor_projects", MODE_PRIVATE).contains("last_project")) {
            root.addView(makeButton("↻  Resume last project") { restoreLastProject() }, matchWidth().apply { topMargin = dp(8) })
        }
        root.addView(makeText("Current tools", 17f).apply { setPadding(0, dp(28), 0, dp(8)) })
        root.addView(makeText("• Multiple video clips on one timeline\n• Per-clip trim, split, delete and reorder\n• Undo and redo editing history\n• Automatically saved local projects\n• MP4 export with each clip's edits applied", 14f, Color.rgb(190, 198, 210)))
    }

    private fun matchWidth(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun openVideoPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_VIDEO)
    }

    @Deprecated("Uses Android document picker for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_VIDEO && resultCode == RESULT_OK) {
            val picked = mutableListOf<Uri>()
            data?.clipData?.let { clips -> for (i in 0 until clips.itemCount) picked.add(clips.getItemAt(i).uri) }
            data?.data?.let { if (picked.isEmpty()) picked.add(it) }
            if (picked.isEmpty()) return
            picked.distinct().forEach { uri ->
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) { }
            }
            val incoming = picked.distinct()
            if (::clipListPanel.isInitialized && clipUris.isNotEmpty()) {
                val additions = incoming.filterNot { clipUris.contains(it) }
                additions.forEach { uri ->
                    clipUris.add(uri); clipStartMs.add(0L); clipEndMs.add(-1L); clipSourceDurationMs.add(-1L)
                }
                if (additions.isNotEmpty()) { commitEdit(); rebuildPlaylist() }
            } else openEditor(incoming)
        }
    }

    private fun openEditor(uris: List<Uri>) {
        player?.release()
        clipUris.clear()
        clipUris.addAll(uris)
        clipStartMs.clear(); clipEndMs.clear(); clipSourceDurationMs.clear()
        repeat(clipUris.size) { clipStartMs.add(0L); clipEndMs.add(-1L); clipSourceDurationMs.add(-1L) }
        undoHistory.clear(); redoHistory.clear()
        lastStableSnapshot = snapshotEdits()
        transitionTypes.clear()
        overlayText = ""
        selectedUri = clipUris.getOrNull(selectedClipIndex) ?: clipUris.firstOrNull()
        durationMs = 0L
        trimStartMs = 0L
        trimEndMs = 0L
        baseScreen("ProEditStudio")
        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(makeButton("‹  Back to projects") { player?.release(); player = null; clipUris.clear(); showHome() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
        topRow.addView(makeButton("Undo") { undoEdit() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.65f))
        topRow.addView(makeButton("Redo") { redoEdit() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.65f))
        topRow.addView(makeButton("＋ Add videos") { openVideoPicker() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(topRow)

        playerView = PlayerView(this).apply {
            useController = false
            setBackgroundColor(Color.BLACK)
        }
        root.addView(playerView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220)).apply {
            topMargin = dp(8)
            bottomMargin = dp(10)
        })

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        playButton = makeButton("Play") {
            val p = player ?: return@makeButton
            if (p.isPlaying) {
                p.pause()
                playButton.text = "Play"
            } else {
                if (trimEndMs > 0 && p.currentPosition >= trimEndMs) p.seekTo(trimStartMs)
                p.play()
                playButton.text = "Pause"
            }
        }
        controls.addView(playButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        controls.addView(makeButton("Restart") {
            player?.seekTo(trimStartMs)
            player?.pause()
            playButton.text = "Play"
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(controls)

        timeLabel = makeText("00:00 / 00:00", 12f, Color.LTGRAY)
        timeLabel.setPadding(0, dp(8), 0, 0)
        root.addView(timeLabel)
        timeline = SeekBar(this).apply { max = 1000; visibility = View.GONE }
        root.addView(makeText("TIMELINE", 12f, Color.rgb(155, 190, 225)).apply { setPadding(0, dp(12), 0, dp(5)) })
        clipListPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8)); setBackgroundColor(Color.rgb(31, 35, 43)) }
        root.addView(clipListPanel, matchWidth())
        refreshClipList()

        root.addView(makeText("TRIM CLIP", 16f).apply {
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(4))
        })
        clipLabel = makeText("Start 00:00   •   End 00:00", 13f, Color.LTGRAY)
        root.addView(clipLabel)
        val trimRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        trimRow.addView(makeButton("Set start here") { setTrimStart() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        trimRow.addView(makeButton("Set end here") { setTrimEnd() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(trimRow)

        // Dual range controls make the selected in/out points visible and adjustable.
        root.addView(makeText("IN POINT", 11f, Color.rgb(125, 190, 255)))
        trimStartSeek = SeekBar(this).apply { max = 1000; isEnabled = false }
        root.addView(trimStartSeek)
        root.addView(makeText("OUT POINT", 11f, Color.rgb(125, 190, 255)))
        trimEndSeek = SeekBar(this).apply { max = 1000; progress = 1000; isEnabled = false }
        root.addView(trimEndSeek)

        root.addView(makeText("EDIT TOOLS", 16f).apply {
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(4))
        })
        val toolScroller = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val toolRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Trim", "Split", "Speed", "Audio", "Text", "Filters", "Canvas").forEach { tool ->
            toolRow.addView(makeButton(tool) { showTool(tool) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(5)
                })
        }
        toolScroller.addView(toolRow)
        root.addView(toolScroller)
        toolPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(Color.rgb(29, 37, 49))
        }
        root.addView(toolPanel, matchWidth())
        showTool("Trim")

        root.addView(makeText("EXPORT", 16f).apply {
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(18), 0, dp(4))
        })
        root.addView(makeText("MP4 video • H.264 • Original frame size and frame rate", 12f, Color.LTGRAY))
        exportButton = makeButton("Export movie  →") { exportVideo() }.apply {
            textSize = 15f
            setBackground(GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.rgb(35, 112, 210))
            })
        }
        root.addView(exportButton, matchWidth().apply { topMargin = dp(8) })
        progress = ProgressBar(this).apply { visibility = View.GONE; isIndeterminate = true }
        root.addView(progress)
        statusLabel = makeText("Loading video…", 12f, Color.rgb(155, 205, 255))
        statusLabel.setPadding(0, dp(8), 0, 0)
        root.addView(statusLabel)

        val exo = ExoPlayer.Builder(this).build()
        player = exo
        playerView.player = exo
        exo.setMediaItems(buildClippedMediaItems())
        exo.prepare()
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    updateProjectDuration(exo)
                    for (i in clipUris.indices) {
                        val itemDuration = getWindowDurationMs(exo, i)
                        if (itemDuration > 0L) {
                            val sourceStart = clipStartMs[i]
                            if (clipSourceDurationMs[i] <= 0L || clipSourceDurationMs[i] < sourceStart + itemDuration) {
                                clipSourceDurationMs[i] = sourceStart + itemDuration
                            }
                            if (clipEndMs[i] < 0L) clipEndMs[i] = sourceStart + itemDuration
                        }
                    }
                    saveLastProject()
                    lastStableSnapshot = snapshotEdits()
                    syncSelectedTrimUi()
                    statusLabel.text = "Project ready: " + clipUris.size + " editable clips"
                } else if (playbackState == Player.STATE_ENDED) {
                    playButton.text = "Play"
                }
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                selectedClipIndex = exo.currentMediaItemIndex.coerceIn(0, (clipUris.size - 1).coerceAtLeast(0))
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && selectedClipIndex > 0 &&
                    transitionTypes[selectedClipIndex - 1] == "Fade") {
                    playerView.alpha = 0f
                    playerView.animate().alpha(1f).setDuration(450L).start()
                } else {
                    playerView.animate().cancel()
                    playerView.alpha = 1f
                }
                transitionFadeBoundary = -1
                if (!isScrubbing) refreshClipList()
                syncSelectedTrimUi()
            }
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                updateProjectDuration(exo)
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                statusLabel.text = "Couldn't play this video format: ${error.message ?: "unknown error"}"
            }
        })
    }

    private fun loadClipThumbnails(uri: Uri, imageViews: List<ImageView>) {
        if (imageViews.isEmpty()) return
        val uriKey = uri.toString()
        val keys = imageViews.indices.map { "$uriKey#frame$it" }
        imageViews.forEachIndexed { index, imageView ->
            val key = keys[index]
            imageView.tag = key
            val cached = thumbnailCache.get(key)
            if (cached != null) imageView.setImageBitmap(cached)
        }
        if (keys.all { thumbnailCache.get(it) != null }) return

        thumbnailExecutor.execute {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(this, uri)
                val durationUs = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L) * 1000L
                imageViews.indices.forEach { index ->
                    val key = keys[index]
                    if (thumbnailCache.get(key) == null) {
                        val fraction = when (index) {
                            0 -> 0.02
                            1 -> 0.34
                            2 -> 0.67
                            else -> 0.95
                        }
                        val timeUs = (durationUs * fraction).toLong().coerceAtLeast(0L)
                        val frame = try {
                            if (android.os.Build.VERSION.SDK_INT >= 27) {
                                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 150)
                            } else {
                                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let {
                                    val scaled = Bitmap.createScaledBitmap(it, 240, 150, true)
                                    if (scaled !== it) it.recycle()
                                    scaled
                                }
                            }
                        } catch (_: Exception) { null }
                        if (frame != null) {
                            thumbnailCache.put(key, frame)
                            handler.post {
                                val target = imageViews.getOrNull(index)
                                if (target != null && target.tag == key) target.setImageBitmap(frame)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Some cloud-backed or unsupported media providers cannot supply preview frames.
            } finally {
                try { retriever.release() } catch (_: Exception) { }
            }
        }
    }

    private fun refreshClipList() {
        if (!::clipListPanel.isInitialized) return
        clipListPanel.removeAllViews()
        timelineViewport = FrameLayout(this)
        timelineScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
        }
        timelineContent = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timelineScroll.addView(timelineContent)
        timelineViewport.addView(timelineScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Wide transparent drag target with a thin red center line. The timeline itself remains horizontally scrollable.
        timelinePlayhead = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            elevation = dp(16).toFloat()
            isClickable = true
            // Wide hit target: users can reliably grab the playhead without hitting a 2dp line.
            addView(View(this@MainActivity).apply {
                setBackgroundColor(Color.rgb(255, 65, 75))
                elevation = dp(2).toFloat()
            }, FrameLayout.LayoutParams(dp(3), dp(98), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(View(this@MainActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(5).toFloat()
                    setColor(Color.rgb(255, 65, 75))
                }
            }, FrameLayout.LayoutParams(dp(18), dp(7), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        timelineViewport.addView(timelinePlayhead, FrameLayout.LayoutParams(dp(56), dp(108), Gravity.TOP or Gravity.LEFT))
        timelinePlayhead.setOnTouchListener { handle, event ->
            val p = player
            if (p == null || durationMs <= 0L || timelineContent.width <= 0) return@setOnTouchListener true
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    isScrubbing = true
                    handle.parent?.requestDisallowInterceptTouchEvent(true)
                    p.pause()
                    playButton.text = "Play"
                    true
                }
                android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_UP -> {
                    val screen = IntArray(2)
                    timelineViewport.getLocationOnScreen(screen)
                    val viewportX = (event.rawX - screen[0]).coerceIn(0f, timelineViewport.width.toFloat())
                    val contentX = (viewportX + timelineScroll.scrollX).coerceIn(0f, timelineContent.width.toFloat())
                    val target = timelinePositionForX(contentX)
                    seekProjectPosition(p, target)
                    updateTimelinePlayhead(target, false)
                    if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                        isScrubbing = false
                        handle.parent?.requestDisallowInterceptTouchEvent(false)
                        refreshClipList()
                        updateTimelinePlayhead(target, false)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    isScrubbing = false
                    handle.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                else -> true
            }
        }
        clipListPanel.addView(timelineViewport, matchWidth())
        val cards = timelineContent
        clipUris.forEachIndexed { index, uri ->
            val clipColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(5), dp(5), dp(5), dp(5))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(if (index == selectedClipIndex) Color.rgb(31, 76, 126) else Color.rgb(40, 45, 54))
                    setStroke(dp(if (index == selectedClipIndex) 2 else 1), if (index == selectedClipIndex) Color.rgb(105, 180, 255) else Color.rgb(75, 84, 99))
                }
                tag = index
                setOnClickListener {
                    selectedClipIndex = index
                    player?.seekTo(index, 0L)
                    player?.pause()
                    playButton.text = "Play"
                    refreshClipList()
                    syncSelectedTrimUi()
                }
                setOnLongClickListener {
                    val dragData = ClipData.newPlainText("clip-index", index.toString())
                    startDragAndDrop(dragData, View.DragShadowBuilder(this), index, 0)
                    true
                }
                setOnDragListener { target, event ->
                    when (event.action) {
                        DragEvent.ACTION_DRAG_STARTED -> event.clipDescription?.hasMimeType("text/plain") == true
                        DragEvent.ACTION_DRAG_ENTERED -> { target.alpha = 0.65f; true }
                        DragEvent.ACTION_DRAG_EXITED -> { target.alpha = 1f; true }
                        DragEvent.ACTION_DROP -> {
                            val from = event.localState as? Int
                            val to = target.tag as? Int
                            if (from != null && to != null && from in clipUris.indices && to in clipUris.indices && from != to) {
                                val moving = clipUris.removeAt(from); clipUris.add(to, moving)
                                val a = clipStartMs.removeAt(from); clipStartMs.add(to, a)
                                val b = clipEndMs.removeAt(from); clipEndMs.add(to, b)
                                val d = clipSourceDurationMs.removeAt(from); clipSourceDurationMs.add(to, d)
                                selectedClipIndex = to
                                commitEdit()
                                rebuildPlaylist()
                            }
                            target.alpha = 1f
                            true
                        }
                        DragEvent.ACTION_DRAG_ENDED -> { target.alpha = 1f; true }
                        else -> true
                    }
                }
            }
            val frames = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val thumbnailViews = mutableListOf<ImageView>()
            repeat(4) {
                val thumb = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(Color.rgb(22, 26, 32))
                    contentDescription = "Video thumbnail"
                }
                thumbnailViews.add(thumb)
                frames.addView(thumb, LinearLayout.LayoutParams(dp(62), dp(66)).apply { rightMargin = dp(2) })
            }
            clipColumn.addView(frames)
            loadClipThumbnails(uri, thumbnailViews)
            clipColumn.addView(makeText("CLIP ${index + 1}", 11f, Color.WHITE).apply {
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, dp(4), 0, 0)
            })
            cards.addView(clipColumn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(4) })
            if (index < clipUris.lastIndex) {
                val transition = transitionTypes[index] ?: "None"
                val slot = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setOnClickListener { chooseTransition(index) }
                }
                slot.addView(makeText(if (transition == "None") "＋" else "◆", 20f,
                    if (transition == "None") Color.LTGRAY else Color.rgb(111, 190, 255)))
                slot.addView(makeText(transition, 9f, Color.LTGRAY))
                cards.addView(slot, LinearLayout.LayoutParams(dp(48), dp(76)))
            }
        }
        clipListPanel.addView(makeText("Tap a clip to jump to it. Hold and drag to reorder. Fade plays through black between clips.", 11f, Color.LTGRAY).apply {
            setPadding(0, dp(8), 0, dp(8))
        })
        clipListPanel.addView(makeButton("＋ Add more clips") { openVideoPicker() }, matchWidth())
    }

    private fun chooseTransition(boundary: Int) {
        val choices = arrayOf("None", "Fade through black")
        android.app.AlertDialog.Builder(this)
            .setTitle("Transition between clips ${boundary + 1} and ${boundary + 2}")
            .setItems(choices) { _, which ->
                val choice = choices[which]
                if (choice == "None") transitionTypes.remove(boundary) else transitionTypes[boundary] = "Fade"
                saveLastProject()
                transitionFadeBoundary = -1
                playerView.animate().cancel()
                playerView.alpha = 1f
                refreshClipList()
                val message = when (choice) {
                    "None" -> "Transition removed."
                    "Fade through black" -> "Fade-through-black transition applied to preview and export."
                    else -> "Transition removed."
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }.show()
    }

    private fun rebuildPlaylist() {
        val exo = player ?: return
        transitionFadeBoundary = -1
        exo.setMediaItems(buildClippedMediaItems())
        exo.prepare()
        exo.seekToDefaultPosition(selectedClipIndex.coerceIn(0, (clipUris.size - 1).coerceAtLeast(0)))
        selectedUri = clipUris.getOrNull(selectedClipIndex) ?: clipUris.firstOrNull()
        durationMs = 0L
        trimStartMs = clipStartMs.getOrNull(selectedClipIndex) ?: 0L
        trimEndMs = clipEndMs.getOrNull(selectedClipIndex) ?: 0L
        refreshClipList()
    }

    private fun timelineXForPosition(positionMs: Long): Float {
        if (!::timelineContent.isInitialized || timelineContent.childCount == 0) return 0f
        var elapsed = 0L
        for (i in clipUris.indices) {
            val child = (0 until timelineContent.childCount)
                .map { timelineContent.getChildAt(it) }
                .firstOrNull { (it.tag as? Int) == i } ?: continue
            val length = ((clipEndMs.getOrNull(i) ?: clipSourceDurationMs.getOrNull(i) ?: 0L) -
                (clipStartMs.getOrNull(i) ?: 0L)).coerceAtLeast(1L)
            if (positionMs <= elapsed + length || i == clipUris.lastIndex) {
                val fraction = ((positionMs - elapsed).toFloat() / length.toFloat()).coerceIn(0f, 1f)
                return child.left + child.width * fraction
            }
            elapsed += length
        }
        return timelineContent.width.toFloat()
    }

    private fun timelinePositionForX(contentX: Float): Long {
        if (!::timelineContent.isInitialized || timelineContent.childCount == 0) return 0L
        var elapsed = 0L
        for (i in clipUris.indices) {
            val child = (0 until timelineContent.childCount)
                .map { timelineContent.getChildAt(it) }
                .firstOrNull { (it.tag as? Int) == i } ?: continue
            val length = ((clipEndMs.getOrNull(i) ?: clipSourceDurationMs.getOrNull(i) ?: 0L) -
                (clipStartMs.getOrNull(i) ?: 0L)).coerceAtLeast(1L)
            val left = child.left.toFloat()
            val right = child.right.toFloat()
            if (contentX <= right || i == clipUris.lastIndex) {
                val fraction = ((contentX - left) / (right - left).coerceAtLeast(1f)).coerceIn(0f, 1f)
                return elapsed + (length * fraction).toLong()
            }
            elapsed += length
        }
        return durationMs
    }

    private fun updateTimelinePlayhead(positionMs: Long, playing: Boolean) {
        if (!::timelineViewport.isInitialized || !::timelineContent.isInitialized ||
            timelineContent.width <= 0 || timelineViewport.width <= 0 || durationMs <= 0L) return
        val absoluteX = timelineXForPosition(positionMs).toInt().coerceIn(0, timelineContent.width)
        val desiredScroll = (absoluteX - timelineViewport.width / 2).coerceAtLeast(0)
            .coerceAtMost((timelineContent.width - timelineViewport.width).coerceAtLeast(0))
        if (playing && kotlin.math.abs(timelineScroll.scrollX - desiredScroll) > dp(3)) {
            timelineScroll.scrollTo(desiredScroll, 0)
        }
        val visibleX = absoluteX - timelineScroll.scrollX - dp(28)
        timelinePlayhead.translationX = visibleX.toFloat()
        timelinePlayhead.visibility = View.VISIBLE
    }

    private fun getWindowDurationMs(exo: ExoPlayer, index: Int): Long {
        if (index !in 0 until exo.currentTimeline.windowCount) return 0L
        val value = exo.currentTimeline.getWindow(index, Timeline.Window()).durationMs
        return if (value == androidx.media3.common.C.TIME_UNSET) 0L else value.coerceAtLeast(0L)
    }

    private fun updateProjectDuration(exo: ExoPlayer) {
        val count = exo.currentTimeline.windowCount
        if (count == 0) return
        var total = 0L
        for (i in 0 until count) {
            val windowDuration = getWindowDurationMs(exo, i)
            val storedStart = clipStartMs.getOrNull(i) ?: 0L
            val storedEnd = clipEndMs.getOrNull(i) ?: -1L
            val itemDuration = when {
                storedEnd > storedStart -> storedEnd - storedStart
                windowDuration > 0L -> windowDuration
                else -> 0L
            }
            if (itemDuration <= 0L) return
            total += itemDuration
        }
        if (total > 0L) durationMs = total
    }

    private fun projectPositionMs(exo: ExoPlayer, index: Int, localPositionMs: Long): Long {
        var elapsed = 0L
        for (i in 0 until index.coerceAtMost(exo.currentTimeline.windowCount)) {
            elapsed += getWindowDurationMs(exo, i)
        }
        return (elapsed + localPositionMs).coerceIn(0L, durationMs)
    }

    private fun seekProjectPosition(exo: ExoPlayer, projectPositionMs: Long) {
        var remaining = projectPositionMs.coerceAtLeast(0L)
        val count = exo.currentTimeline.windowCount
        for (i in 0 until count) {
            val itemDuration = getWindowDurationMs(exo, i)
            if (itemDuration > 0L && remaining < itemDuration) {
                selectedClipIndex = i
                selectedUri = clipUris.getOrNull(i)
                exo.seekTo(i, remaining)
                trimStartMs = clipStartMs.getOrNull(i) ?: 0L
                trimEndMs = clipEndMs.getOrNull(i) ?: 0L
                syncSelectedTrimUi()
                updateTimelinePlayhead(projectPositionMs(exo, i, remaining), false)
                return
            }
            remaining -= itemDuration
        }
        if (count > 0) {
            selectedClipIndex = count - 1
            selectedUri = clipUris.getOrNull(selectedClipIndex)
            val lastDuration = getWindowDurationMs(exo, selectedClipIndex)
            exo.seekTo(selectedClipIndex, (lastDuration - 1L).coerceAtLeast(0L))
            trimStartMs = clipStartMs.getOrNull(selectedClipIndex) ?: 0L
            trimEndMs = clipEndMs.getOrNull(selectedClipIndex) ?: lastDuration
            syncSelectedTrimUi()
            updateTimelinePlayhead(durationMs, false)
        }
    }

    private fun syncTrimControls() = syncSelectedTrimUi()

    private fun syncSelectedTrimUi() {
        if (selectedClipIndex !in clipUris.indices || !::trimStartSeek.isInitialized || !::trimEndSeek.isInitialized) return
        val sourceDuration = clipSourceDurationMs.getOrNull(selectedClipIndex)?.takeIf { it > 0L } ?: durationMs
        if (sourceDuration <= 0L) return
        trimStartMs = clipStartMs.getOrNull(selectedClipIndex) ?: 0L
        trimEndMs = clipEndMs.getOrNull(selectedClipIndex)?.takeIf { it > 0L } ?: sourceDuration
        isChangingTrim = true
        trimStartSeek.isEnabled = true; trimEndSeek.isEnabled = true
        trimStartSeek.progress = ((trimStartMs.toDouble() / sourceDuration) * 1000).toInt().coerceIn(0, 1000)
        trimEndSeek.progress = ((trimEndMs.toDouble() / sourceDuration) * 1000).toInt().coerceIn(0, 1000)
        refreshTrimLabel()
        isChangingTrim = false
        trimStartSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val next = sourceDuration * trimStartSeek.progress / 1000L
                if (next < trimEndMs - 250L) { clipStartMs[selectedClipIndex] = next; commitEdit(); rebuildPlaylist() }
            }
            override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser && !isChangingTrim) { val next = sourceDuration * value / 1000L; if (next < trimEndMs - 250L) { trimStartMs = next; refreshTrimLabel() } }
            }
        })
        trimEndSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val next = sourceDuration * trimEndSeek.progress / 1000L
                if (next > trimStartMs + 250L) { clipEndMs[selectedClipIndex] = next; commitEdit(); rebuildPlaylist() }
            }
            override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser && !isChangingTrim) { val next = sourceDuration * value / 1000L; if (next > trimStartMs + 250L) { trimEndMs = next; refreshTrimLabel() } }
            }
        })
    }

    private fun showTool(tool: String) {
        if (!::toolPanel.isInitialized) return
        toolPanel.removeAllViews()
        toolPanel.addView(makeText(tool, 16f).apply { setTypeface(null, android.graphics.Typeface.BOLD) })
        when (tool) {
            "Trim" -> {
                toolPanel.addView(makeText("Move the IN and OUT sliders to choose the exact section to export.", 12f, Color.LTGRAY))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(makeButton("Set IN at playhead") { setTrimStart() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(makeButton("Set OUT at playhead") { setTrimEnd() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                toolPanel.addView(row)
                toolPanel.addView(makeButton("Reset full clip") {
                    if (selectedClipIndex in clipUris.indices) {
                        clipStartMs[selectedClipIndex] = 0L
                        clipEndMs[selectedClipIndex] = clipSourceDurationMs[selectedClipIndex].takeIf { it > 0L } ?: -1L
                        trimStartMs = 0L
                        trimEndMs = clipEndMs[selectedClipIndex]
                        commitEdit()
                        rebuildPlaylist()
                    }
                })
            }
            "Split" -> {
                toolPanel.addView(makeText("Split the selected clip at the current playhead. Both pieces remain independently editable.", 12f, Color.LTGRAY))
                toolPanel.addView(makeButton("✂ Split selected clip at playhead") { splitSelectedClip() }, matchWidth())
                toolPanel.addView(makeButton("Delete selected clip") { deleteSelectedClip() }, matchWidth())
            }
            "Speed" -> {
                toolPanel.addView(makeText("Preview speed (speed-adjusted export is not enabled yet)", 12f, Color.LTGRAY))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                listOf(0.5f, 0.75f, 1f, 1.5f, 2f).forEach { speed ->
                    row.addView(makeButton("${speed}×") { player?.setPlaybackParameters(androidx.media3.common.PlaybackParameters(speed)) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
                toolPanel.addView(row)
            }
            "Audio" -> toolPanel.addView(makeText("Original clip audio is preserved. Music tracks and voiceover recording are planned.", 12f, Color.LTGRAY))
            "Text" -> {
                toolPanel.addView(makeText("Add a title or caption. It will be rendered into the exported video.", 12f, Color.LTGRAY))
                val input = android.widget.EditText(this).apply {
                    setText(overlayText)
                    hint = "Type your video text"
                    setTextColor(Color.WHITE)
                    setHintTextColor(Color.GRAY)
                    maxLines = 3
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(Color.rgb(42, 49, 60)) }
                }
                toolPanel.addView(input, matchWidth())
                toolPanel.addView(makeButton("Apply text overlay") {
                    overlayText = input.text.toString().trim()
                    Toast.makeText(this, if (overlayText.isEmpty()) "Text overlay cleared" else "Text overlay added to export", Toast.LENGTH_SHORT).show()
                }, matchWidth())
            }
            "Filters" -> toolPanel.addView(makeText("Color filters and image adjustments are planned; this version exports the original look.", 12f, Color.LTGRAY))
            "Canvas" -> toolPanel.addView(makeText("Aspect-ratio presets (9:16, 1:1 and 16:9) and reframing export are planned.", 12f, Color.LTGRAY))
        }
    }

    private fun setTrimStart() {
        if (selectedClipIndex !in clipUris.indices) return
        val position = clipStartMs[selectedClipIndex] + (player?.currentPosition ?: 0L)
        if (position >= trimEndMs) { Toast.makeText(this, "Start must be before the end point.", Toast.LENGTH_SHORT).show(); return }
        clipStartMs[selectedClipIndex] = position
        commitEdit(); rebuildPlaylist()
    }

    private fun setTrimEnd() {
        if (selectedClipIndex !in clipUris.indices) return
        val position = clipStartMs[selectedClipIndex] + (player?.currentPosition ?: 0L)
        if (position <= trimStartMs) { Toast.makeText(this, "End must be after the start point.", Toast.LENGTH_SHORT).show(); return }
        clipEndMs[selectedClipIndex] = position
        commitEdit(); rebuildPlaylist()
    }

    private fun refreshTrimLabel() {
        if (::clipLabel.isInitialized) {
            clipLabel.text = "Start ${formatTime(trimStartMs)}   •   End ${formatTime(trimEndMs)}   •   ${formatTime((trimEndMs - trimStartMs).coerceAtLeast(0L))}"
        }
    }

    private fun exportVideo() {
        if (clipUris.isEmpty()) {
            Toast.makeText(this, "Import at least one video before exporting.", Toast.LENGTH_LONG).show()
            return
        }
        val invalidRange = clipUris.indices.any { i ->
            val end = clipEndMs.getOrNull(i) ?: -1L
            val start = clipStartMs.getOrNull(i) ?: 0L
            end > 0L && end <= start
        }
        if (invalidRange) {
            Toast.makeText(this, "One of the clips has an invalid trim range. Check its IN and OUT points.", Toast.LENGTH_LONG).show()
            return
        }
        val outputDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: cacheDir
        val outputFile = File(outputDir, "ProEditStudio_${System.currentTimeMillis()}.mp4")
        exportButton.isEnabled = false
        progress.visibility = View.VISIBLE
        statusLabel.text = if (clipUris.size > 1) "Combining ${clipUris.size} clips…" else "Exporting MP4…"
        val editedItems = clipUris.mapIndexed { index, clipUri ->
            val start = clipStartMs.getOrNull(index) ?: 0L
            val end = clipEndMs.getOrNull(index) ?: -1L
            val media = if (end > start) {
                val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()
                MediaItem.Builder().setUri(clipUri).setClippingConfiguration(clipping).build()
            } else MediaItem.fromUri(clipUri)
            val itemBuilder = EditedMediaItem.Builder(media)
            val overlays = mutableListOf<androidx.media3.effect.TextureOverlay>()
            if (overlayText.isNotBlank()) {
                val styled = SpannableString(overlayText)
                styled.setSpan(ForegroundColorSpan(Color.WHITE), 0, styled.length, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
                overlays.add(TextOverlay.createStaticTextOverlay(styled))
            }
            val clipDurationMs = if (end > start) end - start else (clipSourceDurationMs.getOrNull(index) ?: -1L) - start
            val clipDurationUs = clipDurationMs.coerceAtLeast(0L) * 1000L
            if (clipDurationUs > 0L && index < clipUris.lastIndex && transitionTypes[index] == "Fade") {
                overlays.add(FadeToBlackOverlay(clipDurationUs, fadeOut = true))
            }
            if (index > 0 && transitionTypes[index - 1] == "Fade") {
                overlays.add(FadeToBlackOverlay(clipDurationUs, fadeOut = false))
            }
            if (overlays.isNotEmpty()) itemBuilder.setEffects(Effects(listOf(), listOf(OverlayEffect(overlays))))
            itemBuilder.build()
        }
        @Suppress("DEPRECATION")
        val sequence = EditedMediaItemSequence(editedItems)
        val composition = Composition.Builder(sequence).build()
        val engine = Transformer.Builder(this)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    runOnUiThread {
                        try {
                            val saved = copyToGallery(outputFile)
                            statusLabel.text = if (saved != null) "Export complete! Saved to Movies/ProEditStudio." else "Export complete. File saved in app storage."
                            Toast.makeText(this@MainActivity, "Video export complete", Toast.LENGTH_LONG).show()
                            exportButton.isEnabled = true
                            progress.visibility = View.GONE
                            if (saved != null) {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "video/mp4"
                                    putExtra(Intent.EXTRA_STREAM, saved)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                statusLabel.setOnClickListener { startActivity(Intent.createChooser(share, "Share exported video")) }
                                statusLabel.text = "Export complete! Saved to Movies/ProEditStudio. Tap here to share."
                            }
                        } catch (e: Exception) {
                            statusLabel.text = "Export finished, but gallery save failed: ${e.message}"
                            exportButton.isEnabled = true
                            progress.visibility = View.GONE
                        }
                    }
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    runOnUiThread {
                        statusLabel.text = "Export failed [${exportException.errorCodeName}]: ${exportException.message ?: exportException.cause?.message ?: "No additional detail"}"
                        exportButton.isEnabled = true
                        progress.visibility = View.GONE
                        outputFile.delete()
                    }
                }
            }).build()
        transformer = engine
        try {
            engine.start(composition, outputFile.absolutePath)
        } catch (e: Exception) {
            exportButton.isEnabled = true
            progress.visibility = View.GONE
            statusLabel.text = "Couldn't start export: ${e.message}"
        }
    }


    private fun buildClippedMediaItems(): List<MediaItem> = clipUris.mapIndexed { index, uri ->
        val start = clipStartMs.getOrNull(index) ?: 0L
        val end = clipEndMs.getOrNull(index) ?: -1L
        if (end > start) {
            val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()
            MediaItem.Builder().setUri(uri).setClippingConfiguration(clipping).build()
        } else MediaItem.fromUri(uri)
    }

    private fun snapshotEdits() = EditSnapshot(clipUris.toList(), clipStartMs.toList(), clipEndMs.toList(), clipSourceDurationMs.toList(), selectedClipIndex)

    private fun commitEdit() {
        val current = snapshotEdits()
        lastStableSnapshot?.takeIf { it != current }?.let { undoHistory.addLast(it) }
        while (undoHistory.size > 100) undoHistory.removeFirst()
        lastStableSnapshot = current
        redoHistory.clear()
        saveLastProject()
        if (::clipListPanel.isInitialized) refreshClipList()
    }

    private fun restoreEditSnapshot(snapshot: EditSnapshot) {
        clipUris.clear(); clipUris.addAll(snapshot.uris)
        clipStartMs.clear(); clipStartMs.addAll(snapshot.starts)
        clipEndMs.clear(); clipEndMs.addAll(snapshot.ends)
        clipSourceDurationMs.clear(); clipSourceDurationMs.addAll(snapshot.durations)
        selectedClipIndex = snapshot.selected.coerceIn(0, (clipUris.size - 1).coerceAtLeast(0))
        lastStableSnapshot = snapshotEdits()
        rebuildPlaylist()
    }

    private fun undoEdit() {
        if (undoHistory.isEmpty()) { Toast.makeText(this, "Nothing to undo yet.", Toast.LENGTH_SHORT).show(); return }
        redoHistory.addLast(snapshotEdits())
        restoreEditSnapshot(undoHistory.removeLast())
    }

    private fun redoEdit() {
        if (redoHistory.isEmpty()) { Toast.makeText(this, "Nothing to redo.", Toast.LENGTH_SHORT).show(); return }
        undoHistory.addLast(snapshotEdits())
        restoreEditSnapshot(redoHistory.removeLast())
    }

    private fun splitSelectedClip() {
        val exo = player
        if (exo == null || !::timelineScroll.isInitialized || !::timelineViewport.isInitialized || timelineViewport.width <= 0) return
        val contentX = (timelineScroll.scrollX + timelineViewport.width / 2f)
            .coerceIn(0f, timelineContent.width.toFloat())
        val projectPosition = timelinePositionForX(contentX)
        var elapsed = 0L
        var i = -1
        for (candidate in clipUris.indices) {
            val candidateStart = clipStartMs[candidate]
            val candidateEnd = clipEndMs[candidate].takeIf { it > candidateStart }
                ?: clipSourceDurationMs.getOrNull(candidate)?.takeIf { it > candidateStart } ?: -1L
            if (candidateEnd <= candidateStart) continue
            val candidateLength = candidateEnd - candidateStart
            if (projectPosition < elapsed + candidateLength || candidate == clipUris.lastIndex) { i = candidate; break }
            elapsed += candidateLength
        }
        if (i !in clipUris.indices) { Toast.makeText(this, "Wait for the timeline to finish loading, then split again.", Toast.LENGTH_SHORT).show(); return }
        selectedClipIndex = i
        val start = clipStartMs[i]
        val sourceDuration = clipSourceDurationMs.getOrNull(i)?.takeIf { it > 0L } ?: -1L
        val end = clipEndMs[i].takeIf { it > 0L } ?: sourceDuration
        if (end <= start) {
            Toast.makeText(this, "The clip duration is not ready yet. Wait for the project to finish loading.", Toast.LENGTH_LONG).show()
            return
        }
        val splitAt = (start + (projectPosition - elapsed).coerceAtLeast(0L)).coerceIn(start, end)
        if (splitAt <= start + 100L || splitAt >= end - 100L) {
            Toast.makeText(this, "Place the playhead inside the clip, away from its edges, then split.", Toast.LENGTH_LONG).show()
            return
        }
        val uri = clipUris[i]
        val leftDuration = splitAt - start
        val rightDuration = end - splitAt
        if (leftDuration < 100L || rightDuration < 100L) return
        val shiftedTransitions = transitionTypes.toMap()
        transitionTypes.clear()
        shiftedTransitions.forEach { (boundary, type) -> transitionTypes[if (boundary >= i) boundary + 1 else boundary] = type }
        clipEndMs[i] = splitAt
        clipUris.add(i + 1, uri)
        clipStartMs.add(i + 1, splitAt)
        clipEndMs.add(i + 1, end)
        clipSourceDurationMs.add(i + 1, sourceDuration)
        selectedClipIndex = i + 1
        commitEdit()
        rebuildPlaylist()
        Toast.makeText(this, "Split created two separate timeline clips.", Toast.LENGTH_SHORT).show()
    }

    private fun deleteSelectedClip() {
        if (clipUris.size <= 1) { Toast.makeText(this, "A project must contain at least one video clip.", Toast.LENGTH_SHORT).show(); return }
        val i = selectedClipIndex
        val oldTransitions = transitionTypes.toMap()
        transitionTypes.clear()
        oldTransitions.forEach { (boundary, type) ->
            when {
                boundary == i && i > 0 -> transitionTypes[i - 1] = type
                boundary == i - 1 -> Unit
                boundary > i -> transitionTypes[boundary - 1] = type
                else -> transitionTypes[boundary] = type
            }
        }
        clipUris.removeAt(i); clipStartMs.removeAt(i); clipEndMs.removeAt(i); clipSourceDurationMs.removeAt(i)
        selectedClipIndex = i.coerceAtMost(clipUris.lastIndex)
        commitEdit(); rebuildPlaylist()
    }

    private fun saveLastProject() {
        if (clipUris.isEmpty()) return
        val project = JSONObject().put("version", 1).put("selected", selectedClipIndex).put("overlayText", overlayText)
        val clips = JSONArray()
        clipUris.indices.forEach { i ->
            clips.put(JSONObject().put("uri", clipUris[i].toString()).put("start", clipStartMs.getOrNull(i) ?: 0L)
                .put("end", clipEndMs.getOrNull(i) ?: -1L).put("duration", clipSourceDurationMs.getOrNull(i) ?: -1L))
        }
        project.put("clips", clips)
        val transitions = JSONObject()
        transitionTypes.forEach { (boundary, type) -> transitions.put(boundary.toString(), type) }
        project.put("transitions", transitions)
        getSharedPreferences("editor_projects", MODE_PRIVATE).edit().putString("last_project", project.toString()).apply()
    }

    private fun restoreLastProject() {
        try {
            val project = JSONObject(getSharedPreferences("editor_projects", MODE_PRIVATE).getString("last_project", null) ?: return)
            val clips = project.getJSONArray("clips")
            val uris = mutableListOf<Uri>(); val starts = mutableListOf<Long>(); val ends = mutableListOf<Long>(); val durations = mutableListOf<Long>()
            for (i in 0 until clips.length()) {
                val item = clips.getJSONObject(i)
                uris.add(Uri.parse(item.getString("uri"))); starts.add(item.optLong("start", 0L))
                ends.add(item.optLong("end", -1L)); durations.add(item.optLong("duration", -1L))
            }
            if (uris.isEmpty()) return
            openEditor(uris)
            transitionTypes.clear()
            val savedTransitions = project.optJSONObject("transitions")
            if (savedTransitions != null) {
                val keys = savedTransitions.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val boundary = key.toIntOrNull()
                    if (boundary != null && boundary in 0 until (uris.size - 1) && savedTransitions.optString(key) == "Fade") {
                        transitionTypes[boundary] = "Fade"
                    }
                }
            }
            overlayText = project.optString("overlayText", "")
            clipStartMs.clear(); clipStartMs.addAll(starts)
            clipEndMs.clear(); clipEndMs.addAll(ends)
            clipSourceDurationMs.clear(); clipSourceDurationMs.addAll(durations)
            selectedClipIndex = project.optInt("selected", 0).coerceIn(0, uris.lastIndex)
            player?.let { it.setMediaItems(buildClippedMediaItems()); it.prepare() }
        } catch (error: Exception) {
            Toast.makeText(this, "Couldn't reopen saved project: " + error.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun copyToGallery(file: File): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ProEditStudio")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            contentResolver.openOutputStream(uri)?.use { output: OutputStream ->
                FileInputStream(file).use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Could not open gallery destination")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            file.delete()
            return uri
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            throw e
        }
    }

    private fun formatTime(ms: Long): String {
        val seconds = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        thumbnailExecutor.shutdownNow()
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object { private const val REQUEST_VIDEO = 1001 }
}
