package ru.e2tv

import org.junit.Assert.*
import org.junit.Test

class ParityRegressionTest {
    private val prefs = FakePrefs()
    private val options = Options(prefs)
    private val a = ch("Alpha", "News")
    private val b = ch("Bravo", "News")
    private val c = ch("Charlie", "News")
    private val d = ch("Delta", "News")
    private val all = listOf(a,b,c,d)
    private fun library(items: List<Channel> = all) =
        Library(prefs, options).apply { set(Playlist(items, emptyList())) }

    @Test fun liveRetriesNeverExhaustTheCurrentAddress() {
        val r = StreamRecovery()
        assertEquals(0, options["retry"])
        for (setting in 0..5) {
            r.repeats = setting
            r.tune(true)
            repeat(50) { assertNull(r.failure(emptyList())) }
            val backups = listOf("backup1", "backup2")
            r.tune(true)
            var current = "primary"
            val sequence = mutableListOf(current)
            repeat(50) {
                current = r.failure(backups) ?: current
                sequence.add(current)
            }
            val count = maxOf(1, setting) + 1
            assertEquals(List(count) { "primary" } + List(count) { "backup1" } +
                List(51 - count * 2) { "backup2" }, sequence)
        }
    }

    @Test fun recoveryResetsOnPictureAndChannelChangeAndSkipsArchives() {
        val r = StreamRecovery()
        val backups = listOf("backup")
        r.tune(true)
        assertNull(r.failure(backups))
        r.ready()
        assertNull(r.failure(backups))
        assertEquals("backup", r.failure(backups))
        r.tune(true)
        assertNull(r.failure(backups))
        assertEquals("backup", r.failure(backups))
        r.tune(false)
        repeat(50) { assertNull(r.failure(backups)) }
    }

    @Test fun backClosesInfoBeforeConfiguredAction() {
        assertEquals(Options.Back.HIDE_INFO, options.playbackBack(true))
        assertEquals(Options.Back.EXIT, options.playbackBack(false))
        for (i in 0..4) {
            options.set("back", i)
            assertEquals(Options.Back.HIDE_INFO, options.playbackBack(true))
            assertEquals(i, options.playbackBack(false).ordinal)
        }
    }

    @Test fun playbackKeysRespectExplicitChoices() {
        assertEquals(Action.REWIND, options.action("rw"))
        assertEquals(Action.FORWARD, options.action("ff"))
        options.set("rw", Action.RECORDS.ordinal)
        assertEquals(Action.RECORDS, Options(prefs).action("rw"))
        // Existing explicit assignments survive an upgrade. Unset keys follow the new defaults.
        options.set("left", Action.QUIETER.ordinal)
        assertEquals(Action.QUIETER, Options(prefs).action("left"))
        assertEquals(Action.INFO, Options(prefs).action("right"))
        options.set("right", Action.LOUDER.ordinal)
        assertEquals(Action.LOUDER, Options(prefs).action("right"))
    }

    @Test fun alphabetIsAViewAndRestoresAfterReopening() {
        val l = library()
        for (row in all) { l.add(row, Library.FAV); l.add(row, "Personal") }
        for (g in listOf(Library.ALL, "News", Library.FAV, "Personal")) {
            l.setGroup(g)
            assertFalse(l.alphabetical)
            assertTrue(l.move(d,1))
            val manual = listOf(d,a,b,c)
            assertEquals(manual, l.view())
            l.alphabet()
            assertEquals(all, l.view())
            val opened = library()
            assertEquals(all, opened.view())
            opened.alphabet()
            assertEquals(manual, opened.view())
            opened.alphabet()
            opened.shuffle(true)
            assertEquals(manual, opened.view())
            assertFalse(opened.alphabetical)
        }
    }

    @Test fun alphabetAndShuffleHaveIndependentUndo() {
        val l = library()
        l.setGroup("News")
        l.move(d,1)
        l.shuffle(false)
        val mixed = l.view()
        l.alphabet()
        assertEquals(all,l.view())
        l.alphabet()
        assertEquals(mixed,l.view())
        l.shuffle(true)
        assertEquals(listOf(d,a,b,c),l.view())
        l.alphabet()
        l.move(b,-1)
        assertEquals(listOf(b,a,c,d),l.view())
        assertFalse(l.alphabetical)
    }

    @Test fun missingChannelKeepsItsSlotDuringEdits() {
        for (g in listOf("News", Library.ALL)) {
            val l = library()
            l.setGroup(g)
            l.move(d,1)
            val short = library(listOf(b,c,d))
            assertEquals(listOf(d,b,c), short.view())
            short.move(c,-1)
            assertEquals(listOf(d,c,b), short.view())
            assertEquals(listOf(d,a,c,b), library().view())
        }
    }

    @Test fun providerDuplicatesAreIndependent() {
        val twin = ch("Alpha","News",url="https://video.invalid/second")
        val l = library(all + twin)
        l.setGroup("News")
        assertNotEquals(l.channelId(a), l.channelId(twin))
        l.tv.save("zoom/" + l.channelId(twin), listOf("4"))
        assertTrue(l.tv.get("zoom/" + l.channelId(a)).isEmpty())
        l.drop(twin)
        assertEquals(all, l.view())
    }
}
