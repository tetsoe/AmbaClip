package com.ambaclip

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.BitmapFactory
import android.text.Editable
import android.text.TextWatcher
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.*
import kotlin.concurrent.thread

private val INK = Color.parseColor("#0E0D16")
private val PANEL = Color.parseColor("#1C1A2B")
private val ACCENT = Color.parseColor("#8B5CF6")
private val TEXT = Color.parseColor("#F4F6FF")
private val MUTED = Color.parseColor("#A6A1BF")

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var loading: LoadingView
    private var hidden = false
    private lateinit var button: TextView
    private lateinit var preview: PreviewView
    private lateinit var info: TextView
    private lateinit var done: LinearLayout
    private lateinit var where: TextView
    private lateinit var linkField: EditText
    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView
    private var steps: List<Step> = emptyList()
    private var coach: Coach? = null
    private var meta: VideoMeta? = null
    private var slid = false
    private var tapped = false
    private var jingle: android.media.MediaPlayer? = null
    private var pending: (() -> Unit)? = null
    private var working = false
    private var lookup = ""

    private val ticker = object : Runnable {
        override fun run() {
            if (Job.running != working) {
                setWorking(Job.running)
                if (!Job.running) say(Job.message)
            }
            if (working) {
                loading.update(Job.stage, Job.progress, (SystemClock.elapsedRealtime() - Job.started) / 1000)
                val s = (SystemClock.elapsedRealtime() - Job.started) / 1000
                val pct = if (Job.progress > 0) " ${(Job.progress * 100).toInt()}%" else ""
                status.text = "${Job.stage}$pct (${s}s)"
            }
            done.visibility = if (!Job.running && Job.result != null) View.VISIBLE else View.GONE
            if (Job.result != null) where.text = "Your video is here:\n${Job.path}\nAlso in Gallery, album AmbaClip."
            status.postDelayed(this, 250)
        }
    }

    // Apa pun jawabannya, klip tetap jalan: izin ini hanya untuk notifikasi
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 2) { pending?.invoke(); pending = null }
    }

    override fun onResume() { super.onResume(); status.post(ticker) }
    override fun onPause() { status.removeCallbacks(ticker); preview.pause(); super.onPause() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(Intent.EXTRA_TEXT)?.let { linkField.setText(it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        coach?.let { it.close(); return }
        if (loading.visibility == View.VISIBLE) { hidden = true; loading.visibility = View.GONE; return }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun loadVideo(url: String) {
        if (url == lookup) return
        lookup = url
        meta = null
        preview.clear("Loading video...")
        // Pemutar YouTube tampil duluan, tanpa menunggu info lengkap
        val id = Regex("(?:v=|youtu\\.be/|shorts/|live/|embed/)([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)
        if (id != null) {
            preview.web(id)
            thread {
                try {
                    val image = java.net.URL("https://i.ytimg.com/vi/$id/mqdefault.jpg").openStream()
                        .use { BitmapFactory.decodeStream(it) }
                    runOnUiThread { if (url == lookup && image != null) preview.thumb.setImageBitmap(image) }
                } catch (e: Exception) { /* tanpa thumbnail */ }
            }
        }
        info.visibility = View.VISIBLE
        info.text = "Getting video info..."
        thread {
            try {
                val video = Engine.lookup(applicationContext, url)
                runOnUiThread {
                    if (url == lookup && !isDestroyed) {
                        meta = video
                        info.text = "${video.title}\nDuration ${clock(video.duration.toInt())}. Tap the video to play."
                        preview.aspect(video.width, video.height)
                        val stream = video.streamUrl
                        if (stream != null) preview.fallback(stream, video.headers)
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    if (url == lookup && meta == null) {
                        lookup = ""
                        preview.message("Could not read video info")
                        info.text = "Could not load the video. Check your connection, then paste the link again."
                    }
                }
            }
        }
    }

    private fun openResult(share: Boolean) {
        val uri = Job.result ?: return
        val send = if (share) Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
            else Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
        send.clipData = ClipData.newRawUri("clip", uri)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(send, if (share) "Share clip" else "Open clip")) }
        catch (e: Exception) { say("No app can open this video.") }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(6).toFloat() }

    private fun gradient() = shape(ACCENT)

    private fun card() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(t: String, size: Float, color: Int) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
    }

    private fun field(h: String, numeric: Boolean) = EditText(this).apply {
        hint = h
        isSingleLine = true
        textSize = 16f
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        background = shape(PANEL)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        if (numeric) inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
    }

    private fun LinearLayout.put(v: View, top: Int = 12) =
        addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = INK
        window.navigationBarColor = INK
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(32), dp(24), dp(24))
        }
        box.put(label("AmbaClip", 34f, TEXT).apply { typeface = Typeface.create("sans-serif-black", Typeface.NORMAL) }, 0)
        box.put(label("Keep just the good part.", 15f, MUTED), 0)

        // Format manual supaya desimal (1:30.5) bisa diketik
        val link = field("YouTube link", false)
        linkField = link
        val start = field("Start  1:30", false)
        val end = field("End  2:00", false)
        val source = card()
        val paste = label("Paste link", 14f, ACCENT).apply {
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END
            setPadding(dp(8), dp(10), dp(4), dp(10))
        }
        press(paste)
        paste.setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val copied = clipboard.primaryClip?.getItemAt(0)?.text
            if (copied == null) say("Nothing to paste. Copy a YouTube link first.") else link.setText(copied)
        }
        val linkBox = card()
        linkBox.put(paste, 0)
        linkBox.put(link, 0)
        source.put(linkBox, 0)
        val row = LinearLayout(this)
        row.addView(start, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
        row.addView(end, LinearLayout.LayoutParams(0, -2, 1f))
        source.put(row)
        preview = PreviewView(this)
        preview.onTap = { tapped = true }
        info = label("", 14f, MUTED).apply { visibility = View.GONE }
        source.put(preview)
        source.put(info, 8)
        fun applyRange() {
            val a = seconds(start.text.toString()) ?: return
            val b = seconds(end.text.toString())
            preview.range(a, if (b != null && b > a) b else a + 30)
        }
        val rangeLater = Runnable { applyRange() }
        val onTime = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                preview.removeCallbacks(rangeLater)
                preview.postDelayed(rangeLater, 700)
            }
        }
        start.addTextChangedListener(onTime)
        end.addTextChangedListener(onTime)
        link.addTextChangedListener(object : TextWatcher {
            val load = Runnable {
                Regex("https?://\\S*youtu\\S+").find(link.text.toString())?.let { loadVideo(it.value) }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { link.removeCallbacks(load); link.postDelayed(load, 800) }
        })
        box.put(source, 20)

        val options = card()
        options.put(label("Quality", 14f, MUTED))
        val qualities = listOf("Best" to 4320, "1080p" to 1080, "720p" to 720, "480p" to 480, "360p" to 360)
        var res = 720
        val chips = LinearLayout(this)
        val views = qualities.map { (name, value) ->
            label(name, 14f, TEXT).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(12))
                chips.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
                tag = value
            }
        }
        fun paintChips() = views.forEach {
            val on = it.tag == res
            it.background = if (on) gradient() else shape(PANEL)
            it.setTextColor(TEXT)
        }
        views.forEach { v -> press(v); v.setOnClickListener { res = v.tag as Int; paintChips() } }
        paintChips()
        options.put(chips, 8)

        val precise = Switch(this).apply {
            text = "Precise cut"
            setTextColor(TEXT)
            isChecked = true
        }
        options.put(precise, 18)
        val vertical = Switch(this).apply {
            text = "Vertical 9:16 "
            setTextColor(TEXT)
        }
        val hint = label("Slide to choose what stays in the frame", 14f, MUTED).apply { visibility = View.GONE }
        val position = SeekBar(this).apply { max = 100; progress = 50; visibility = View.GONE }
        position.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) { preview.crop.position = value }
            override fun onStartTrackingTouch(bar: SeekBar) {
                // ScrollView tidak boleh merebut geseran slider
                bar.parent.requestDisallowInterceptTouchEvent(true)
            }
            override fun onStopTrackingTouch(bar: SeekBar) { slid = true }
        })
        val cropBox = card()
        cropBox.put(vertical, 0)
        cropBox.put(hint, 12)
        cropBox.put(position, 8)
        options.put(cropBox, 12)
        vertical.setOnCheckedChangeListener { _, on ->
            hint.visibility = if (on) View.VISIBLE else View.GONE
            position.visibility = hint.visibility
            preview.crop.visibility = hint.visibility
        }
        box.put(options, 14)

        button = label("Clip and save", 17f, TEXT).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(18))
            background = RippleDrawable(ColorStateList.valueOf(Color.WHITE), gradient(), null)
        }
        press(button)
        box.put(button, 24)
        status = label("Saves to Gallery, album AmbaClip", 14f, MUTED).apply { gravity = Gravity.CENTER }
        box.put(status, 16)
        done = card().apply { visibility = View.GONE }
        where = label("", 14f, TEXT).apply {
            gravity = Gravity.CENTER
            setTextIsSelectable(true)
        }
        done.put(where, 0)
        fun action(name: String, onClick: () -> Unit) = label(name, 15f, TEXT).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(14))
            background = shape(PANEL)
            press(this)
            setOnClickListener { onClick() }
        }
        val actions = LinearLayout(this)
        listOf(
            action("Play") {
                Job.result?.let {
                    startActivity(Intent(this, PlayerActivity::class.java).setData(it)
                        .putExtra("name", Job.path.substringAfterLast('/')))
                }
            },
            action("Gallery") { openResult(false) },
            action("Share") { openResult(true) }
        ).forEach { actions.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }) }
        done.put(actions)
        box.put(done, 16)
        val library = action("My clips") { startActivity(Intent(this, LibraryActivity::class.java)) }
        box.put(library, 16)
        box.put(label("Made by Ko_Tetsoe", 13f, MUTED).apply { gravity = Gravity.CENTER }, 40)

        val help = label("How to use", 14f, ACCENT).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(12))
        }
        help.setOnClickListener { tutorial() }
        box.put(help, 8)
        scroll = ScrollView(this).apply { setBackgroundColor(INK); addView(box) }
        root = FrameLayout(this)
        root.addView(scroll)
        loading = LoadingView(this, onHide = { hidden = true; loading.visibility = View.GONE }, onCancel = { Job.cancel() })
        loading.visibility = View.GONE
        root.addView(loading)
        setContentView(root)
        steps = listOf(
            Step("Paste a link", "Copy a YouTube link, then tap Paste link.", linkBox) { lookup.isNotEmpty() },
            Step("Set the time", "Type where the clip starts and ends, for example 11:30 and 12:00.", row),
            Step("Check your part", "The video waits at your start time. Tap to play.", preview) { tapped },
            Step("Make it vertical", "Turn on Vertical 9:16, then drag the slider to choose what stays in the frame.", cropBox) { slid },
            Step("Save your clip", "Tap Clip and save. Find it in your Gallery and in My clips.", button)
        )
        val prefs = getPreferences(MODE_PRIVATE)
        fun firstTime() {
            if (!prefs.getBoolean("seen3", false)) {
                prefs.edit().putBoolean("seen3", true).apply()
                tutorial()
            }
        }
        if (state == null) intro(root) { firstTime() } else root.post { firstTime() }
        intent.getStringExtra(Intent.EXTRA_TEXT)?.let { link.setText(it) }
        // Siapkan mesin di latar belakang supaya klip pertama tidak menunggu
        thread { try { Engine.ready(applicationContext) } catch (e: Throwable) {} }

        button.setOnClickListener {
            if (Job.running) { Job.cancel(); return@setOnClickListener }
            val url = Regex("https?://\\S+").find(link.text.toString())?.value ?: ""
            val a = seconds(start.text.toString())
            val b = seconds(end.text.toString())
            if (url.isEmpty() || a == null || b == null || b <= a) {
                say("Check the link and times. End must be after start.")
                return@setOnClickListener
            }
            val length = meta?.takeIf { it.url == lookup }?.duration ?: 0.0
            if (length > 0 && a >= length) {
                say("Start is past the end of the video.")
                return@setOnClickListener
            }
            preview.pause()
            val begin = {
                if (!Job.running) {
                    hidden = false
                    loading.picture(preview.thumb.drawable)
                    Job.running = true
                    Job.canceled = false
                    Job.progress = 0f
                    Job.result = null
                    Job.stage = "Preparing"
                    Job.started = SystemClock.elapsedRealtime()
                    startForegroundService(Intent(this, ClipService::class.java)
                        .putExtra("url", url).putExtra("info", meta?.takeIf { url == lookup }?.json?.absolutePath).putExtra("a", a).putExtra("b", b)
                        .putExtra("res", res).putExtra("exact", precise.isChecked).putExtra("vertical", vertical.isChecked).putExtra("position", position.progress))
                }
            }
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                pending = begin
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            } else begin()
        }
    }

    /** Opening: two clip brackets close in on the name, then a loading bar fills. */
    private fun intro(root: FrameLayout, after: () -> Unit) {
        val cover = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(INK)
        }
        fun heavy(t: String, size: Float, color: Int) = label(t, size, color).apply {
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        }
        val left = heavy("[", 56f, ACCENT)
        val name = heavy(" AmbaClip ", 34f, TEXT)
        val right = heavy("]", 56f, ACCENT)
        val title = LinearLayout(this).apply { gravity = Gravity.CENTER }
        listOf(left, name, right).forEach { title.addView(it) }
        val tagline = label("Keep just the good part.", 16f, MUTED).apply { gravity = Gravity.CENTER; alpha = 0f }
        val bar = View(this).apply { background = shape(ACCENT); scaleX = 0f }
        cover.addView(title)
        cover.addView(tagline)
        cover.addView(bar, LinearLayout.LayoutParams(dp(180), dp(4)).apply { topMargin = dp(32) })
        root.addView(cover)
        left.translationX = -dp(160).toFloat()
        right.translationX = dp(160).toFloat()
        name.alpha = 0f
        name.scaleX = 0.7f
        name.scaleY = 0.7f
        left.animate().translationX(0f).setStartDelay(200).setDuration(900).setInterpolator(OvershootInterpolator())
        right.animate().translationX(0f).setStartDelay(200).setDuration(900).setInterpolator(OvershootInterpolator())
        name.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(900).setDuration(700)
        tagline.animate().alpha(1f).setStartDelay(1600).setDuration(600)
        bar.animate().scaleX(1f).setStartDelay(1400).setDuration(2400)
        jingle = android.media.MediaPlayer.create(this, R.raw.opening)?.apply {
            setOnCompletionListener { stopJingle() }
            start()
        }
        var closed = false
        fun finishIntro() {
            if (closed || isDestroyed) return
            closed = true
            cover.animate().alpha(0f).setStartDelay(0).setDuration(500)
                .withEndAction { root.removeView(cover); after() }
        }
        cover.setOnClickListener { stopJingle(); finishIntro() }
        cover.postDelayed({ finishIntro() }, 4000)
    }

    private fun stopJingle() {
        jingle?.release()
        jingle = null
    }

    override fun onStop() { stopJingle(); super.onStop() }

    private fun tutorial() {
        if (coach != null || steps.isEmpty()) return
        slid = false
        tapped = false
        val c = Coach(this, scroll, steps) { coach = null }
        coach = c
        root.addView(c)
    }

    private fun press(v: View) = v.setOnTouchListener { view, e ->
        val s = if (e.action == MotionEvent.ACTION_DOWN) 0.96f else 1f
        if (e.action != MotionEvent.ACTION_MOVE) view.animate().scaleX(s).scaleY(s).setDuration(120)
        false
    }

    private fun say(msg: String) {
        status.text = msg
        status.alpha = 0f
        status.animate().alpha(1f).setDuration(300)
    }

    private fun setWorking(on: Boolean) {
        working = on
        button.text = if (on) "Cancel" else "Clip and save"
        loading.visibility = if (on && !hidden) View.VISIBLE else View.GONE
    }
}
