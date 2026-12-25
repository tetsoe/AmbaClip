package com.ambaclip

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import org.json.JSONObject

/** Info video yang sudah diambil untuk preview, dipakai ulang saat memotong. */
data class VideoMeta(
    val url: String,
    val title: String,
    val duration: Double,
    val thumbnail: String,
    val streamUrl: String?,
    val headers: Map<String, String>,
    val width: Int,
    val height: Int,
    val json: File
)

object Engine {
    @Synchronized
    fun ready(c: Context) {
        val app = c.applicationContext
        YoutubeDL.getInstance().init(app)
        FFmpeg.getInstance().init(app)
    }

    /** yt-dlp harus baru: versi lama menghasilkan link yang ditolak YouTube (403). */
    fun updateIfOld(c: Context) {
        val last = c.getSharedPreferences("engine", Context.MODE_PRIVATE).getLong("nightly", 0)
        if (System.currentTimeMillis() - last > 12 * 60 * 60 * 1000L) update(c)
    }

    @Synchronized
    fun update(c: Context) {
        try {
            YoutubeDL.getInstance().updateYoutubeDL(c.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
            c.getSharedPreferences("engine", Context.MODE_PRIVATE).edit()
                .putLong("nightly", System.currentTimeMillis()).apply()
        } catch (e: Exception) { /* pakai versi yang ada */ }
    }

    fun request(c: Context, url: String?): YoutubeDLRequest {
        val r = if (url == null) YoutubeDLRequest(emptyList<String>()) else YoutubeDLRequest(url)
        r.addOption("--no-playlist")
        r.addOption("--js-runtimes", "quickjs:${c.applicationInfo.nativeLibraryDir}/libqjs.so")
        return r
    }

    /** File info yang masih bisa dipakai (link YouTube berlaku beberapa jam), atau null. */
    fun cached(c: Context, url: String): File? =
        File(c.cacheDir, "info_${url.hashCode()}.json").takeIf {
            it.exists() && System.currentTimeMillis() - it.lastModified() < 4 * 60 * 60 * 1000L
        }

    /** Untuk memotong: pakai info yang ada. Kalau preview sedang membaca, tunggu hasilnya. */
    @Synchronized
    fun info(c: Context, url: String): File = cached(c, url) ?: lookup(c, url).json

    @Synchronized
    fun lookup(c: Context, url: String): VideoMeta {
        ready(c)
        val prefs = c.getSharedPreferences("engine", Context.MODE_PRIVATE)
        if (prefs.getLong("nightly", 0) == 0L &&
            System.currentTimeMillis() - prefs.getLong("tried", 0) > 60 * 60 * 1000L) {
            prefs.edit().putLong("tried", System.currentTimeMillis()).apply()
            update(c)
        }
        fun dump(): String {
            val r = request(c, url)
            r.addOption("--dump-json")
            r.addOption("--no-warnings")
            return YoutubeDL.getInstance().execute(r).out
        }
        // Mesin bawaan bisa terlalu lama: perbarui hanya kalau gagal
        val out = try { dump() } catch (e: Exception) { update(c); dump() }
        val text = out.lines().lastOrNull { it.startsWith("{") } ?: error("No video info")
        val o = JSONObject(text)
        val file = File(c.cacheDir, "info_${url.hashCode()}.json").apply { writeText(text) }

        // Pilih stream ringan yang bisa diputar langsung oleh Android
        var best: JSONObject? = null
        var bestScore = 0
        val formats = o.optJSONArray("formats")
        if (formats != null) for (i in 0 until formats.length()) {
            val f = formats.getJSONObject(i)
            if (!f.optString("vcodec").startsWith("avc1") || f.optString("url").isEmpty()) continue
            val height = f.optInt("height")
            if (height <= 0 || height > 720) continue
            val protocol = f.optString("protocol")
            if (protocol != "https" && !protocol.startsWith("m3u8")) continue
            val audio = f.optString("acodec") != "none"
            val score = (if (audio) 10000 else 0) + (if (protocol == "https") 2000 else 0) +
                (1000 - Math.abs(height - 360))
            if (score > bestScore) { best = f; bestScore = score }
        }
        val headers = mutableMapOf<String, String>()
        best?.optJSONObject("http_headers")?.let { h -> h.keys().forEach { headers[it] = h.getString(it) } }
        return VideoMeta(url, o.optString("title"), o.optDouble("duration", 0.0),
            o.optString("thumbnail"), best?.optString("url"), headers,
            o.optInt("width"), o.optInt("height"), file)
    }
}

// "90", "1:30", "1:30.5", "1:02:03"
fun seconds(s: String): Double? {
    val p = s.trim().replace(',', '.').split(":").map { it.toDoubleOrNull() ?: return null }
    if (p.size > 3 || p.any { it < 0 }) return null
    return p.fold(0.0) { total, x -> total * 60 + x }
}

fun clock(total: Int): String =
    if (total >= 3600) "%d:%02d:%02d".format(total / 3600, total / 60 % 60, total % 60)
    else "%d:%02d".format(total / 60, total % 60)
