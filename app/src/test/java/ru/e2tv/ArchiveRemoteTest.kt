package ru.e2tv

import android.view.KeyEvent.*
import org.junit.Assert.*
import org.junit.Test

class ArchiveRemoteTest {
    private val prefs = FakePrefs()
    private val opt = Options(prefs)

    private fun dispatch(key: String, archive: Boolean): Any {
        val calls = mutableListOf<Any>()
        opt.dispatchPlayback(key, archive, { calls.add(it) }, { calls.add(it) })
        return calls.single()
    }

    @Test fun playbackArrowsAreIndependentOfEveryRemoteAndListLayout() {
        for (digits in 0..1) for (colors in 0..1) {
            opt.set("digits", digits)
            opt.set("colors", colors)
            for (lr in Options.ALL.getValue("listLR").values.indices)
                for (rw in Options.ALL.getValue("listRW").values.indices)
                    for (pn in Options.ALL.getValue("listPN").values.indices) {
                        opt.set("listLR", lr)
                        opt.set("listRW", rw)
                        opt.set("listPN", pn)
                        val mode = "digits=$digits colors=$colors LR=$lr RW=$rw PN=$pn"
                        assertEquals(mode, Action.MENU, dispatch("left", false))
                        assertEquals(mode, Action.INFO, dispatch("right", false))
                        assertEquals(mode, Action.NEXT, dispatch("up", false))
                        assertEquals(mode, Action.PREV, dispatch("down", false))
                        assertEquals(mode, -10L, dispatch("left", true))
                        assertEquals(mode, 10L, dispatch("right", true))
                        assertEquals(mode, 60L, dispatch("up", true))
                        assertEquals(mode, -60L, dispatch("down", true))
                    }
        }
        assertFalse(prefs.contains("o_left"))
        assertFalse(prefs.contains("o_right"))
    }

    @Test fun everyManualHorizontalAssignmentAppliesOnlyInLivePlayback() {
        for (action in Action.entries) {
            opt.set("left", action.ordinal)
            opt.set("right", action.ordinal)
            assertEquals(action, dispatch("left", false))
            assertEquals(action, dispatch("right", false))
            assertEquals(-10L, dispatch("left", true))
            assertEquals(10L, dispatch("right", true))
        }
    }

    @Test fun liveArrowAssignmentsDoNotInterceptArchiveSeeking() {
        opt.set("up", Action.PAUSE.ordinal)
        opt.set("down", Action.GUIDE.ordinal)
        opt.set("red", Action.NEXT.ordinal)
        opt.set("long", Action.PREV.ordinal)
        assertEquals(Action.PAUSE, dispatch("up", false))
        assertEquals(Action.GUIDE, dispatch("down", false))
        assertEquals(60L, dispatch("up", true))
        assertEquals(-60L, dispatch("down", true))
        assertEquals(60L, dispatch("red", true))
        assertEquals(0L, dispatch("long", true))
        assertEquals(Action.NEXT, dispatch("red", false))
    }

    @Test fun manualSeekStepsAndMediaKeys() {
        assertEquals(60L, opt.seekStep(KEYCODE_DPAD_UP))
        assertEquals(-60L, opt.seekStep(KEYCODE_DPAD_DOWN))
        assertEquals(-10L, opt.seekStep(KEYCODE_DPAD_LEFT))
        assertEquals(10L, opt.seekStep(KEYCODE_DPAD_RIGHT))
        assertEquals(Action.FORWARD, dispatch("ff", true))
        assertEquals(Action.REWIND, dispatch("rw", true))
        assertEquals(60L, opt.seekStep(KEYCODE_MEDIA_FAST_FORWARD))
        assertEquals(-60L, opt.seekStep(KEYCODE_MEDIA_REWIND))
        for ((key, seconds) in DIGIT_SEEK) assertEquals(seconds, opt.seekStep(key))
        for (key in listOf(KEYCODE_0, KEYCODE_2, KEYCODE_5, KEYCODE_8, KEYCODE_BACK, KEYCODE_DPAD_CENTER))
            assertNull(opt.seekStep(key))
    }

    @Test fun firstAndSubsequentPressesUseTheSameCustomSteps() {
        opt.set("stepUD", 5)
        opt.set("step", 3)
        opt.set("skip13", 0)
        assertEquals(120L, dispatch("up", true))
        assertEquals(-120L, dispatch("down", true))
        assertEquals(-30L, dispatch("left", true))
        assertEquals(30L, dispatch("right", true))
        assertEquals(-120L, opt.seekStep(KEYCODE_DPAD_DOWN))
        assertEquals(30L, opt.seekStep(KEYCODE_DPAD_RIGHT))
        assertEquals(-5L, opt.seekStep(KEYCODE_1))
    }

    @Test fun duneIsTheDefaultAndNeverOverridesAnExplicitChoice() {
        val skins = listOf(null, "MX_Titanium_C", "Crystal", "Premiere", "Mosaic", "Deck", CLASSIC_SKIN)
        for (skin in skins) {
            prefs.edit().putString("skin", skin).apply()
            assertEquals("dune-php", opt.text("listLR"))
        }
        assertFalse(prefs.contains("o_listLR"))
        for (mode in 0..3) {
            opt.set("listLR", mode)
            for (skin in skins) {
                prefs.edit().putString("skin", skin).apply()
                assertEquals(mode, Options(prefs)["listLR"])
            }
        }
    }
}
