package com.ambaclip

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView

class PlayerActivity : Activity() {
    private lateinit var video: VideoView
    private var at = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val uri = intent.data ?: run { finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val holder = FrameLayout(this)
        video = VideoView(this)
        holder.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        box.addView(holder, LinearLayout.LayoutParams(-1, 0, 1f))
        val info = TextView(this).apply {
            text = "Internal storage/$FOLDER/${intent.getStringExtra("name") ?: ""}"
            setTextColor(Color.WHITE)
            setPadding(pad, pad, pad, 0)
        }
        box.addView(info)
        val share = TextView(this).apply {
            text = "Share"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#B79CFF"))
            setPadding(pad, pad, pad, pad)
            setOnClickListener {
                val send = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
                send.clipData = ClipData.newRawUri("clip", uri)
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(send, "Share clip"))
            }
        }
        box.addView(share)
        setContentView(box)
        video.setMediaController(MediaController(this).apply { setAnchorView(video) })
        video.setVideoURI(uri)
        video.setOnPreparedListener { video.start() }
    }

    override fun onPause() { at = video.currentPosition; video.pause(); super.onPause() }
    override fun onResume() { super.onResume(); if (at > 0) video.seekTo(at) }
}
