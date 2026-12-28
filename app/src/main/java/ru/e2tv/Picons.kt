package ru.e2tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Try local picon folder, then cache, then download and cache logos. */
class Picons(ctx: Context, private val ready: () -> Unit) {
    private val own: File? = ctx.getExternalFilesDir("picon")
    private val disk = File(ctx.filesDir, "picons").apply { mkdirs() }
    private val mem = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(k: String, v: Bitmap) = v.byteCount
    }
    private val busy = HashSet<String>()
    private val bad = HashSet<String>()
    private val threads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    private val pool = Executors.newFixedThreadPool(2) { task -> Thread(task).also { threads.add(it) } }
    private val ui = Handler(Looper.getMainLooper())

    fun close() {
        pool.shutdownNow()
        threads.forEach(Http::cancel)
        ui.removeCallbacksAndMessages(null)
        mem.evictAll()
    }

    /** Call on main thread. Return null if pending, followed by ready. */
    fun get(ch: Channel): Bitmap? {
        if (pool.isShutdown) return null
        // Keep this URL with its cache key even if a guide refresh completes mid-load.
        val url = ch.piconUrl
        val k = ch.key + "|" + url
        mem.get(k)?.let { return it }
        if (k in bad || !busy.add(k)) return null
        pool.execute {
            val b = try { load(ch.name, url) } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
            ui.post { if (pool.isShutdown) return@post; busy.remove(k); if (b != null) { mem.put(k, b); ready() } else bad.add(k) }
        }
        return null
    }

    /** Retry failed logos after channel list update. */
    fun forget() = bad.clear()

    private fun load(name: String, u: String?): Bitmap? {
        own?.let { d -> File(d, name.replace('/', '_') + ".png").takeIf { it.isFile }?.let { f -> decode(f)?.let { return it } } }
        if (u == null) return initial(name)
        val f = File(disk, MessageDigest.getInstance("MD5").digest(u.toByteArray()).joinToString("") { "%02x".format(it) })
        if (!f.isFile) try { Http.download(u, f, 8 * 1024 * 1024) } catch (e: java.io.IOException) {
            if ("cdn.epg.one" !in u) throw e
            Http.download(u.replace("https://cdn.epg.one/", "http://epg.it999.ru/"), f, 8 * 1024 * 1024)
        }
        return decode(f) ?: run { f.delete(); null }
    }

    // Same 120×90 tile as FOSS. Only cache in memory until a real icon is available.
    private fun initial(name: String): Bitmap {
        val letter = name.trim().takeIf { it.isNotEmpty() }?.let { String(Character.toChars(it.codePointAt(0))) } ?: "?"
        return Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).apply {
            val canvas = Canvas(this)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = Color.rgb(51, 65, 85)
            canvas.drawRoundRect(0f, 0f, 120f, 90f, 8f, 8f, paint)
            paint.color = Color.WHITE
            paint.textSize = 48f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(letter, 60f, 60f, paint)
        }
    }

    private fun decode(f: File): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (o.outWidth / s > 600) s *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        // Downscaled copies smooth out small logos
        return trim(b).apply { setHasMipMap(true) }
    }

    /**
     * epg.one logos appear small over dark squares with vertical gradients. Remove background and trim
     * margins to enlarge logos on any background. Trim only transparent borders for other image types.
     */
    private fun trim(b: Bitmap): Bitmap {
        val w = b.width; val h = b.height
        if (w < 24 || h < 24) return b
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        fun hi(c: Int) = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        fun lo(c: Int) = minOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        fun far(a: Int, c: Int) = maxOf(Math.abs((a shr 16 and 255) - (c shr 16 and 255)), Math.abs((a shr 8 and 255) - (c shr 8 and 255)), Math.abs((a and 255) - (c and 255)))
        fun plate(c: Int) = c ushr 24 > 200 && hi(c) < 130 && hi(c) - lo(c) < 24

        // Sample background from image edges per row
        val bg = arrayOfNulls<Int>(h)
        var good = 0
        for (y in 0 until h) {
            val a = px[y * w + w / 20]; val c = px[y * w + w - 1 - w / 20]
            if (plate(a) && plate(c) && far(a, c) < 16) { bg[y] = a; good++ }
        }
        if (good > h * 6 / 10) {
            for (y in 1 until h) if (bg[y] == null) bg[y] = bg[y - 1]
            for (y in h - 2 downTo 0) if (bg[y] == null) bg[y] = bg[y + 1]
            val edge = maxOf(1, w / 20); val cap = maxOf(1, h / 16)     // Square border and edge highlight
            for (y in 0 until h) for (x in 0 until w) {
                val k = y * w + x; val c = px[k]
                if (x < edge || y < cap || x >= w - edge || y >= h - cap) { px[k] = 0; continue }
                // Gray no lighter than background belongs to shadow or frame
                if (hi(c) - lo(c) < 28 && hi(c) <= hi(bg[y]!!) + 8) { px[k] = 0; continue }
                val al = ((far(c, bg[y]!!) - 14) * 255 / 46).coerceIn(0, 255) * (c ushr 24) / 255
                px[k] = (al shl 24) or (c and 0xFFFFFF)
            }
        }
        var l = w; var t = h; var r = -1; var d = -1
        for (y in 0 until h) for (x in 0 until w) if (px[y * w + x] ushr 24 > 110) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > d) d = y }
        if (r - l < w / 6 || d - t < h / 12) return b       // If little remains, preserve the original dark logo
        l = maxOf(0, l - 1); t = maxOf(0, t - 1); r = minOf(w - 1, r + 1); d = minOf(h - 1, d + 1)
        val nw = r - l + 1; val nh = d - t + 1
        return Bitmap.createBitmap(px, t * w + l, w, nw, nh, Bitmap.Config.ARGB_8888)
    }
}
