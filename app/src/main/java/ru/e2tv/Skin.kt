package ru.e2tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream

/** skin.xml node. */
class Node(val tag: String) {
    internal var status: SkinStatus? = null
    val attrs = HashMap<String, String>()
    val children = ArrayList<Node>()
    var text = ""
    operator fun get(k: String): String? = attrs[k]
    fun int(k: String, def: Int) = attrs[k]?.trim()?.toIntOrNull() ?: def
    fun flag(k: String) = attrs[k] == "1"
    fun all(tag: String) = children.filter { it.tag == tag }
}

/** Skin files in APK or device directory follow /usr/share/enigma2 paths. */
class SkinStore(private val ctx: Context) {
    /** Custom skins go into skins/<Name>/skin.xml with fonts in skins/fonts. */
    val dir: File? = ctx.getExternalFilesDir("skins")
    val cache: File = ctx.cacheDir

    fun open(path: String): InputStream? {
        if (path.split('/').any { it == ".." }) return null
        dir?.let { val f = File(it, path); if (f.isFile) return f.inputStream() }
        return try { ctx.assets.open("skins/$path") } catch (e: Exception) { null }
    }

    fun typeface(ins: InputStream, base: String): Typeface = try {
        // Cache corrected font by content to avoid collisions between skins
        val src = ins.use { it.readBytes() }
        val ready = File(cache, "font_${src.contentHashCode()}_${src.size}.ttf")
        if (!ready.isFile) { val tmp = File(cache, "font.tmp"); tmp.writeBytes(fixFont(src)); tmp.renameTo(ready) }
        Typeface.createFromFile(ready)
    } catch (e: Exception) { Log.w("E2TV", "шрифт $base", e); Typeface.SANS_SERIF }

    fun names(): List<String> {
        val r = java.util.TreeSet(String.CASE_INSENSITIVE_ORDER)
        ctx.assets.list("skins")?.filterTo(r) { it != "fonts" }
        dir?.listFiles()?.filter { File(it, "skin.xml").isFile }?.mapTo(r) { it.name }
        return Studio.ordered(r.toList(), MainActivity.DEF_SKIN)
    }
}

/** Parsed Enigma2 skin.xml. */
class Skin(val name: String, private val store: SkinStore) {
    var width = 1280; private set
    var height = 720; private set
    private val colors = HashMap<String, Int>()
    private val style = HashMap<String, String>()
    private val border = HashMap<String, String>()
    private val fontFiles = HashMap<String, String>()
    private val aliases = HashMap<String, Pair<String, Float>>()
    private val faces = HashMap<String, Typeface>()
    private val bitmaps = HashMap<String, Bitmap?>()
    var titleX = 20; private set
    var titleY = 10; private set
    var titleFont = "Regular;30"; private set
    val screens = HashMap<String, Node>()
    var nativeMetrics = false
        private set

    init { load("skin.xml", 0) }

    private fun load(file: String, depth: Int) {
        val root = store.open("$name/$file")?.use { parse(it) } ?: run {
            if (depth == 0) throw IllegalArgumentException("нет $name/skin.xml")
            return
        }
        if (depth == 0) nativeMetrics = root.flag("nativeMetrics")
        for (n in root.children) when (n.tag) {
            "include" -> n["filename"]?.let { if (depth < 4) load(it.removePrefix("$name/"), depth + 1) }
            "output" -> n.all("resolution").firstOrNull()?.let {
                width = it.int("xres", width); height = it.int("yres", height)
            }
            "colors" -> n.all("color").forEach { c -> c["name"]?.let { k -> colors[k] = color(c["value"], Color.WHITE) } }
            "fonts" -> n.children.forEach { f ->
                val nm = f["name"] ?: return@forEach
                if (f.tag == "alias") aliases[nm] = (f["font"] ?: "Regular") to (f["size"]?.toFloatOrNull() ?: 28f)
                else if (f.tag == "font") f["filename"]?.let { fontFiles[nm] = it }
            }
            "windowstyle" -> if (n.int("id", 0) == 0) style(n)
            "screen" -> n["name"]?.let { screens[it] = n }
        }
        // Keep only the few required screens in memory
        if (depth == 0) {
            val keep = HashSet<String>()
            fun need(s: String) { if (keep.add(s)) screens[s]?.let { walk(it, ::need) } }
            USED.forEach(::need)
            screens.keys.retainAll(keep)
        }
    }

    private fun walk(n: Node, need: (String) -> Unit) {
        for (c in n.children) { if (c.tag == "panel") c["name"]?.let(need); walk(c, need) }
    }

    private fun style(n: Node) {
        for (c in n.children) when (c.tag) {
            "title" -> {
                c["offset"]?.split(',')?.let { titleX = it[0].trim().toIntOrNull() ?: titleX; titleY = it.getOrNull(1)?.trim()?.toIntOrNull() ?: titleY }
                c["font"]?.let { titleFont = it }
            }
            "color" -> style[c["name"] ?: ""] = c["color"] ?: ""
            "borderset" -> if (c["name"] == "bsWindow") c.all("pixmap").forEach { border[it["pos"] ?: ""] = it["filename"] ?: "" }
        }
    }

    private fun parse(ins: InputStream): Node {
        val p = Xml.newPullParser()
        p.setInput(ins, null)
        val root = Node("#")
        val st = ArrayList<Node>().apply { add(root) }
        while (true) when (p.next()) {
            XmlPullParser.START_TAG -> {
                val n = Node(p.name)
                for (i in 0 until p.attributeCount) n.attrs[p.getAttributeName(i)] = p.getAttributeValue(i)
                st.last().children.add(n); st.add(n)
            }
            XmlPullParser.TEXT -> st.last().let { if (it.tag == "convert") it.text += p.text }
            XmlPullParser.END_TAG -> st.removeAt(st.size - 1)
            XmlPullParser.END_DOCUMENT -> break
        }
        return root.children.firstOrNull { it.tag == "skin" } ?: root
    }

    /** Enigma2 color name or #AARRGGBB with AA as transparency (00 opaque). */
    fun color(s: String?, def: Int): Int {
        if (s.isNullOrBlank()) return def
        colors[s]?.let { return it }
        if (s[0] != '#') return def
        val v = s.substring(1).toLongOrNull(16)?.toInt() ?: return def
        return ((v and 0xFFFFFF) or ((255 - (v ushr 24)) shl 24)).also { colors[s] = it }
    }

    fun styleColor(k: String, def: Int) = color(style[k], def)

    class Font(val face: Typeface, val size: Float)

    private val fonts = HashMap<String, Font>()

    fun font(spec: String?, def: String = "Regular;28"): Font = fonts.getOrPut(spec ?: def) { makeFont(spec ?: def) }

    private fun makeFont(spec: String): Font {
        val p = spec.split(';')
        var fam = p[0].trim()
        var size = p.getOrNull(1)?.trim()?.toFloatOrNull()
        aliases[fam]?.let { fam = it.first; if (size == null) size = it.second }
        return Font(face(fam), size ?: 28f)
    }

    private fun face(fam: String): Typeface = faces.getOrPut(fam) {
        val file = fontFiles[fam] ?: fontFiles["Regular"] ?: return@getOrPut Typeface.SANS_SERIF
        val base = file.substringAfterLast('/')
        val ins = store.open("fonts/$base") ?: store.open("$name/fonts/$base") ?: store.open("$name/$base")
            ?: return@getOrPut Typeface.SANS_SERIF
        store.typeface(ins, base)
    }

    fun borderBitmap(pos: String) = bitmap(border[pos])

    fun bitmap(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        synchronized(bitmaps) { if (bitmaps.containsKey(path)) return bitmaps[path] }
        val p = path.removePrefix("/usr/share/enigma2/").trimStart('/')
        val b = sequenceOf(p, "$name/$p", "$name/" + p.substringAfter('/')).firstNotNullOfOrNull { c ->
            store.open(c)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false }) }
        }
        synchronized(bitmaps) { bitmaps[path] = b }
        return b
    }

    /** Preload main window images off the main thread to avoid first-open stutter. */
    fun preload() {
        fun walk(n: Node) { n["pixmap"]?.let { bitmap(it) }; n["selectionPixmap"]?.let { bitmap(it) }; n["backgroundPixmap"]?.let { bitmap(it) }; n.children.forEach(::walk) }
        for (s in listOf("InfoBar", "ChannelSelection", "Menu", "EPGSelection")) screens[s]?.let(::walk)
        border.values.forEach { bitmap(it) }
    }

    val preview: Bitmap? get() = bitmap("$name/prev.png") ?: bitmap("$name/preview.png")

    companion object {
        val USED = listOf("InfoBar", "ChannelSelection", "EPGSelection", "EventView",
            "Menu", "Setup", "ChoiceBox", "NumberZap")
    }
}

/**
 * Skin fonts such as tiny.ttf compose similar Cyrillic glyphs (а, е, о, р, с…) from Latin ones
 * with the use-original-metrics flag but invalid width tables. Enigma2 FreeType respects the flag.
 * Android ignores it, causing bad spacing. Copy widths into the table.
 */
fun fixFont(b: ByteArray): ByteArray = try {
    val d = java.nio.ByteBuffer.wrap(b)
    fun u16(o: Int) = d.getShort(o).toInt() and 0xFFFF
    val t = HashMap<String, Int>()
    for (i in 0 until u16(4)) t[String(b, 12 + 16 * i, 4, Charsets.US_ASCII)] = d.getInt(20 + 16 * i)
    val glyf = t["glyf"]; val loca = t["loca"]; val hmtx = t["hmtx"]
    if (glyf != null && loca != null && hmtx != null) {
        val longLoca = u16(t["head"]!! + 50) == 1
        val nh = u16(t["hhea"]!! + 34); val n = u16(t["maxp"]!! + 4)
        fun at(g: Int) = if (longLoca) d.getInt(loca + 4 * g) else 2 * u16(loca + 2 * g)
        for (g in 0 until minOf(n, nh)) {
            val o = at(g)
            if (at(g + 1) == o || d.getShort(glyf + o) >= 0) continue      // Empty or simple glyph
            var q = glyf + o + 10
            while (true) {
                val fl = u16(q); val part = u16(q + 2)
                if (fl and 0x200 != 0) { d.putInt(hmtx + 4 * g, d.getInt(hmtx + 4 * minOf(part, nh - 1))); break }
                if (fl and 0x20 == 0) break
                q += 4 + (if (fl and 1 != 0) 4 else 2) + (if (fl and 8 != 0) 2 else if (fl and 0x40 != 0) 4 else if (fl and 0x80 != 0) 8 else 0)
            }
        }
    }
    b
} catch (e: Exception) { b }

/** Parse "center", "e-10", "c+5", "50%", "120". [size] is the element size. */
fun coord(s: String?, parent: Int, size: Int): Int {
    val t = s?.trim() ?: return 0
    t.toIntOrNull()?.let { return it }
    if (t == "center") return (parent - size) / 2
    if (t == "fill" || t == "*") return 0
    if (t.endsWith("%")) return ((t.dropLast(1).toFloatOrNull() ?: 0f) * parent / 100).toInt()
    val base = when (t[0]) { 'e' -> parent; 'c' -> parent / 2; else -> 0 }
    return base + (t.drop(1).removePrefix("+").toIntOrNull() ?: 0)
}

fun extent(s: String?, parent: Int): Int {
    val t = s?.trim() ?: return 0
    if (t == "fill" || t == "*") return parent
    return coord(t, parent, 0)
}
