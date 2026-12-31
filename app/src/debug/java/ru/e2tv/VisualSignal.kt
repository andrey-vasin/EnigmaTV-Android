package ru.e2tv

import android.graphics.*
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.ViewGroup
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.abs

/** Local test signal and picons. Only available in the isolated debug build. */
internal class VisualSignal(private val host: MainActivity, private val osd: Osd, private val clip: File) {
    private val handler = Handler(Looper.getMainLooper())
    private val surface by lazy {
        val root = osd.parent as ViewGroup
        (0 until root.childCount).map(root::getChildAt).filterIsInstance<SurfaceView>().single()
    }
    private val icons = mutableSetOf<Bitmap>()
    private val still by lazy {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(clip.absolutePath)
            checkNotNull(reader.getFrameAtTime(1000000,MediaMetadataRetriever.OPTION_CLOSEST_SYNC))
        } finally { reader.release() }
    }
    private val sample = Bitmap.createBitmap(640,360,Bitmap.Config.ARGB_8888)
    private val small = Bitmap.createBitmap(160,90,Bitmap.Config.ARGB_8888)
    private val grid = Canvas(small)
    private val pixels = IntArray(small.width*small.height)
    private val previous = pixels.copyOf()
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    private val stage = Rect(0,0,1920,1080)

    fun seed(channels: List<Channel>) {
        val folder = checkNotNull(host.getExternalFilesDir("picon"))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        for (c in channels) {
            val wide = c.num % 2 == 0
            val bmp = Bitmap.createBitmap(if (wide) 200 else 100,100,Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val x = bmp.width/2f
            paint.color = Color.HSVToColor(floatArrayOf((c.num*67%360).toFloat(),.85f,.86f))
            if (wide) canvas.drawRoundRect(2f,9f,198f,91f,16f,16f,paint)
            else canvas.drawCircle(x,50f,49f,paint)
            paint.color = Color.WHITE
            paint.textSize = 55f
            canvas.drawText(if (wide) "TV "+c.num else c.num.toString(),x,70f,paint)
            File(folder,c.name+".png").outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG,100,it)) }
            bmp.recycle()
            host.picon(c)
        }
    }

    suspend fun delay(ms: Long) = suspendCoroutine<Unit> { task -> handler.postDelayed({ task.resume(Unit) },ms) }

    suspend fun ready(channels: List<Channel>) {
        val until = SystemClock.uptimeMillis()+6000
        while (true) {
            icons.addAll(channels.mapNotNull(host::picon))
            if (icons.size==channels.size) break
            check(SystemClock.uptimeMillis()<until) { "Не загружены тестовые логотипы" }
            delay(40)
        }
        check(still.width>0)
    }

    fun icon(b: Bitmap) = b in icons

    suspend fun readFrame(player: Player) {
        val until = SystemClock.uptimeMillis()+5000
        do {
            delay(40)
            if (player.playing && surface.isShown && surface.holder.surface.isValid) {
                val status = suspendCoroutine<Int> { task ->
                    PixelCopy.request(surface,sample,{ task.resume(it) },handler)
                }
                if (status==PixelCopy.SUCCESS) return
            }
        } while (SystemClock.uptimeMillis()<until)
        error("Нет видеокадра от Android")
    }

    private fun estimatedBox(): Rect {
        val r = osd.auditViewport ?: return stage
        val sx = stage.width().toFloat()/osd.skin.width
        val sy = stage.height().toFloat()/osd.skin.height
        val w = minOf(r.width()*sx,r.height()*sy*16/9)
        val h = w*9/16
        val x = r.exactCenterX()*sx
        val y = r.exactCenterY()*sy
        return Rect((x-w/2).toInt(),(y-h/2).toInt(),(x+w/2).toInt(),(y+h/2).toInt())
    }

    // Sample alpha across the viewport before compositing. A hole outside the
    // real SurfaceView does not count as a visible picture.
    fun compose(layer: Bitmap, output: Bitmap, page: String, problems: MutableList<String>): JSONObject {
        val live = page=="preview" || page=="motion" || page=="live"
        val box = if (live) Rect(surface.left,surface.top,surface.right,surface.bottom) else estimatedBox()
        val expected = estimatedBox()
        val inset = box.width()<1850 || box.height()<1040
        if (live && (abs(box.left-expected.left)>6 || abs(box.top-expected.top)>6 ||
                abs(box.right-expected.right)>6 || abs(box.bottom-expected.bottom)>6)) {
            problems.add("Положение видео отличается от окна скина")
        }
        if (box.isEmpty || !stage.contains(box)) problems.add("Видео за краем экрана")
        val data = JSONObject().put("live",live).put("box",JSONArray(listOf(box.left,box.top,box.right,box.bottom)))
        small.eraseColor(Color.TRANSPARENT)
        grid.drawBitmap(layer,null,Rect(0,0,160,90),null)
        small.getPixels(pixels,0,160,0,0,160,90)
        var total=0; var open=0; var translucent=0
        for (i in pixels.indices) if (box.contains(i%160*12+6,i/160*12+6)) {
            total++
            val alpha = Color.alpha(pixels[i])
            if (alpha<32) open++ else if (alpha<244) translucent++
        }
        val visible = (open+translucent)*100/total.coerceAtLeast(1)
        val kind = when {
            visible<2 -> "закрыт"
            inset -> "в окне"
            open>translucent -> "за списком"
            else -> "через полупрозрачный фон"
        }
        data.put("kind",kind).put("visible",visible)
        if (live && kind=="закрыт") problems.add("Предпросмотр полностью перекрыт")
        val canvas = Canvas(output)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(if (live) sample else still,null,box,filter)
        canvas.drawBitmap(layer,0f,0f,null)
        if (page=="preview" || page=="motion") {
            grid.drawBitmap(output,null,Rect(0,0,160,90),null)
            small.getPixels(pixels,0,160,0,0,160,90)
            if (page=="preview") pixels.copyInto(previous)
            else {
                val changed = pixels.indices.count { i ->
                    box.contains(i%160*12+6,i/160*12+6) &&
                    abs(Color.red(pixels[i])-Color.red(previous[i]))>12
                }
                data.put("changed",changed)
                if (changed<4 && kind!="закрыт") problems.add("В окне не обнаружено движение")
            }
        }
        return data
    }

    fun close() { small.recycle(); sample.recycle(); still.recycle() }
}
