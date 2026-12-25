package com.ambaclip

import android.app.*
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import kotlin.concurrent.thread

const val FOLDER = "Movies/AmbaClip"

/** State shared with the screen, so it survives leaving and reopening the app. */
object Job {
    @Volatile var running = false
    @Volatile var canceled = false
    @Volatile var stage = ""
    @Volatile var progress = 0f
    @Volatile var message = ""
    @Volatile var result: Uri? = null
    @Volatile var path = ""
    @Volatile var started = 0L

    fun cancel() {
        canceled = true
        stage = "Canceling"
        YoutubeDL.getInstance().destroyProcessById("klip")
        FastClip.cancel()
    }
}

class ClipService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "cancel") {
            Job.cancel()
            return START_NOT_STICKY
        }
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("clip", "Clipping", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, note("Preparing", true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        val url = intent.getStringExtra("url")!!
        val info = intent.getStringExtra("info")?.let { File(it) }
        val a = intent.getDoubleExtra("a", 0.0)
        val b = intent.getDoubleExtra("b", 0.0)
        val res = intent.getIntExtra("res", 720)
        val exact = intent.getBooleanExtra("exact", true)
        val vertical = intent.getBooleanExtra("vertical", false)
        val position = intent.getIntExtra("position", 50)
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "klip:clip")
        lock.acquire(60 * 60 * 1000L)

        thread {
            try {
                clip(url, info, a, b, res, exact, vertical, position)
                Job.message = "Done! Saved to your gallery."
            } catch (e: Throwable) {
                // Tampilkan baris error saja, tanpa URL panjang
                val reason = e.message.orEmpty().lines().lastOrNull { it.isNotBlank() }
                    ?.replace(Regex("https?://\\S+"), "")
                    ?.replace(Regex("([\\w$]+\\.)+\\w*(Exception|Error):\\s*"), "")?.take(160)
                Job.message = if (Job.canceled) "Canceled" else "Failed: $reason"
            }
            // Hapus semua file sementara, berhasil maupun gagal
            File(cacheDir, "klip").deleteRecursively()
            val ok = Job.result != null
            Job.running = false
            if (ok) try { Engine.updateIfOld(applicationContext) } catch (e: Throwable) {}
            if (lock.isHeld) lock.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            manager.notify(2, note(Job.message, false))
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun note(text: String, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, "clip")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("AmbaClip")
            .setContentText(text)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
        if (ongoing) {
            builder.setProgress(100, (Job.progress * 100).toInt(), Job.progress <= 0)
            val stop = PendingIntent.getService(this, 1,
                Intent(this, ClipService::class.java).setAction("cancel"), PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(null, "Cancel", stop).build())
        }
        return builder.build()
    }

    private fun clip(url: String, info: File?, a: Double, b: Double, res: Int,
                     exact: Boolean, vertical: Boolean, position: Int) {
        Engine.ready(applicationContext)
        if (Job.canceled) error("Canceled")
        val dir = File(cacheDir, "klip")
        // Crop butuh encode ulang, jadi vertikal selalu di-encode
        val encode = exact || vertical
        // Jalur cepat dulu; kalau tidak bisa, pakai yt-dlp seperti biasa
        try {
            try {
                fast(dir, url, info, a, b, res, encode, vertical, position)
            } catch (e: Exception) {
                if (Job.canceled || e.message != "HTTP 403") throw e
                // Link lama ditolak (mis. IP seluler berubah): ambil link baru, coba cepat sekali lagi
                Job.progress = 0f
                fast(dir, url, null, a, b, res, encode, vertical, position, true)
            }
        } catch (e: Exception) {
            if (Job.canceled) throw e
            // Alasan hanya dicatat di log, tidak ditampilkan ke pengguna
            android.util.Log.w("AmbaClip", "Fast path failed: ${e.message}")
            Job.progress = 0f
            try {
                download(dir, url, info, a, b, res, encode, vertical, position, true)
            } catch (again: Exception) {
                if (Job.canceled) throw again
                Job.stage = "Retrying"
                Job.progress = 0f
                Engine.update(applicationContext)
                download(dir, url, null, a, b, res, encode, vertical, position, false)
            }
        }
        if (Job.canceled) error("Canceled")

        Job.stage = "Saving"
        val file = dir.listFiles()?.filter { it.extension == "mp4" }?.maxByOrNull { it.length() }
            ?: error("No file was created")
        save(file)
        file.delete()
    }

    private fun fast(dir: File, url: String, info: File?, a: Double, b: Double, res: Int,
                     encode: Boolean, vertical: Boolean, position: Int, refresh: Boolean = false) {
        check(res <= 1080) { "Use yt-dlp for Best" }
        dir.deleteRecursively()
        dir.mkdirs()
        Job.stage = "Reading video info"
        // refresh: link lama ditolak, jadi harus benar-benar baca ulang
        val meta = if (refresh) Engine.lookup(applicationContext, url).json
            else Engine.info(applicationContext, url)
        val title = org.json.JSONObject(meta.readText()).optString("title")
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().take(60).ifEmpty { "clip" }
        Job.stage = "Downloading"
        var shown = -1
        FastClip.run(this, meta, dir, File(dir, "${title}_${System.currentTimeMillis() / 1000}.mp4"),
            a, b, res, encode, vertical, position) { name, p ->
            Job.stage = name
            Job.progress = p.coerceIn(0f, 1f)
            val whole = (Job.progress * 100).toInt()
            if (whole > shown) {
                shown = whole
                getSystemService(NotificationManager::class.java).notify(1, note("$name $shown%", true))
            }
        }
        File(dir, "v.mp4").delete()
    }

    private fun download(dir: File, url: String, info: File?, a: Double, b: Double, res: Int,
                         encode: Boolean, vertical: Boolean, position: Int, hardware: Boolean) {
        dir.deleteRecursively()
        dir.mkdirs()
        Job.stage = "Connecting to YouTube"
        val cached = info != null && info.exists() &&
            System.currentTimeMillis() - info.lastModified() < 60 * 60 * 1000L
        val req = Engine.request(this, if (cached) null else url).apply {
            if (cached) addOption("--load-info-json", info!!.absolutePath)
            addOption("--download-sections", "*$a-$b")
            // Hindari HLS (m3u8): ffmpeg di Android gagal membukanya
            addOption("-f", "bv*[protocol=https]+ba[protocol=https]/b[protocol=https]/bv*+ba/b")
            addOption("-S", "res:$res,vcodec:h264,proto:https,acodec:m4a")
            addOption("--merge-output-format", "mp4")
            if (encode) {
                addOption("--force-keyframes-at-cuts")
                val codec = if (hardware) "-c:v h264_mediacodec -b:v ${bitrate(res)}"
                    else "-c:v libx264 -preset ultrafast -crf 21"
                val crop = if (vertical) " -vf \"crop='min(iw,trunc(ih*9/32)*2)':ih:(iw-ow)*$position/100:0\"" else ""
                addOption("--downloader-args", "ffmpeg_o:$codec$crop")
            }
            addOption("-o", "${dir.absolutePath}/%(title).60s_%(epoch)s.%(ext)s")
        }
        val time = Regex("time=(\\d+):(\\d+):(\\d+(\\.\\d+)?)")
        var shown = -1
        YoutubeDL.getInstance().execute(req, "klip") { percent, _, line ->
            val m = time.find(line)
            val p = if (m != null) {
                val (h, min, s) = m.destructured
                ((h.toInt() * 3600 + min.toInt() * 60 + s.toDouble()) / (b - a)).toFloat()
            } else percent / 100f
            if (p > 0) Job.stage = if (encode) "Cutting precisely" else "Downloading"
            if (p > Job.progress) Job.progress = p.coerceAtMost(1f)
            val whole = (Job.progress * 100).toInt()
            if (whole > shown) {
                shown = whole
                getSystemService(NotificationManager::class.java).notify(1, note("Downloading $shown%", true))
            }
        }
        if (dir.listFiles()?.none { it.extension == "mp4" && it.length() > 10_000 } != false) error("Empty video")
    }

    private fun bitrate(res: Int) = when {
        res > 1080 -> "20M"
        res > 720 -> "10M"
        res > 480 -> "6M"
        else -> "3M"
    }

    /** MediaStore: langsung muncul di galeri, tanpa izin penyimpanan. */
    private fun save(file: File) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot write to the gallery")
        try {
            contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            throw e
        }
        var name = file.name
        contentResolver.query(uri, arrayOf(MediaStore.Video.Media.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0)
        }
        Job.path = "Internal storage/$FOLDER/$name"
        Job.result = uri
    }
}
