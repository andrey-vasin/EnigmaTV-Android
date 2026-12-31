package ru.e2tv

import android.view.KeyEvent
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class SkinPresentationTest {
    @Test fun everyXmlListDeclaresItsOwnPlacementAndArchiveStyle() {
        val root = File("src/main/assets/skins")
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val files = root.listFiles()!!.filter { it.resolve("skin.xml").exists() }
        var count = 0
        for (skin in files) {
            if (Studio.find(skin.name) != null || skin.name == CLASSIC_SKIN) continue
            val nodes = parser.parse(skin.resolve("skin.xml")).getElementsByTagName("widget")
            val rows = (0 until nodes.length).map { nodes.item(it) }.filter {
                it.attributes.getNamedItem("name")?.nodeValue == "list" &&
                    it.parentNode.attributes.getNamedItem("name")?.nodeValue?.contains("channel", true) == true
            }
            assertEquals(skin.name, 1, rows.size)
            val attrs = rows.single().attributes
            val n = Node("widget")
            for (i in 0 until attrs.length) n.attrs[attrs.item(i).nodeName] = attrs.item(i).nodeValue
            assertTrue(skin.name, n["progressPosition"] in setOf("beforeName","afterName","end"))
            assertTrue(skin.name, n.int("archiveWidth", 0) in 2..10)
            assertNotNull(skin.name, n["archiveColor"])
            val style = ChannelRowStyle(n)
            assertEquals(skin.name, skin.name == "Default-FHD", style.percent)
            val width = n["size"]!!.substringBefore(',').trim().toInt()
            for (scale in 7..13) {
                val k = scale / 10f * Look.BASE
                val h = (45 * k).toInt()
                val room = (width - (100*k).toInt())/3
                assertTrue(skin.name, style.logoWidth(h,true,room) > style.logoWidth(h,false,room))
                val x = (100*k).toInt() + style.logoWidth(h,true,room)
                val w = style.barWidth(k, width-x)
                assertTrue(w > 0 && x + w < width)
                if (style.position == ChannelRowStyle.Position.AFTER_NAME) {
                    val mid = style.middle(0,width,x,w,12,k)
                    assertTrue(skin.name, mid > x && mid + w + 12 < width)
                }
            }
            count++
        }
        assertEquals(41,count)
    }

    @Test fun nativeIconsMatchCurrentDataOnly() {
        val art = SkinStatus(listOf("ico_hd_on","ico_fhd_on","ico_uhd_on","ico_format_on",
            "ico_hdr_on","ico_hdr10_on","ico_dolby_on","ico_crypt_on","ico_txt_on","ico_rec_on",
            "ico_hd_off").map { "skin/icons/$it.png" })
        fun icons(vararg flags: String) = art.active { it in flags }.map { it.substringAfterLast('/').removeSuffix(".png") }
        assertTrue(icons("IsMultichannel","IsStream").isEmpty())
        assertEquals(listOf("ico_hd_on","ico_format_on"),icons("IsHD","IsWidescreen"))
        assertEquals(listOf("ico_fhd_on"),icons("Is1080","IsHD"))
        assertEquals(listOf("ico_uhd_on","ico_hdr10_on","ico_dolby_on"),icons("Is4K","IsHDR10","IsDolby"))
        assertEquals(listOf("ico_hdr_on"),icons("IsHLG"))
        assertTrue(icons().isEmpty())
    }

    @Test fun aspectUsesPixelShapeNotSurfaceOrPreviewRectangle() {
        assertNull(StreamShape.wide(0,0,1f))
        assertNull(StreamShape.wide(1920,1080,Float.NaN))
        assertEquals(false, StreamShape.wide(720,576,16/15f))
        assertEquals(true, StreamShape.wide(720,576,64/45f))
        assertEquals(true, StreamShape.wide(1280,720,1f))
    }

    @Test fun fullVideoVeilUsesUserOpacity() {
        val look = Look()
        assertEquals(179,look.veil ushr 24)
        for (i in 0..10) {
            look.dark = i+3
            assertEquals(i*255/10,look.veil ushr 24)
        }
    }

    @Test fun shortcutsDoNotTakeOverMenusOrNumericMoveCommands() {
        val guide = object : Scr("EPGSelection") {
            override fun text(n: String) = when(n) { "key_red" -> "Sort"; "key_green" -> "Timer"; else -> null }
        }
        val list = object : Scr("ChannelSelection") {}
        for (digits in listOf(false,true)) {
            for (screen in listOf(object : Scr("ChoiceBox") {},object : Scr("Menu") {},object : Scr("Setup") {})) {
                for (key in listOf(KeyEvent.KEYCODE_2,KeyEvent.KEYCODE_MENU,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                    assertEquals(key,WindowInput.shortcut(screen,key,digits))
            }
            assertEquals(KeyEvent.KEYCODE_PROG_GREEN,WindowInput.shortcut(guide,KeyEvent.KEYCODE_MENU,digits))
            assertEquals(KeyEvent.KEYCODE_PROG_RED,WindowInput.shortcut(guide,KeyEvent.KEYCODE_MEDIA_STOP,digits))
            assertEquals(KeyEvent.KEYCODE_PROG_BLUE,WindowInput.shortcut(list,KeyEvent.KEYCODE_MEDIA_PLAY,digits))
            assertEquals(if (digits) KeyEvent.KEYCODE_INFO else KeyEvent.KEYCODE_2,
                WindowInput.shortcut(guide,KeyEvent.KEYCODE_2,digits))
        }
    }
}
