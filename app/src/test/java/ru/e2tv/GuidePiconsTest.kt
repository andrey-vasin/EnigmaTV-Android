package ru.e2tv

import org.junit.Assert.*
import org.junit.Test
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser

class GuidePiconsTest {
    private fun channel(tags: String = "", name: String = "Кино HD") = M3u.parse(
        "#EXTM3U url-tvg=\"https://guide.test/tv.xml.gz\"\n#EXTINF:-1 $tags,$name\nhttps://video.test/1"
    ).channels.single()

    private fun guide(body: String): GuideChannels {
        val index = GuideChannels()
        GuideInput("<tv>$body</tv>".byteInputStream()).use { input ->
            val parser = KXmlParser().apply { setInput(input, null) }
            val xml = GuideXml(parser, input)
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.depth == 2 && parser.name == "channel") {
                    val ch = xml.channel()
                    ch.names.forEach { index.add(ch.id, it, ch.icon) }
                }
            }
        }
        return index
    }

    @Test fun bareM3uFindsChannelLogoThroughLocalizedName() {
        val ch = channel()
        val index = guide("""
            <channel id="movie"><display-name>Movie</display-name>
              <display-name>КИНО</display-name><icon src="https://img.test/logo?a=1&amp;b=2"/></channel>
            <programme channel="movie"><icon src="https://img.test/poster"/></programme>
        """)
        index.bind(ch)
        assertEquals("movie", ch.epgId)
        assertEquals("https://img.test/logo?a=1&b=2", ch.piconUrl)
        assertNull(ch.logo)
    }

    @Test fun playlistLogoWinsEvenAfterGuideRebind() {
        val ch = channel("tvg-logo=\"https://img.test/list.png\"")
        guide("""<channel id="a"><icon src="http://img.test/epg"/><display-name>Кино</display-name></channel>""").bind(ch)
        assertEquals("https://img.test/list.png", ch.piconUrl)
        guide("").bind(ch)
        assertEquals("https://img.test/list.png", ch.piconUrl)
    }

    @Test fun matchOrderIsIdThenAliasThenChannelName() {
        val index = guide("""
            <channel id="a"><display-name>Кино</display-name><icon src="https://img.test/1"/></channel>
            <channel id="b"><icon src="http://img.test/2"/><display-name>Фильм</display-name></channel>
            <channel id="c"><icon src="https://img.test/3"/></channel>
        """)
        val byId = channel("tvg-id=\"c\" tvg-name=\"Фильм\"")
        val byAlias = channel("tvg-id=\"missing\" tvg-name=\"Фильм\"")
        index.bind(byId)
        index.bind(byAlias)
        assertEquals("https://img.test/3", byId.piconUrl)
        assertEquals("http://img.test/2", byAlias.piconUrl)
    }

    @Test fun newGuideChangesTheCacheKeyAndCanRemoveItsIcon() {
        val ch = channel("tvg-logo=\"  \"")
        fun bind(u: String) = guide("""<channel id="a"><display-name>Кино</display-name><icon src="$u"/></channel>""").bind(ch)
        bind("https://img.test/old")
        assertEquals("https://img.test/old", ch.piconUrl)
        bind("https://img.test/new")
        assertEquals("https://img.test/new", ch.piconUrl)
        bind("")
        assertNull(ch.piconUrl)
        assertEquals("a", ch.epgId)
        guide("").bind(ch)
        assertNull(ch.epgId)
    }

    @Test fun neverUseAPosterNestedImageOrFileAsChannelIcon() {
        val ch = channel()
        guide("""
            <channel id="a"><display-name>Кино</display-name><icon src="file:///tmp/other.png"/>
                <extra><icon src="https://img.test/nested"/></extra></channel>
            <programme channel="a"><icon src="https://img.test/poster"/></programme>
            <channel id="b"><display-name>Новости</display-name><icon src="https://img.test/other"/></channel>
        """).bind(ch)
        assertNull(ch.piconUrl)
    }

    @Test fun duplicateNamesPreserveFirstMatchAndIconOnlyNeedsToBeStoredOnce() {
        val index = GuideChannels().apply {
            add("a", "Movie", "https://img.test/first")
            add("a", "Кино", null)
            add("b", "Кино", "https://img.test/second")
        }
        val ch = channel()
        index.bind(ch)
        assertEquals("a", ch.epgId)
        assertEquals("https://img.test/first", ch.piconUrl)
    }
}
