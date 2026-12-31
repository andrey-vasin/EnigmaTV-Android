package ru.e2tv

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class ClassicSkinTest {
    @Test fun classicDefaultsFollowSkinWithoutChangingPreferences() {
        val prefs = FakePrefs()
        val opt = Options(prefs)
        fun select(s: String) = prefs.edit().putString("skin", s).apply()
        fun defaults() = listOf(opt["logos"], opt["colors"], opt["upcoming"])
        val previous = defaults()
        select(CLASSIC_SKIN)
        assertEquals(listOf(1, 1, 1), defaults())
        select("MX_Titanium_C")
        assertEquals(previous, defaults())
        opt.set("logos", 0)
        opt.set("colors", 0)
        opt.set("upcoming", 4)
        select(CLASSIC_SKIN)
        assertEquals(listOf(0, 0, 4), defaults())
        select("MX_Titanium_C")
        assertEquals(listOf(0, 0, 4), defaults())
    }

    @Test fun classicAloneUsesLargerDefaultAndKeepsScaleRange() {
        val expected = listOf(29, 25, 22, 20, 18, 17, 15)
        for (i in 7..13) {
            val userScale = i / 10f
            val g = ClassicLayout(classicScale(CLASSIC_SKIN, userScale), false, 0, 0)
            assertEquals(expected[i - 7], g.rows)
            if (i == 10) assertEquals(41.625f, g.font, .01f)
            for (skin in listOf("Crystal", "Premiere", "Mosaic", "Deck", "MX_Titanium_C"))
                assertEquals(userScale, classicScale(skin, userScale), 0f)
        }
    }

    @Test fun classicReferenceAtFullHdIsNowEightyPercent() {
        val g = ClassicLayout(classicScale(CLASSIC_SKIN, .8f), false, 0, 0)
        assertEquals(798, g.listX)
        assertEquals(15, g.previewX)
        assertEquals(25, g.rows)
        assertEquals(35, g.height)
        assertEquals(33.3f, g.font, .01f)
        assertEquals(0, g.page(24))
        assertEquals(25, g.page(25))
        assertEquals(2, g.pages(50))
        assertEquals(3, g.pages(51))
        assertEquals(1, g.upcomingRows(1, 350, 37, true))
        assertEquals(0, g.upcomingRows(5, 65, 37, true))
    }

    @Test fun everyScaleKeepsRowsInsideTheirColumn() {
        for (i in 7..13) for (left in listOf(false, true)) for (gap in 0..10) {
            for (requested in listOf(0, 7, 13, 22)) {
                val g = ClassicLayout(classicScale(CLASSIC_SKIN, i / 10f), left, requested, gap)
                if (requested > 0) assertEquals(requested, g.rows)
                assertTrue(g.top(g.rows - 1) + g.height <= 986)
                assertTrue(g.font > 0f && g.font <= g.height)
                assertEquals(gap, g.top(1) - g.top(0) - g.height)
                assertTrue(g.listX + 1107 <= g.previewX || g.previewX + 768 <= g.listX)
                for (i in 0..90) assertTrue(i - g.page(i) in 0 until g.rows)
            }
        }
    }

    @Test fun shortcutsMatchTheActiveScreenAndRemote() {
        val list = object : Scr("ChannelSelection") {}
        val guide = object : Scr("EPGSelection") {
            override fun text(n: String) = if (n == "key_red") "Sort" else null
        }
        val menu = object : Scr("Menu") {}
        fun key(s: Scr, code: Int, digits: Boolean = true) = WindowInput.shortcut(s, code, digits)
        assertEquals(KeyEvent.KEYCODE_INFO, key(list, KeyEvent.KEYCODE_2))
        assertEquals(KeyEvent.KEYCODE_2, key(list, KeyEvent.KEYCODE_2, false))
        assertEquals(KeyEvent.KEYCODE_PROG_BLUE, key(list, KeyEvent.KEYCODE_MEDIA_PLAY, false))
        assertEquals(KeyEvent.KEYCODE_PROG_RED, key(guide, KeyEvent.KEYCODE_0))
        assertEquals(KeyEvent.KEYCODE_PROG_BLUE, key(guide, KeyEvent.KEYCODE_1))
        assertEquals(KeyEvent.KEYCODE_PROG_YELLOW, key(guide, KeyEvent.KEYCODE_3))
        assertEquals(KeyEvent.KEYCODE_3, key(menu, KeyEvent.KEYCODE_3))
    }
}
