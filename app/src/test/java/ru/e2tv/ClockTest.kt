package ru.e2tv

import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class ClockTest {
    private val prefs = FakePrefs()
    private val editor = ClockEditor(prefs)
    private fun right(n: Int = 1) = repeat(n) { editor.arrow(1, 0) }

    @Test fun saveOnlyOnDone() {
        assertFalse(editor.value.on)
        editor.open()
        editor.ok()
        right()
        editor.ok()
        editor.arrow(-1, 0)
        editor.ok()
        right()
        editor.ok()
        right()
        editor.ok()
        right()
        editor.ok()
        right(4)
        repeat(5) { editor.arrow(0, 1) }
        editor.ok()
        right()
        editor.ok()
        right()
        editor.ok()
        assertEquals(ClockSettings(), ClockSettings.load(prefs))
        right()
        editor.ok()
        assertFalse(editor.editing)
        assertEquals(ClockSettings(true, 1529, 142, 82, 94, 2), ClockEditor(prefs).value)
    }

    @Test fun cancelFieldAndWholeEditor() {
        editor.open()
        editor.ok()
        right()
        editor.ok()
        right(10)
        editor.back()
        assertEquals(ClockMode.MENU, editor.mode)
        assertEquals(ClockSettings(on = true), editor.value)
        editor.back()
        assertFalse(editor.editing)
        assertEquals(ClockSettings(), editor.value)
    }

    @Test fun clockFitsScreenAndNeverSnaps() {
        editor.open()
        right()
        editor.ok()
        editor.arrow(2000, 1400)
        assertEquals(1720, editor.position(200).x)
        assertEquals(1000, editor.value.y)
        editor.arrow(-859, -499)
        assertEquals(861, editor.position(200).x)
        assertEquals(501, editor.value.y)
        editor.arrow(-2000, -2000)
        assertEquals(0, editor.position(200).x)
        assertEquals(0, editor.value.y)
        editor.ok()
        right()
        editor.ok()
        right(70)
        assertEquals(180, editor.value.size)
        repeat(90) { editor.arrow(0, 1) }
        assertEquals(20, editor.value.size)
    }

    @Test fun colorsWrapWithinPalette() {
        val colors = ClockPalette.colors
        assertEquals(126, colors.distinct().size)
        assertEquals(0xffffffff.toInt(), colors.first())
        assertEquals(0xffa3a3a3.toInt(), colors[108])
        editor.open()
        right(3)
        editor.ok()
        editor.arrow(-1, 0)
        assertEquals(17, editor.value.color)
        editor.arrow(0, -1)
        assertEquals(125, editor.value.color)
        right()
        editor.arrow(0, 1)
        assertEquals(0, editor.value.color)
    }

    @Test fun constantSpeedIgnoresRepeatRateAndCapsDelayedFrames() {
        val m = ClockMotion(21, 1000)
        assertEquals(0, m.advance(1120))
        var moved = 1
        for (second in 1..5) {
            val end = 1000L + second * 1000L
            while (m.nextAt() <= end) moved += m.advance(m.nextAt())
            assertEquals(15 * second, moved)
        }
        assertEquals(2, m.advance(7500))
        assertEquals(0, m.advance(7500))
        assertTrue(m.nextAt() > 7500)
    }

    @Test fun zoneChangesOnlyDisplayAndKeepsArchiveRequests() {
        val zone = DisplayTime()
        val timestamp = 1800000000L // 15 Jan 2027, 08:00 UTC
        val channel = ch("A", days = 3, url = "http://h:8080/live/user/pass/42.ts", catchup = "xc")
        fun archive() = channel.archiveUrl(timestamp, timestamp + 3600, timestamp + 7200)
        val before = archive()
        val options = Options(prefs)
        assertEquals("Системный", options.text("timezone"))
        assertEquals(41, DisplayTime.choices.distinct().size)
        assertEquals("UTC−12:00", DisplayTime.choices[1])
        assertEquals("UTC+14:00", DisplayTime.choices.last())
        fun choose(label: String) {
            options.set("timezone", DisplayTime.choices.indexOf(label))
            zone.select(Options(prefs)["timezone"])
            assertEquals(before, archive())
            assertEquals(12, options["shift"])
        }
        choose("UTC−12:00")
        assertEquals("20:00", zone.hm(timestamp))
        assertTrue(zone.day(timestamp).endsWith("14.01"))
        choose("UTC+05:45")
        assertEquals("13:45", zone.hm(timestamp))
        assertTrue(zone.day(timestamp).endsWith("15.01"))
        choose("UTC+03:00")
        assertEquals("11:00", zone.hm(timestamp))
        assertEquals("11:00:00", zone.strftime("%T", timestamp))
        choose("UTC+05:00")
        assertEquals("13:00", zone.hm(timestamp))
    }

    @Test fun systemTracksAndroidChangesAndSummerTimeUnlessOverridden() {
        val old = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
            val time = DisplayTime()
            val winter = 1800000000L
            val summer = winter + 180 * 86400L
            assertEquals("09:00", time.hm(winter))
            assertEquals("10:00", time.hm(summer))
            time.select(DisplayTime.choices.indexOf("UTC+00:00"))
            TimeZone.setDefault(TimeZone.getTimeZone("GMT+07:00"))
            assertFalse(time.refreshSystemZone())
            assertEquals("08:00", time.hm(summer))
            time.select(0)
            assertEquals("15:00", time.hm(winter))
            TimeZone.setDefault(TimeZone.getTimeZone("GMT-04:00"))
            assertTrue(time.refreshSystemZone())
            assertEquals("04:00", time.hm(winter))
        } finally { TimeZone.setDefault(old) }
    }
}
