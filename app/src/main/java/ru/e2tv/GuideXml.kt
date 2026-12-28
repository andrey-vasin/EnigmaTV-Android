package ru.e2tv

import org.xmlpull.v1.XmlPullParser
import java.io.IOException

internal fun networkIcon(value: String): String? = value.trim().takeIf {
    it.startsWith("https://", true) || it.startsWith("http://", true)
}

/** Reuse the same match for programmes and logos. Each profile has its own guide. */
internal class GuideChannels {
    private val byId = HashMap<String, String?>()
    private val names = HashMap<String, String>()

    fun add(id: String, name: String, icon: String?) {
        byId.putIfAbsent(id, icon)
        if (name.isNotBlank()) names.putIfAbsent(Epg.norm(name), id)
    }

    fun match(ch: Channel): String? = ch.tvgId?.takeIf { it in byId }
        ?: ch.tvgName?.let { names[Epg.norm(it)] } ?: names[Epg.norm(ch.name)]

    fun bind(ch: Channel) {
        val id = match(ch)
        ch.epgId = id
        ch.guideIcon = id?.let { byId[it] }
    }
}

/** One streaming pass. A programme's <icon> is cover art, never a channel logo. */
internal class GuideXml(private val p: XmlPullParser, private val input: GuideInput) {
    class Station(val id: String, val names: List<String>, val icon: String?)

    fun next(): Int {
        input.nextToken()
        return p.nextToken()
    }

    fun field(limit: Int): String {
        val value = StringBuilder()
        while (true) when (next()) {
            XmlPullParser.END_TAG -> return value.toString()
            XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                val text = p.text.orEmpty()
                if (value.length < limit) value.append(text, 0, minOf(text.length, limit - value.length))
            }
            XmlPullParser.START_TAG, XmlPullParser.END_DOCUMENT -> throw IOException("XMLTV")
        }
    }

    /** A logo may precede or follow any number of localized display names. */
    fun channel(): Station {
        val id = p.getAttributeValue(null, "id").orEmpty()
        val depth = p.depth
        val names = ArrayList<String>()
        var icon: String? = null
        while (true) when (next()) {
            XmlPullParser.START_TAG -> if (p.depth == depth + 1) when (p.name) {
                "display-name" -> names.add(field(4096))
                "icon" -> if (icon == null) {
                    icon = p.getAttributeValue(null, "src")?.takeIf { it.length <= 8192 }?.let(::networkIcon)
                }
            }
            XmlPullParser.END_TAG -> if (p.depth == depth) {
                // An id-only station can still match a playlist's tvg-id.
                return Station(id, names.ifEmpty { listOf("") }, icon)
            }
            XmlPullParser.END_DOCUMENT -> throw IOException("XMLTV")
        }
    }
}
