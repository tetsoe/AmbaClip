package com.ambaclip

import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * Menampilkan frame pada timestamp awal, lalu diputar manual lewat tombol play.
 * Memakai pemutar YouTube; kalau ditolak, pindah ke MediaPlayer.
 */
class PreviewView(c: Context) : FrameLayout(c), TextureView.SurfaceTextureListener {
    val crop = CropView(c)
    val thumb = ImageView(c)
    var onTap: () -> Unit = {}
    private val stage = FrameLayout(c)
    private val texture = TextureView(c)
    private val caption = TextView(c)
    private val button = TextView(c)
    private val wait = LinearLayout(c)
    private val waitText = TextView(c)
    private var page: WebView? = null
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var spare: Pair<String, Map<String, String>>? = null
    private var webFailed = false
    private var ready = false
    private var playing = false
    private var from = 0
    private var to = 30_000
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val giveUp = Runnable {
        wait.visibility = GONE
        caption.text = "Still loading. Check your connection."
    }

    private val loop = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && ready && playing && p.currentPosition >= to) {
                p.pause()
                jump()
                show(false)
            }
            postDelayed(this, 200)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        minimumHeight = dp(200)
        texture.surfaceTextureListener = this
        thumb.scaleType = ImageView.ScaleType.FIT_CENTER
        stage.addView(texture, LayoutParams(-1, -1))
        stage.addView(thumb, LayoutParams(-1, -1))
        stage.addView(crop, LayoutParams(-1, -1))
        addView(stage, LayoutParams(-1, dp(200), Gravity.CENTER))

        button.textSize = 26f
        button.gravity = Gravity.CENTER
        button.setTextColor(Color.WHITE)
        button.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xB3000000.toInt()) }
        addView(button, LayoutParams(dp(64), dp(64), Gravity.CENTER))

        caption.setTextColor(Color.WHITE)
        caption.textSize = 13f
        caption.setBackgroundColor(0x99000000.toInt())
        caption.setPadding(dp(8), dp(4), dp(8), dp(4))
        addView(caption, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))

        wait.orientation = LinearLayout.VERTICAL
        wait.gravity = Gravity.CENTER
        wait.setBackgroundColor(0x99000000.toInt())
        wait.addView(ProgressBar(c), LinearLayout.LayoutParams(dp(48), dp(48)))
        waitText.setTextColor(Color.WHITE)
        waitText.gravity = Gravity.CENTER
        wait.addView(waitText)
        addView(wait, LayoutParams(-1, -1))

        crop.visibility = GONE
        clear("The video preview appears here")
        setOnClickListener {
            if (wait.visibility != VISIBLE) toggle()
            onTap()
        }
    }

    // Ketukan ditangani di sini, bukan oleh halaman YouTube
    override fun onInterceptTouchEvent(e: MotionEvent) = true
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(loop) }
    override fun onDetachedFromWindow() { removeCallbacks(loop); release(); super.onDetachedFromWindow() }

    private fun toggle() {
        val p = player
        if (page == null && (p == null || !ready)) return
        val start = !playing
        if (page != null) js(if (start) "play()" else "stop()")
        else if (start) p?.start() else p?.pause()
        show(start)
    }

    private fun show(isPlaying: Boolean) {
        playing = isPlaying
        button.text = "▶"
        button.visibility = if (isPlaying || (page == null && player == null)) GONE else VISIBLE
        caption.text = "${clock(from / 1000)} - ${clock(to / 1000)}" +
            if (isPlaying) "  tap to pause" else "  tap to play"
    }

    private fun busy() {
        waitText.text = "Loading ${clock(from / 1000)}..."
        wait.visibility = VISIBLE
        button.visibility = GONE
        removeCallbacks(giveUp)
        postDelayed(giveUp, 20_000)
    }

    private fun idle() {
        removeCallbacks(giveUp)
        wait.visibility = GONE
    }

    private fun frameReady() {
        thumb.visibility = GONE
        idle()
        show(false)
    }

    private fun js(code: String) { page?.evaluateJavascript("if (window.ok) { $code }", null) }

    @Suppress("SetJavaScriptEnabled")
    fun web(id: String) {
        release()
        webFailed = false
        spare = null
        texture.visibility = INVISIBLE
        val w = WebView(context)
        page = w
        w.setBackgroundColor(Color.BLACK)
        w.settings.javaScriptEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.addJavascriptInterface(object {
            @JavascriptInterface fun shown() { post { if (page === w) frameReady() } }
            @JavascriptInterface fun ended() { post { if (page === w) show(false) } }
            @JavascriptInterface fun started() { post { if (page === w) js("a=${from / 1000.0}; b=${to / 1000.0}; cue()") } }
            @JavascriptInterface fun failed() { post { if (page === w) useSpare() } }
        }, "app")
        stage.addView(w, 0, LayoutParams(-1, -1))
        fit(16, 9)
        busy()
        // cue(): putar tanpa suara sebentar sampai frame awal tampil, lalu jeda
        val html = """<body style="margin:0;background:#000"><div id="p"></div>
<script>
var player, seeking=true, running=false, a=${from / 1000.0}, b=${to / 1000.0};
function cue(){ seeking=true; running=false; player.mute(); player.seekTo(a,true); player.playVideo(); }
function play(){ var t=player.getCurrentTime(); if(t<a-1||t>=b-0.3) player.seekTo(a,true); running=true; player.unMute(); player.playVideo(); }
function stop(){ running=false; player.pauseVideo(); }
function onYouTubeIframeAPIReady(){
 player=new YT.Player('p',{width:'100%',height:'100%',videoId:'$id',
  playerVars:{controls:0,playsinline:1,rel:0,start:Math.floor(a)},
  events:{onReady:function(){window.ok=true;app.started();},
   onStateChange:function(e){if(e.data==0){running=false;app.ended();}},
   onError:function(){app.failed();}}});
 setInterval(function(){
  if(!window.ok) return;
  var t=player.getCurrentTime();
  if(seeking){ if(player.getPlayerState()==1 && t>=a-1 && t<b+1){ seeking=false; player.pauseVideo(); app.shown(); } }
  else if(running && t>=b){ stop(); app.ended(); }
 },100);
}
</script>
<style>iframe{position:fixed;top:0;left:0;width:100%;height:100%}</style>
<script src="https://www.youtube.com/iframe_api"></script></body>"""
        w.loadDataWithBaseURL("https://com.ambaclip", html, "text/html", "utf-8", null)
    }

    fun fallback(url: String, headers: Map<String, String>) {
        spare = url to headers
        if (webFailed || page == null) useSpare()
    }

    private fun useSpare() {
        webFailed = true
        closePage()
        thumb.visibility = VISIBLE
        val s = spare
        if (s != null) load(s.first, s.second) else caption.text = "Trying another player..."
    }

    private fun load(url: String, headers: Map<String, String>) {
        release()
        busy()
        texture.visibility = VISIBLE
        val p = MediaPlayer()
        player = p
        try {
            p.setDataSource(context, Uri.parse(url), headers)
            surface?.let { p.setSurface(it) }
            p.setOnVideoSizeChangedListener { _, w, h -> fit(w, h) }
            p.setOnPreparedListener { ready = true; jump() }
            p.setOnSeekCompleteListener { if (!playing) frameReady() }
            p.setOnCompletionListener { jump(); show(false) }
            p.setOnErrorListener { _, _, _ -> unavailable(); true }
            p.prepareAsync()
        } catch (e: Exception) {
            unavailable()
        }
    }

    private fun unavailable() {
        release()
        idle()
        thumb.visibility = VISIBLE
        button.visibility = GONE
        caption.text = "Video preview unavailable. Clipping still works."
    }

    fun range(start: Double, end: Double) {
        from = (start * 1000).toInt()
        to = (end * 1000).toInt()
        if (page == null && player == null) return
        busy()
        playing = false
        if (page != null) js("a=$start; b=$end; cue()")
        else if (ready) { player?.pause(); jump() }
    }

    fun pause() {
        if (playing) toggle()
    }

    fun aspect(w: Int, h: Int) { if (page != null) fit(w, h) }
    fun message(text: String) { caption.text = text }

    fun clear(message: String) {
        idle()
        release()
        button.visibility = GONE
        thumb.setImageDrawable(null)
        thumb.visibility = VISIBLE
        caption.text = message
    }

    private fun jump() {
        val p = player ?: return
        p.seekTo(from.coerceIn(0, maxOf(0, p.duration - 500)).toLong(), MediaPlayer.SEEK_CLOSEST)
    }

    // Area video harus persis seukuran gambar agar bingkai crop akurat
    private fun fit(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || width <= 0) return
        var newW = width
        var newH = width * h / w
        if (newH > dp(420)) { newH = dp(420); newW = newH * w / h }
        stage.layoutParams = LayoutParams(newW, newH, Gravity.CENTER)
    }

    private fun closePage() {
        page?.let { stage.removeView(it); it.destroy() }
        page = null
    }

    private fun release() {
        closePage()
        playing = false
        ready = false
        player?.release()
        player = null
    }

    override fun onSurfaceTextureAvailable(s: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(s)
        player?.setSurface(surface)
    }
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, width: Int, height: Int) {}
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
        player?.setSurface(null)
        surface?.release()
        surface = null
        return true
    }
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
}
