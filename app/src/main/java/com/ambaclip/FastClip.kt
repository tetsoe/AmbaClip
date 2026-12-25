package com.ambaclip

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONObject

/**
 * Jalur cepat: unduh hanya segmen DASH yang dibutuhkan secara paralel,
 * lalu potong presisi dari file lokal dengan ffmpeg.
 */
object FastClip {
    @Volatile private var process: Process? = null

    fun cancel() { process?.destroy() }

    private class Track(val url: String, val headers: Map<String, String>)
    private class Part(val track: Track, val head: ByteArray, val from: Long, val to: Long, val time: Double)

    fun run(c: Context, meta: File, dir: File, out: File, a: Double, b: Double, res: Int,
            encode: Boolean, vertical: Boolean, position: Int, progress: (String, Float) -> Unit) {
        val formats = JSONObject(meta.readText()).getJSONArray("formats")
        var video: JSONObject? = null
        var audio: JSONObject? = null
        for (i in 0 until formats.length()) {
            val f = formats.getJSONObject(i)
            if (f.optString("protocol") != "https" || f.optString("url").isEmpty()) continue
            val v = f.optString("vcodec", "none")
            val s = f.optString("acodec", "none")
            if (v.startsWith("avc1") && s == "none" && f.optInt("height") <= res) {
                if (f.optInt("height") > (video?.optInt("height") ?: 0)) video = f
            } else if (v == "none" && s.startsWith("mp4a")) {
                if (f.optDouble("abr", 0.0) > (audio?.optDouble("abr", 0.0) ?: -1.0)) audio = f
            }
        }
        fun track(f: JSONObject?): Track {
            checkNotNull(f) { "No direct stream" }
            val headers = mutableMapOf<String, String>()
            f.optJSONObject("http_headers")?.let { h -> h.keys().forEach { headers[it] = h.getString(it) } }
            // yt-dlp menaruh cookie terpisah dari http_headers: "a=1; Domain=..; b=2; Path=.."
            val attributes = setOf("domain", "path", "expires", "secure", "max-age", "version")
            val cookies = f.optString("cookies").split(";").map { it.trim() }
                .filter { it.contains('=') && it.substringBefore('=').lowercase() !in attributes }
            if (cookies.isNotEmpty()) headers["Cookie"] = cookies.joinToString("; ")
            return Track(f.getString("url"), headers)
        }

        val parts = listOf(plan(track(video), a, b), plan(track(audio), a, b))
        val total = parts.sumOf { it.to - it.from + 1 }
        val got = AtomicLong()
        val pool = Executors.newFixedThreadPool(6)
        val files = listOf(File(dir, "v.mp4"), File(dir, "a.m4a"))
        try {
            val tasks = mutableListOf<Callable<Unit>>()
            parts.forEachIndexed { n, part ->
                RandomAccessFile(files[n], "rw").use { it.write(part.head) }
                var start = part.from
                while (start <= part.to) {
                    val first = start
                    val last = minOf(part.to, first + 1024 * 1024 - 1)
                    tasks.add(Callable {
                        val data = fetch(part.track, first, last) { count ->
                            progress("Downloading", 0.7f * got.addAndGet(count.toLong()) / total)
                        }
                        RandomAccessFile(files[n], "rw").use {
                            it.seek(part.head.size + first - part.from)
                            it.write(data)
                        }
                    })
                    start = last + 1
                }
            }
            pool.invokeAll(tasks).forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }

        val crop = if (vertical)
            listOf("-vf", "crop='min(iw,trunc(ih*9/32)*2)':ih:(iw-ow)*$position/100:0") else emptyList()
        fun args(codec: List<String>) = listOf("-y", "-hide_banner",
            "-ss", "${maxOf(0.0, a - parts[0].time)}", "-i", files[0].absolutePath,
            "-ss", "${maxOf(0.0, a - parts[1].time)}", "-i", files[1].absolutePath,
            "-t", "${b - a}", "-map", "0:v:0", "-map", "1:a:0") + codec +
            listOf("-movflags", "+faststart", out.absolutePath)

        val report = { done: Float -> progress("Cutting precisely", 0.7f + 0.3f * done) }
        if (!encode) {
            ffmpeg(c, args(listOf("-c", "copy")), b - a, report)
            return
        }
        val sound = listOf("-c:a", "aac", "-b:a", "128k")
        val bitrate = if (res > 720) "10M" else if (res > 480) "6M" else "3M"
        try {
            ffmpeg(c, args(crop + listOf("-c:v", "h264_mediacodec", "-b:v", bitrate) + sound), b - a, report)
        } catch (e: Exception) {
            if (Job.canceled) throw e
            // File sudah di HP, jadi cukup encode ulang tanpa download lagi
            ffmpeg(c, args(crop + listOf("-c:v", "libx264", "-preset", "ultrafast", "-crf", "21") + sound), b - a, report)
        }
    }

    /** Baca indeks sidx untuk tahu byte mana yang berisi detik a sampai b. */
    private fun plan(t: Track, a: Double, b: Double): Part {
        val head = fetch(t, 0, 512L * 1024 - 1) {}
        val buf = ByteBuffer.wrap(head)
        fun u32(at: Int) = buf.getInt(at).toLong() and 0xffffffffL
        var box = 0
        while (box + 8 <= head.size) {
            val size = u32(box).toInt()
            if (String(head, box + 4, 4) == "sidx") {
                val version = head[box + 8].toInt()
                val scale = u32(box + 16).toDouble()
                var p = box + 20
                val earliest = if (version == 0) u32(p) else buf.getLong(p)
                p += if (version == 0) 4 else 8
                var offset = box + size + if (version == 0) u32(p) else buf.getLong(p)
                p += if (version == 0) 4 else 8
                val count = buf.getShort(p + 2).toInt() and 0xffff
                p += 4
                var time = earliest / scale
                var from = -1L
                var to = -1L
                var startTime = 0.0
                for (i in 0 until count) {
                    val length = u32(p) and 0x7fffffffL
                    val end = time + u32(p + 4) / scale
                    if (end > a && time < b) {
                        if (from < 0) { from = offset; startTime = time }
                        to = offset + length - 1
                    }
                    offset += length
                    time = end
                    p += 12
                }
                check(from >= 0) { "Time is outside the video" }
                // Kepala file tanpa sidx, lalu langsung segmen yang dipilih
                return Part(t, head.copyOfRange(0, box), from, to, startTime)
            }
            if (size < 8) break
            box += size
        }
        error("No segment index")
    }

    private val clients = java.util.concurrent.ConcurrentHashMap<Boolean, OkHttpClient>()

    /**
     * Link YouTube terikat ke alamat IP yang memintanya (parameter ip=).
     * Pakai jenis alamat yang sama (IPv4/IPv6), kalau beda server menjawab 403.
     */
    private fun client(url: String): OkHttpClient {
        val v6 = android.net.Uri.parse(url).getQueryParameter("ip")?.contains(':') == true
        return clients.getOrPut(v6) {
            OkHttpClient.Builder()
                // HTTP/1.1 supaya 6 unduhan benar-benar memakai 6 koneksi
                .protocols(listOf(Protocol.HTTP_1_1))
                .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        val all = Dns.SYSTEM.lookup(hostname)
                        return all.filter { if (v6) it is Inet6Address else it is Inet4Address }.ifEmpty { all }
                    }
                })
                .build()
        }
    }

    private fun fetch(t: Track, from: Long, to: Long, read: (Int) -> Unit): ByteArray {
        var last: Exception? = null
        var forbidden = false
        repeat(3) { attempt ->
            if (Job.canceled) error("Canceled")
            var counted = 0
            try {
                // Rentang tertutup dulu (rentang terbuka diperlambat YouTube), setelah 403 taruh di URL
                val inUrl = attempt > 0 && forbidden
                val request = Request.Builder()
                    .url(if (inUrl) "${t.url}&range=$from-$to" else t.url)
                t.headers.forEach { (k, v) -> request.header(k, v) }
                if (!inUrl) request.header("Range", "bytes=$from-$to")
                client(t.url).newCall(request.build()).execute().use { res ->
                    check(res.code == 206 || (inUrl && res.code == 200)) { "HTTP ${res.code}" }
                    val out = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(32 * 1024)
                    res.body!!.byteStream().use { input ->
                        // Berhenti begitu bagian yang dibutuhkan sudah lengkap
                        while (out.size() < to - from + 1) {
                            val n = input.read(chunk, 0, minOf(chunk.size.toLong(), to - from + 1 - out.size()).toInt())
                            if (n < 0) break
                            if (Job.canceled) error("Canceled")
                            out.write(chunk, 0, n)
                            counted += n
                            read(n)
                        }
                    }
                    val data = out.toByteArray()
                    // File bisa lebih pendek dari rentang kepala yang diminta
                    val whole = res.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                    val expected = minOf(to, (whole ?: (to + 1)) - 1) - from + 1
                    // Tanpa Content-Range (rentang di URL), panjang boleh lebih pendek di ujung file
                    check(if (inUrl) data.size in 1..(to - from + 1).toInt() else data.size.toLong() == expected) {
                        "Connection dropped"
                    }
                    return data
                }
            } catch (e: Exception) {
                read(-counted)
                if (e.message == "HTTP 403") forbidden = true
                last = e
            }
        }
        throw last!!
    }

    private fun ffmpeg(c: Context, args: List<String>, length: Double, progress: (Float) -> Unit) {
        val native = c.applicationInfo.nativeLibraryDir
        val packages = File(c.noBackupFilesDir, "youtubedl-android/packages")
        val builder = ProcessBuilder(listOf("$native/libffmpeg.so") + args).redirectErrorStream(true)
        builder.environment()["LD_LIBRARY_PATH"] =
            "${packages.absolutePath}/python/usr/lib:${packages.absolutePath}/ffmpeg/usr/lib"
        val p = builder.start()
        process = p
        val time = Regex("time=(\\d+):(\\d+):(\\d+(\\.\\d+)?)")
        var last = ""
        // ffmpeg memakai \r untuk progres; useLines memecahnya juga
        p.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                if (line.isNotBlank()) last = line
                time.find(line)?.let {
                    val (h, m, s) = it.destructured
                    progress(((h.toInt() * 3600 + m.toInt() * 60 + s.toDouble()) / length).toFloat().coerceIn(0f, 1f))
                }
            }
        }
        val code = p.waitFor()
        process = null
        if (Job.canceled) error("Canceled")
        check(code == 0) { "ffmpeg: ${last.take(150)}" }
    }
}
