package com.mkscustomworks.proeditstudio

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var selectedMedia: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 28)
            setBackgroundColor(Color.rgb(17, 20, 26))
            gravity = Gravity.TOP
        }

        val title = TextView(this).apply {
            text = "ProEditStudio"
            textSize = 30f
            setTextColor(Color.WHITE)
        }
        root.addView(title)

        val subtitle = TextView(this).apply {
            text = "Your video workspace. Built for offline editing."
            textSize = 15f
            setTextColor(Color.LTGRAY)
            setPadding(0, 8, 0, 28)
        }
        root.addView(subtitle)

        val importButton = Button(this).apply {
            text = "Import video"
            setOnClickListener { openVideoPicker() }
        }
        root.addView(importButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        selectedMedia = TextView(this).apply {
            text = "No video selected yet."
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, 20, 0, 20)
        }
        root.addView(selectedMedia)

        val status = TextView(this).apply {
            text = "Early development build\n\nThe next milestone is the editing workspace: preview, timeline, clip trimming, and export."
            textSize = 14f
            setTextColor(Color.rgb(185, 194, 207))
            setPadding(0, 24, 0, 0)
        }
        root.addView(status)

        setContentView(root)
    }

    private fun openVideoPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
        }
        startActivityForResult(intent, REQUEST_VIDEO)
    }

    @Deprecated("Uses the platform document picker for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_VIDEO && resultCode == RESULT_OK) {
            val uri: Uri? = data?.data
            if (uri != null) {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                selectedMedia.text = "Selected video:\n$uri"
            }
        }
    }

    companion object {
        private const val REQUEST_VIDEO = 1001
    }
}
