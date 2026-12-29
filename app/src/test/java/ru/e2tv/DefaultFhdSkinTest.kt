package ru.e2tv

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.xpath.XPathConstants
import javax.xml.xpath.XPathFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.NodeList

/** Shared skin source used by the Android and webOS renderers. */
class DefaultFhdSkinTest {
    private val dir = File("src/main/assets/skins/Default-FHD")
    private val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(dir.resolve("skin.xml"))
    private val path = XPathFactory.newInstance().newXPath()

    private fun elements(query: String): List<Element> {
        val nodes = path.evaluate(query, xml, XPathConstants.NODESET) as NodeList
        return List(nodes.length) { nodes.item(it) as Element }
    }

    private fun checkWindow(name: String, position: String, size: String): String {
        val query = "/skin/screen[@name='$name']"
        val screen = elements(query).single()
        assertEquals(name, position, screen.getAttribute("position"))
        assertEquals(name, size, screen.getAttribute("size"))
        return query
    }

    @Test fun channelAndGuideKeepTheNativeGridAndScrollableDescriptions() {
        assertEquals("1920", path.evaluate("/skin/output/resolution/@xres", xml))
        assertEquals("1080", path.evaluate("/skin/output/resolution/@yres", xml))
        for (name in listOf("ChannelSelection", "EPGSelection")) {
            val screen = checkWindow(name, "center,110", "1800,930")
            val rows = elements("$screen/widget[@name='list']").single()
            val h = rows.getAttribute("size").substringAfter(',').toInt()
            val line = rows.getAttribute("serviceItemHeight").toInt()
            assertEquals(16, (h + line / 2) / line)
            if (name == "ChannelSelection") assertEquals("percent", rows.getAttribute("progressMode"))
            val title = elements("$screen/widget[convert[@type='EventName' and .='Name']]").single()
            assertEquals("1", title.getAttribute("twoLines"))
            val description = elements("$screen/widget[convert[@type='EventName' and .='ExtendedDescription']]").single()
            assertEquals(title.getAttribute("source"), description.getAttribute("source"))
            assertEquals("1300", description.getAttribute("position").substringBefore(','))
        }
    }

    @Test fun lowerPanelShowsBothProgrammesAndIptvStatus() {
        val bar = checkWindow("InfoBar", "0,825", "1920,225")
        for (source in listOf("session.Event_Now", "session.Event_Next")) {
            elements("$bar/widget[@source='$source']/convert[@type='EventName' and .='Name']").single()
            elements("$bar/widget[@source='$source']/convert[@type='EventTime' and .='Remaining']").single()
        }
        assertEquals("1", path.evaluate("$bar/@nativeStatus", xml))
        assertTrue(elements("$bar/widget[@name='e2_badges']").isEmpty())
        elements("$bar/widget[@source='e2.resolution']").single()
        elements("$bar/widget[@source='e2.archive']").single()
        elements("$bar/widget[convert[@type='StreamInfo' and .='Bitrate']]").single()
        elements("$bar/widget[@render='Picon']").single()
        elements("$bar/widget[@render='Progress']").single()
        assertEquals(4, elements("$bar/ePixmap[@keyLabel]").size)
    }

    @Test fun nativeIconsAreAnchoredRightAndNeverShowALock() {
        val query = "/skin/screen[@name='InfoBar']/*[@fitIcon='1']"
        val icons = elements(query).associateBy { it.getAttribute("pixmap").substringAfterLast('/') }
        fun position(asset: String) = icons.getValue(asset + ".png").getAttribute("position")
        for ((key, x) in listOf("dolby" to 1522, "format" to 1597, "hd" to 1757)) {
            assertEquals("$x,40", position("ico_${key}_off"))
            assertEquals("$x,40", position("ico_${key}_on"))
        }
        assertEquals("1832,40", position("hdr"))
        assertEquals("1752,40", position("uhd"))
        assertEquals("1677,40", position("ico_txt_off"))
        assertEquals("944,17", position("ico_mp_pause"))
        assertFalse(icons.keys.any { it.contains("crypt") || it.contains("lock") || it == "ico_txt_on.png" })
    }

    @Test fun menusKeepFullScreenPlaybackAndTheOriginalTranslucentBlue() {
        for (page in listOf("ChannelSelection","EPGSelection","Menu","Setup")) {
            assertTrue(elements("/skin/screen[@name='$page']/widget[@render='Pig']").isEmpty())
        }
        assertEquals("#200d1940", path.evaluate("/skin/windowstyle/color[@name='Background']/@color", xml))
        assertEquals(2, Options.ALL.getValue("logos").def)
    }

    @Test fun lowerPanelHasASolidBaseBelowTheAngledHeaderOnly() {
        val bar = "/skin/screen[@name='InfoBar']"
        assertEquals("transparent", path.evaluate("$bar/@backgroundColor", xml))
        val base = elements("$bar/eLabel[@backgroundColor='black']").single()
        assertEquals("0,39", base.getAttribute("position"))
        assertEquals("1920,186", base.getAttribute("size"))
        assertEquals("-1", base.getAttribute("zPosition"))
        assertEquals("#000000", path.evaluate("/skin/colors/color[@name='black']/@value", xml))
    }

    @Test fun eachKeyImageFollowsAnActionOnTheSameScreen() {
        val keys = elements("/skin/screen/ePixmap[@keyLabel]")
        assertTrue(keys.isNotEmpty())
        for (image in keys) {
            val key = image.getAttribute("keyLabel")
            val label = path.evaluate("widget[@name='$key']", image.parentNode, XPathConstants.NODESET) as NodeList
            assertEquals(key, 1, label.length)
            assertTrue(image.getAttribute("pixmap").endsWith("/" + key.removePrefix("key_") + ".png"))
        }
        elements("/skin/screen[@name='Menu']/widget[@name='menuHelp']").single()
        elements("/skin/screen[@name='Setup']/widget[@name='description']").single()
    }

    @Test fun archiveHintsUseOnlyAvailableKeysAndRespectTheOriginalHiddenItem() {
        val prefs = FakePrefs()
        val options = Options(prefs)
        val item = "Вернуться в эфир (STOP / 8)"
        for (colors in 0..1) for (digits in 0..1) {
            options.set("colors", colors)
            options.set("digits", digits)
            val label = options.menuLabel(item, "Default-FHD")
            assertEquals(if (digits == 0) "Прямой эфир" else item, label)
            assertEquals(if (digits == 0) "Меню → Прямой эфир" else "STOP / 8 — вернуться в эфир",
                options.archiveHint("Default-FHD"))
            assertEquals(item, options.menuLabel(item, "Crystal"))
            prefs.edit().putStringSet("hideMenu", mutableSetOf(item)).apply()
            val hidden = options.archiveHint("Default-FHD")
            if (digits == 0) assertEquals("", hidden) else assertTrue(hidden.contains("8"))
            prefs.edit().remove("hideMenu").apply()
        }
    }

    @Test fun allGraphicsAndFontsLoadFromBundledAssets() {
        val assets = elements("//*[@pixmap]").map { it.getAttribute("pixmap") } +
            elements("//pixmap").map { it.getAttribute("filename") }
        for (file in assets.distinct()) assertTrue(file, file.endsWith(".png") && dir.resolve(file).length() > 0)
        val font = elements("/skin/fonts/font[@name='Regular']").single().getAttribute("filename")
        assertTrue(font, requireNotNull(dir.parentFile).resolve("fonts/$font").length() > 0)
    }
}
