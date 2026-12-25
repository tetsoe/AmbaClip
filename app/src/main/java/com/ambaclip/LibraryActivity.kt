package com.ambaclip

import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

/** Daftar klip yang sudah dibuat. */
class LibraryActivity : Activity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String, size: Float, color: Int) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
    }

    override fun onResume() {
        super.onResume()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(24))
        }
        box.addView(label("My clips", 28f, Color.WHITE))
        box.addView(label("Folder: Internal storage/$FOLDER", 13f, Color.parseColor("#A6A1BF")))
        val columns = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME)
        var count = 0
        contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, columns,
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("$FOLDER%"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use {
            while (it.moveToNext()) {
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, it.getLong(0))
                box.addView(row(uri, it.getString(1) ?: "clip.mp4"))
                count++
            }
        }
        if (count == 0) box.addView(label("No clips yet. Make your first one!", 15f, Color.WHITE).apply {
            setPadding(0, dp(32), 0, 0)
        })
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0E0D16")); addView(box) })
    }

    private fun row(uri: Uri, name: String): LinearLayout {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener {
                startActivity(Intent(this@LibraryActivity, PlayerActivity::class.java)
                    .setData(uri).putExtra("name", name))
            }
        }
        val picture = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#1C1A2B"))
        }
        row.addView(picture, LinearLayout.LayoutParams(dp(112), dp(72)).apply { marginEnd = dp(12) })
        row.addView(label(name, 14f, Color.WHITE), LinearLayout.LayoutParams(0, -2, 1f))
        thread {
            try {
                val image = contentResolver.loadThumbnail(uri, Size(dp(112), dp(72)), null)
                runOnUiThread { picture.setImageBitmap(image) }
            } catch (e: Exception) { /* tanpa thumbnail */ }
        }
        return row
    }
}
