package ru.e2tv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import ru.e2tv.AutoFrameRate.Mode
import ru.e2tv.AutoFrameRate.Screen

class AutoFrameRateTest {
    private val current = Mode(1, 3840, 2160, 60f)
    private fun modes(vararg hz: Float) = hz.mapIndexed { i, rate -> current.copy(id = i + 2, hz = rate) }
    private fun screen(vararg hz: Float) = Screen(current, listOf(current) + modes(*hz), 0)
    private val tv = screen(50f, 24f, 23.976f, 59.94f)

    @Test fun liveAndMovieCadences() {
        for ((fps, hz) in listOf(25f to 50f, 50f to 50f, 30f to 60f, 60f to 60f, 24f to 24f,
            23.976f to 23.976f, 29.97f to 59.94f, 59.94f to 59.94f))
            assertEquals("fps=$fps", hz, AutoFrameRate.select(tv, fps, 0)?.hz)
    }

    @Test fun doesNotRoundFractionalRatesToIntegers() {
        for (fps in listOf(24000f / 1001, 30000f / 1001, 60000f / 1001))
            assertNull(AutoFrameRate.select(screen(24f, 30f, 120f), fps, 0))
        assertEquals(119.88f, AutoFrameRate.select(screen(119.88f), 24000f / 1001, 0)?.hz)
        assertNull(AutoFrameRate.select(screen(23.976f), 24f, 0))
    }

    @Test fun usesLastEligibleModeInDeviceOrderLikeFoss() {
        assertEquals(100f, AutoFrameRate.select(screen(50f, 100f), 25f, 0)?.hz)
        assertEquals(50f, AutoFrameRate.select(screen(100f, 50f), 25f, 0)?.hz)
        assertEquals(120f, AutoFrameRate.select(screen(120f), 24f, 0)?.hz)
    }

    @Test fun neverChangesResolutionEvenForFallback() {
        val wrong = listOf(current.copy(id = 3, width = 1920, hz = 50f), current.copy(id = 4, height = 1080, hz = 50f))
        val s = screen().copy(modes = listOf(current) + wrong)
        assertNull(AutoFrameRate.select(s, 25f, 50))
        assertEquals(current, AutoFrameRate.select(s, 25f, 60))
    }

    @Test fun unknownAndUnsupportedRatesUseOnlyConfiguredFallback() {
        for (fps in listOf(-1f, 0f, Float.NaN, Float.POSITIVE_INFINITY, .1f, 27f, 144f)) {
            assertEquals(50f, AutoFrameRate.select(tv, fps, 50)?.hz)
            assertEquals(60f, AutoFrameRate.select(tv, fps, 60)?.hz)
            assertNull(AutoFrameRate.select(tv, fps, 0))
        }
        assertNull(AutoFrameRate.select(screen(), 25f, 50))
        assertNull(AutoFrameRate.select(tv.copy(modes = emptyList()), 25f, 50))
    }

    private inner class Panel(var state: Screen? = tv) : AutoFrameRate.Output {
        val requests = mutableListOf<Int>()
        var refused = false
        override fun screen() = state
        override fun request(id: Int): Boolean {
            requests.add(id)
            if (refused) return false
            state = state?.copy(preference = id)
            return true
        }
    }

    @Test fun repeatedChannelsBufferingAndArchiveDoNotReapplyPendingMode() {
        val panel = Panel()
        val afr = AutoFrameRate(panel)
        afr.match(30f, 50)
        assertTrue(panel.requests.isEmpty())
        repeat(5) { afr.match(25f, 50) }
        panel.state = panel.state!!.copy(current = tv.modes[1])
        afr.match(50f, 50)
        assertEquals(listOf(2), panel.requests)
        afr.match(30f, 50)
        afr.clear()
        afr.clear()
        assertEquals(listOf(2, 1, 0), panel.requests)
    }

    @Test fun quickZapBackCancelsPendingChangeAndRestoresOriginalPreference() {
        val panel = Panel(tv.copy(preference = 1))
        val afr = AutoFrameRate(panel)
        afr.match(25f, 50)
        afr.match(30f, 50)
        afr.match(24f, 50)
        afr.clear()
        assertEquals(listOf(2, 1, 3, 1), panel.requests)
    }

    @Test fun noSuitableModeReleasesPreviousChannelRequest() {
        val panel = Panel()
        val afr = AutoFrameRate(panel)
        afr.match(25f, 50)
        afr.match(-1f, 0)
        afr.match(-1f, 0)
        assertEquals(listOf(2, 0), panel.requests)
    }

    @Test fun missingOrRejectingScreenNeverPoisonsNextChannel() {
        val panel = Panel(null)
        val afr = AutoFrameRate(panel)
        afr.match(25f, 50)
        assertTrue(panel.requests.isEmpty())
        panel.state = tv
        panel.refused = true
        afr.match(25f, 50)
        afr.clear()
        panel.refused = false
        afr.match(25f, 50)
        panel.refused = true
        afr.clear()
        panel.refused = false
        afr.clear()
        assertEquals(listOf(2, 2, 0, 0), panel.requests)
    }

    @Test fun playbackMenuLabelsHintsAndValuesAreLocalized() {
        val options = Options.PLAY.filter { it.key in setOf("afr", "afrRate", "smooth") }
        assertEquals(listOf("afr", "afrRate", "smooth"), options.map { it.key })
        val ui = java.io.File("src/main/assets/ui")
        for (code in JSONObject(ui.resolve("languages.json").readText()).keys()) {
            if (code == "_rus") continue
            val translations = JSONObject(ui.resolve("$code.json").readText())
            for (o in options) for (key in o.values + o.title + o.hint)
                assertTrue("$code missing $key", translations.optString(key).isNotBlank())
        }
    }

    @Test fun legacyFileCannotLeaveBothModesEnabled() {
        val p = FakePrefs()
        val o = Options(p)
        val f = java.io.File.createTempFile("motion", ".json")
        try {
            o.set("smooth", 1)
            f.writeText("""{"options":{"afr":1}}""")
            Library.importFile(p, f)
            assertFalse(o.on("smooth"))
            assertTrue(o.on("afr"))
            f.writeText("""{"options":{"smooth":1,"afr":1}}""")
            Library.importFile(p, f)
            assertTrue(o.on("smooth"))
            assertFalse(o.on("afr"))
            assertEquals(0, p.getInt("o_afr",-1))
        } finally { f.delete() }
    }

    @Test fun defaultsAndExistingSberPreferenceSurviveUpgrade() {
        val p = FakePrefs()
        val o = Options(p)
        assertFalse(o.on("afr"))
        assertFalse(o.on("smooth"))
        assertEquals(50, o.num("afrRate"))
        p.edit().putInt("o_smooth", 1).apply()
        assertTrue(Options(p).on("smooth"))
        assertFalse(Options(p).on("afr"))
        assertEquals("Плавное движение (СберТВ)", Options.ALL.getValue("smooth").title)
    }

    @Test fun enablingOneModeDisablesTheOtherInPersistentStorage() {
        val p = FakePrefs()
        val o = Options(p)
        o.set("smooth", 1)
        o.set("afr", 1)
        o.set("afrRate", 2)
        assertFalse(Options(p).on("smooth"))
        assertTrue(Options(p).on("afr"))
        assertEquals(60, Options(p).num("afrRate"))
        o.set("smooth", 1)
        assertTrue(Options(p).on("smooth"))
        assertFalse(Options(p).on("afr"))
        o.set("smooth", 0)
        assertFalse(Options(p).on("afr"))
        assertEquals(60, Options(p).num("afrRate"))
    }

    @Test fun settingsTransferIncludingLegacyAndConflictingInput() {
        val p = ProfilePrefs(FakePrefs(), "m3u1")
        val o = Options(p)
        o.set("afr", 1)
        o.set("afrRate", 0)
        val saved = SettingsFile.export(p)
        o.set("smooth", 1)
        o.set("afrRate", 2)
        SettingsFile.prepare(p, saved).apply()
        assertTrue(o.on("afr"))
        assertFalse(o.on("smooth"))
        assertNull(o.num("afrRate"))
        val doc = JSONObject(saved)
        val values = doc.getJSONObject("options")
        values.put("smooth", 1)
        SettingsFile.prepare(p, doc.toString()).apply()
        assertTrue(o.on("smooth"))
        assertFalse(o.on("afr"))
        values.remove("afr")
        values.remove("afrRate")
        o.set("afr", 1)
        SettingsFile.prepare(p, doc.toString()).apply()
        assertFalse(o.on("afr"))
        assertTrue(o.on("smooth"))
    }
}
