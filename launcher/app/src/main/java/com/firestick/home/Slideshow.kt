package com.firestick.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Reads the photo list from a *shared* Google Photos album link (photos.app.goo.gl/... or
 * photos.google.com/share/...). Shared-album pages embed each photo's lh3.googleusercontent.com URL,
 * so no Google sign-in or API key is needed. (Google closed its Photos Library API to apps like
 * this in 2025, so a shared link is the practical way in.)
 */
object GooglePhotos {
    private val PHOTO_RE = Regex("\"(https://lh3\\.googleusercontent\\.com/pw/[A-Za-z0-9_\\-]{40,})\"")

    /** Tries a few times: the album page is ~1 MB, which is slow on a weak connection. */
    fun fetchPhotoUrls(albumUrl: String): List<String> {
        var last: Exception? = null
        repeat(3) { attempt ->
            try { return fetchOnce(albumUrl) } catch (e: Exception) { last = e; Thread.sleep(5000L * (attempt + 1)) }
        }
        throw last ?: RuntimeException("failed")
    }

    private fun fetchOnce(albumUrl: String): List<String> {
        var url = URL(albumUrl)
        var conn: HttpURLConnection
        var hops = 0
        while (true) { // follow redirects manually (goo.gl -> photos.google.com crosses hosts)
            conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 30000; readTimeout = 90000
                setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Safari/537.36")
                setRequestProperty("Accept-Language", "en-US")
            }
            val code = conn.responseCode
            if (code in 300..399 && hops++ < 8) {
                url = URL(url, conn.getHeaderField("Location")); conn.disconnect(); continue
            }
            if (code != 200) throw RuntimeException("Album page returned HTTP $code")
            break
        }
        val html = conn.inputStream.bufferedReader().use { it.readText() }
        return PHOTO_RE.findAll(html).map { it.groupValues[1] }.distinct().toList()
    }
}

/**
 * One slide: the whole photo fitted inside the frame (nothing cut off), over a blurred, darkened,
 * zoomed copy of itself that fills the empty space at the sides/top.
 */
private class Slide(ctx: Context) : FrameLayout(ctx) {
    val bg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setColorFilter(0x99000000.toInt()) }
    val fg = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    init { addView(bg, LayoutParams(-1, -1)); addView(fg, LayoutParams(-1, -1)) }
    fun set(photo: Bitmap, blurred: Bitmap) { fg.setImageBitmap(photo); bg.setImageBitmap(blurred) }
}

/** Two stacked slides that cross-fade through the album. Downloads are cached on disk. */
class SlideshowView(ctx: Context) : FrameLayout(ctx) {
    private val a = Slide(ctx)
    private val b = Slide(ctx).apply { alpha = 0f }
    private var front = a
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var photos: List<String> = emptyList()
    private var index = 0
    private var running = false
    var intervalMs = 10_000L
    var onStatus: (String?) -> Unit = {}

    init { addView(a, LayoutParams(-1, -1)); addView(b, LayoutParams(-1, -1)) }

    private val tick = object : Runnable {
        override fun run() {
            if (!running || photos.isEmpty()) return
            showNext()
            main.postDelayed(this, intervalMs)
        }
    }

    fun setPhotos(list: List<String>, shuffle: Boolean) {
        photos = if (shuffle) list.shuffled() else list
        index = 0
        restart()
    }

    fun start() { running = true; restart() }
    fun stop() { running = false; main.removeCallbacks(tick) }

    private fun restart() {
        main.removeCallbacks(tick)
        if (running && photos.isNotEmpty()) main.post(tick)
    }

    private fun showNext() {
        val url = photos[index % photos.size]; index++
        val w = width.coerceAtLeast(1280); val h = height.coerceAtLeast(400)
        io.execute {
            val bmp = try { load(url, w, h) } catch (e: Exception) { null }
            val blur = bmp?.let { blurred(it) }
            main.post {
                if (bmp == null) { onStatus("Couldn't load a photo (check Wi-Fi)"); return@post }
                onStatus(null)
                val back = if (front === a) b else a
                back.set(bmp, blur!!)
                back.animate().alpha(1f).setDuration(1200).start()
                front.animate().alpha(0f).setDuration(1200).start()
                front = back
            }
        }
    }

    private fun load(url: String, w: Int, h: Int): Bitmap? {
        val dir = File(context.cacheDir, "photos").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-1").digest("$url fit".toByteArray()).joinToString("") { "%02x".format(it) }
        val f = File(dir, "$name.jpg")
        if (!f.exists()) {
            // =wW-hH: scaled to fit inside the box, keeping the whole photo (no "-c" crop).
            val conn = URL("$url=w$w-h$h").openConnection() as HttpURLConnection
            conn.connectTimeout = 30000; conn.readTimeout = 90000
            if (conn.responseCode != 200) return null
            val tmp = File(dir, "$name.part")
            conn.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
            tmp.renameTo(f)
            trimCache(dir)
        }
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
    }

    /** Cheap blur: shrink to a few dozen pixels, then let the ImageView scale it back up smoothly. */
    private fun blurred(src: Bitmap): Bitmap {
        val small = Bitmap.createScaledBitmap(src, 32, (32f * src.height / src.width).toInt().coerceAtLeast(8), true)
        return Bitmap.createScaledBitmap(small, 320, (320f * src.height / src.width).toInt().coerceAtLeast(80), true)
    }

    private fun trimCache(dir: File) {
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) { if (total < 150L * 1024 * 1024) break; total -= f.length(); f.delete() }
    }
}
