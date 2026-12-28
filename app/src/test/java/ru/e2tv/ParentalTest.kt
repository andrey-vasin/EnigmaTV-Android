package ru.e2tv

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ParentalTest {
    private val base = FakePrefs()
    private fun fresh(): ProfilePrefs {
        Parental.initialize(base)
        return ProfilePrefs(base)
    }

    @Test fun cleanInstallAndExistingHiddenPolicy() {
        val p = fresh()
        val a = Parental(p)
        assertTrue(a.matches("1234"))
        assertArrayEquals(booleanArrayOf(true,true,false,false), a.values())
        val old = FakePrefs()
        old.edit().putInt("o_adult",2).putString("pin","024680").apply()
        Parental.initialize(old)
        val legacy = Parental(ProfilePrefs(old))
        assertEquals(6,legacy.digits)
        assertTrue(legacy.matches("024680"))
        assertEquals(2,legacy.mode)
        legacy.grant()
        legacy.save(booleanArrayOf(true,true,true,true))
        assertEquals(2,legacy.mode)
        assertFalse(legacy.granted)
        assertTrue(legacy.providers && legacy.settings)
    }

    @Test fun accessIsEphemeralAndExpiresAtOneHour() {
        val p = fresh()
        var t = 5000L
        val a = Parental(p) { t }
        a.grant()
        t += 3599999L
        assertTrue(a.granted)
        t++
        assertTrue(a.expired)
        assertFalse(a.granted)
        assertTrue(runCatching { a.save(booleanArrayOf(false,false,false,false)) }.isFailure)
        a.grant()
        assertFalse(Parental(ProfilePrefs(base,"m3u2")).granted)
        a.revoke()
        assertFalse(a.granted)
    }

    @Test fun locksAndExplicitExceptionsAreScopedToOrigin() {
        val p = fresh()
        val l = Library(p,Options(p))
        val one = ch("Shared").apply { origin = "m3u1" }
        val two = ch("Shared").apply { origin = "m3u2" }
        val automatic = ch("Late","18+")
        assertTrue(l.locked(automatic))
        assertTrue(runCatching { l.access.toggle(one,false) }.isFailure)
        l.access.grant()
        l.access.toggle(two,false)
        l.access.toggle(automatic,true)
        l.access.revoke()
        assertFalse(l.locked(one))
        assertTrue(l.locked(two))
        assertFalse(l.locked(automatic))
        val remote = ProfilePrefs(base,"m3u2")
        assertTrue(Library(remote,Options(remote)).locked(two))
        assertFalse(Library(p,Options(p)).locked(automatic))
        assertFalse("locks" in SettingsFile.export(p))
    }

    @Test fun switchingProtectionOffAndOnRequiresANewCode() {
        val a = Parental(fresh())
        a.grant()
        a.save(booleanArrayOf(false,true,false,false))
        assertFalse(a.enabled)
        assertFalse(a.granted)
        assertTrue(runCatching { a.save(booleanArrayOf(true,true,false,false)) }.isFailure)
        val proof = PinProof.create("0582")
        a.save(booleanArrayOf(true,false,true,true),proof)
        assertTrue(a.granted)
        assertTrue(a.matches("0582"))
        assertFalse(a.matches("1234"))
        assertTrue(a.settings && a.providers && !a.channels)
        assertFalse(base.contains("pin"))
        assertFalse("pinProof" in SettingsFile.export(ProfilePrefs(base)))
    }

    @Test fun clearingOneSlotRemovesOnlyItsReferencesAndKeepsUserPolicy() {
        val first = fresh()
        val second = ProfilePrefs(base,"m3u2")
        val one = ch("Station").apply { origin = first.id }
        val two = ch("Station").apply { origin = second.id }
        val lib = Library(second,Options(second))
        lib.toggleFav(one); lib.toggleFav(two)
        lib.add(one,"Both"); lib.add(two,"Both")
        for (p in listOf(first,second)) {
            p.edit().putString("playlist","local").putString("cat:News","Test")
                .putStringSet("locks",hashSetOf("A")).putStringSet("remind",hashSetOf("B"))
                .putString("lastChannel","channel").putLong("epgTime",123L).apply()
        }
        first.forgetPlaylist()
        for (k in listOf("playlist","locks","remind","lastChannel","cat:News","epgTime")) {
            assertFalse(first.contains(k))
            assertTrue(second.contains(k))
        }
        assertTrue(first.getBoolean("skipDefaultPlaylist",false))
        assertTrue(Parental(first).matches("1234"))
        assertEquals("m3u2",ChannelRef.decode(JSONArray(base.getString("favorites","[]")).getString(0))?.origin)
        assertEquals(1,JSONArray(base.getString("favorites","[]")).length())
        val both = JSONObject(second.getString("own","{}")).getJSONArray("Both")
        assertEquals(1,both.length())
        assertEquals("m3u2",ChannelRef.decode(both.getString(0))?.origin)
        assertTrue(runCatching { ProfilePrefs(base,"stalker").forgetPlaylist() }.isFailure)
    }

    @Test fun deletingNumberOneDoesNotClearSharedLegacySettingsOfAnotherProvider() {
        base.edit().putString("legacy","edem").putString("active","edem").putString("edemKey","example")
            .putString("lastChannel","keep").putString("cat:News","renamed").apply()
        val other = ProfilePrefs(base,"m3u1")
        other.edit().putString("playlist","file").putString("cat:News","new").apply()
        other.forgetPlaylist()
        assertEquals("example",base.getString("edemKey",null))
        assertEquals("keep",base.getString("lastChannel",null))
        assertEquals("renamed",base.getString("cat:News",null))
        assertFalse(other.contains("cat:News"))
    }
}
