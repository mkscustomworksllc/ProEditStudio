package com.mkscustomworks.proeditstudio

import android.app.Activity
import android.content.ClipData
import android.view.DragEvent
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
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
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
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
import java.io.FileInputStream
import java.io.OutputStream
import java.util.Locale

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
    private var selectedClipIndex = 0
    private lateinit var clipListPanel: LinearLayout
    private var durationMs = 0L
    private var trimStartMs = 0L
    private var trimEndMs = 0L
    private var isScrubbing = false
    private var transformer: Transformer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && durationMs > 0 && !isScrubbing) {
                val position = p.currentPosition.coerceAtLeast(0L)
                timeline.progress = ((position.toDouble() / durationMs) * 1000).toInt().coerceIn(0, 1000)
                timeLabel.text = "${formatTime(position)} / ${formatTime(durationMs)}"
                if (trimEndMs > 0 && position >= trimEndMs && p.isPlaying) {
                    p.pause()
                    p.seekTo(trimStartMs)
                    playButton.text = "Play"
                }
            }
            handler.postDelayed(this, 250)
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
        root.addView(makeText("Current tools", 17f).apply { setPadding(0, dp(28), 0, dp(8)) })
        root.addView(makeText("• Video preview and playback\n• Timeline scrubbing\n• Set trim start and end\n• Export trimmed MP4 to your gallery\n\nMore editing tools will be added in later builds.", 14f, Color.rgb(190, 198, 210)))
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
            picked.forEach { uri ->
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) { }
                if (!clipUris.contains(uri)) clipUris.add(uri)
            }
            openEditor(clipUris.toList())
        }
    }

    private fun openEditor(uris: List<Uri>) {
        player?.release()
        clipUris.clear()
        clipUris.addAll(uris)
        selectedUri = clipUris.firstOrNull()
        durationMs = 0L
        trimStartMs = 0L
        trimEndMs = 0L
        baseScreen("ProEditStudio")
        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(makeButton("‹  Back to projects") { player?.release(); player = null; clipUris.clear(); showHome() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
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
        timeline = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) { isScrubbing = true }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    isScrubbing = false
                    val target = (durationMs * ((seekBar?.progress ?: 0) / 1000.0)).toLong()
                    player?.seekTo(target.coerceIn(0L, durationMs))
                }
                override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) { }
            })
        }
        root.addView(timeline)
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
        exo.setMediaItems(clipUris.map { MediaItem.fromUri(it) })
        exo.prepare()
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    durationMs = exo.duration.coerceAtLeast(0L)
                    trimEndMs = durationMs
                    trimStartSeek.isEnabled = clipUris.size == 1
                    trimEndSeek.isEnabled = clipUris.size == 1
                    syncTrimControls()
                    statusLabel.text = "Video ready. Choose a tool below, then export."
                } else if (playbackState == Player.STATE_ENDED) {
                    playButton.text = "Play"
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                statusLabel.text = "Couldn't play this video format: ${error.message ?: "unknown error"}"
            }
        })
    }

    private fun refreshClipList() {
        if (!::clipListPanel.isInitialized) return
        clipListPanel.removeAllViews()
        val strip = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipListPanel.addView(this, matchWidth())
        }
        val cards = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        strip.addView(cards)
        clipUris.forEachIndexed { index, uri ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(12).toFloat()
                    setColor(if (index == selectedClipIndex) Color.rgb(36, 91, 151) else Color.rgb(48, 54, 65))
                    setStroke(dp(if (index == selectedClipIndex) 2 else 1),
                        if (index == selectedClipIndex) Color.rgb(105, 180, 255) else Color.rgb(75, 84, 99))
                }
                minimumWidth = dp(112)
                tag = index
                setOnClickListener {
                    selectedClipIndex = index
                    player?.seekTo(index, 0L)
                    player?.pause()
                    playButton.text = "Play"
                    refreshClipList()
                }
                setOnLongClickListener {
                    val dragData = ClipData.newPlainText("clip-index", index.toString())
                    val shadow = View.DragShadowBuilder(this)
                    if (android.os.Build.VERSION.SDK_INT >= 24) {
                        startDragAndDrop(dragData, shadow, index, 0)
                    } else {
                        @Suppress("DEPRECATION")
                        startDrag(dragData, shadow, index, 0)
                    }
                    true
                }
                setOnDragListener { target, event ->
                    when (event.action) {
                        DragEvent.ACTION_DRAG_STARTED -> event.clipDescription?.hasMimeType("text/plain") == true
                        DragEvent.ACTION_DRAG_ENTERED -> {
                            target.alpha = 0.65f
                            true
                        }
                        DragEvent.ACTION_DRAG_EXITED -> {
                            target.alpha = 1f
                            true
                        }
                        DragEvent.ACTION_DROP -> {
                            val from = event.localState as? Int
                            val to = target.tag as? Int
                            if (from != null && to != null && from in clipUris.indices && to in clipUris.indices && from != to) {
                                val moving = clipUris.removeAt(from)
                                clipUris.add(to, moving)
                                selectedClipIndex = to
                                rebuildPlaylist()
                            }
                            target.alpha = 1f
                            true
                        }
                        DragEvent.ACTION_DRAG_ENDED -> {
                            target.alpha = 1f
                            true
                        }
                        else -> true
                    }
                }
            }
            card.addView(makeText("CLIP ${index + 1}", 12f, Color.rgb(177, 211, 245)).apply {
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            card.addView(makeText(if (index == selectedClipIndex) "Selected" else "Hold + drag", 11f, Color.LTGRAY).apply {
                setPadding(0, dp(5), 0, 0)
            })
            cards.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(76)).apply {
                rightMargin = dp(8)
            })
        }
        clipListPanel.addView(makeText("Hold a clip and drag it onto another clip to change the order.", 11f, Color.LTGRAY).apply {
            setPadding(0, dp(8), 0, dp(8))
        })
        clipListPanel.addView(makeButton("＋ Add more clips") { openVideoPicker() }, matchWidth())
    }

    private fun rebuildPlaylist() {
        val exo = player ?: return
        exo.setMediaItems(clipUris.map { MediaItem.fromUri(it) })
        exo.prepare()
        exo.seekToDefaultPosition(0)
        selectedUri = clipUris.firstOrNull()
        durationMs = 0L
        trimStartMs = 0L
        trimEndMs = 0L
        refreshClipList()
    }

    private fun syncTrimControls() {
        if (durationMs <= 0L) return
        isChangingTrim = true
        trimStartSeek.progress = ((trimStartMs.toDouble() / durationMs) * 1000).toInt().coerceIn(0, 1000)
        trimEndSeek.progress = ((trimEndMs.toDouble() / durationMs) * 1000).toInt().coerceIn(0, 1000)
        refreshTrimLabel()
        isChangingTrim = false
        trimStartSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                if (!fromUser || isChangingTrim) return
                val next = (durationMs * value / 1000.0).toLong()
                if (next < trimEndMs - 500) { trimStartMs = next; player?.seekTo(next); syncTrimControls() }
                else Toast.makeText(this@MainActivity, "In point must be before out point.", Toast.LENGTH_SHORT).show()
            }
        })
        trimEndSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                if (!fromUser || isChangingTrim) return
                val next = (durationMs * value / 1000.0).toLong()
                if (next > trimStartMs + 500) { trimEndMs = next; player?.seekTo(next); syncTrimControls() }
                else Toast.makeText(this@MainActivity, "Out point must be after in point.", Toast.LENGTH_SHORT).show()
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
                toolPanel.addView(makeButton("Reset full clip") { trimStartMs = 0L; trimEndMs = durationMs; syncTrimControls() })
            }
            "Split" -> {
                toolPanel.addView(makeText("Set the playhead as the end of the selected segment. Multi-clip splitting and rearranging are not implemented yet.", 12f, Color.LTGRAY))
                toolPanel.addView(makeButton("Split point → set OUT") { setTrimEnd() })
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
            "Text" -> toolPanel.addView(makeText("Text overlays and captions are planned for a later editing-engine update.", 12f, Color.LTGRAY))
            "Filters" -> toolPanel.addView(makeText("Color filters and image adjustments are planned; this version exports the original look.", 12f, Color.LTGRAY))
            "Canvas" -> toolPanel.addView(makeText("Aspect-ratio presets (9:16, 1:1 and 16:9) and reframing export are planned.", 12f, Color.LTGRAY))
        }
    }

    private fun setTrimStart() {
        if (clipUris.size > 1) {
            Toast.makeText(this, "Trim individual clips is coming next. Multi-clip export currently uses each full clip.", Toast.LENGTH_LONG).show()
            return
        }
        val position = player?.currentPosition ?: 0L
        if (durationMs <= 0) return
        if (position >= trimEndMs) {
            Toast.makeText(this, "Start must be before the end point.", Toast.LENGTH_SHORT).show()
            return
        }
        trimStartMs = position
        syncTrimControls()
    }

    private fun setTrimEnd() {
        if (clipUris.size > 1) {
            Toast.makeText(this, "Trim individual clips is coming next. Multi-clip export currently uses each full clip.", Toast.LENGTH_LONG).show()
            return
        }
        val position = player?.currentPosition ?: 0L
        if (durationMs <= 0) return
        if (position <= trimStartMs) {
            Toast.makeText(this, "End must be after the start point.", Toast.LENGTH_SHORT).show()
            return
        }
        trimEndMs = position
        syncTrimControls()
    }

    private fun refreshTrimLabel() {
        if (::clipLabel.isInitialized) {
            clipLabel.text = "Start ${formatTime(trimStartMs)}   •   End ${formatTime(trimEndMs)}   •   ${formatTime((trimEndMs - trimStartMs).coerceAtLeast(0L))}"
        }
    }

    private fun exportVideo() {
        val uri = selectedUri ?: return
        if (durationMs <= 0L || (clipUris.size == 1 && trimEndMs <= trimStartMs)) {
            Toast.makeText(this, "Wait for the video to load and check your trim points.", Toast.LENGTH_LONG).show()
            return
        }
        val outputDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: cacheDir
        val outputFile = File(outputDir, "ProEditStudio_${System.currentTimeMillis()}.mp4")
        exportButton.isEnabled = false
        progress.visibility = View.VISIBLE
        statusLabel.text = if (clipUris.size > 1) "Combining ${clipUris.size} clips…" else "Exporting MP4…"
        val editedItems = clipUris.map { clipUri ->
            val media = if (clipUris.size == 1) {
                val clipping = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(trimStartMs).setEndPositionMs(trimEndMs).build()
                MediaItem.Builder().setUri(clipUri).setClippingConfiguration(clipping).build()
            } else MediaItem.fromUri(clipUri)
            EditedMediaItem.Builder(media).build()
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
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object { private const val REQUEST_VIDEO = 1001 }
}
