package ru.e2tv

import kotlin.math.roundToLong
import org.junit.Assert.*
import org.junit.Test

class PlaybackRateTest {
    private val base = FakePrefs()
    private val prefs = ProfilePrefs(base, "m3u1")
    private val store = ChannelRates(prefs)
    private val screen = object : AutoFrameRate.Output {
        val modes = listOf(60f,50f,24f,23.976f,59.94f).mapIndexed { i, hz ->
            AutoFrameRate.Mode(i + 1, 1920, 1080, hz)
        }
        val requests = mutableListOf<Int>()
        override fun screen() = AutoFrameRate.Screen(modes.first(), modes, requests.lastOrNull() ?: 0)
        override fun request(id: Int) = requests.add(id)
    }
    private fun session(cache: ChannelRates = store) = PlaybackRate(AutoFrameRate(screen), cache)

    private fun frames(rate: Float, clock: Int = 90_000, probe: VideoCadence = VideoCadence(),
                       skip: Int = 0, seconds: Int = 3, start: Long = 0L): List<Float> {
        val found = mutableListOf<Float>()
        for (i in 0..(seconds*rate).toInt()) {
            if (skip > 0 && i % skip == 1) continue
            val ticks = (i.toDouble() * clock / rate).roundToLong()
            val fps = probe.frame(start + ticks * 1_000_000L / clock)
            if (fps > 0) found.add(fps)
        }
        return found
    }

    @Test fun tsAndMillisecondClocksDistinguishAllEightBroadcastRatesWithFrameLoss() {
        for (hz in listOf(24000f/1001,24f,25f,30000f/1001,30f,50f,60000f/1001,60f)) {
            for (clock in listOf(90_000,1000)) for (skip in listOf(0,7)) {
                assertEquals("$hz at $clock, drop every $skip", listOf(hz),
                    frames(hz, clock, skip = skip, seconds = 6, start = 10_000_000_000L))
            }
        }
    }

    @Test fun jumpingTimestampsMixedCadenceAndRepeatedObservations() {
        val probe = VideoCadence()
        repeat(30) { assertEquals(0f, probe.frame(it * 40_000L)) }
        assertEquals(listOf(60f), frames(60f, probe = probe, start = 200_000_000L))
        assertTrue(frames(60f, probe = probe).isEmpty())
        assertEquals(listOf(25f), frames(25f, probe = probe))
        var time = 0L
        repeat(500) {
            time += if (it % 2 == 0) 33_333 else 40_000
            assertEquals(0f, probe.frame(time))
        }
    }

    @Test fun actualUnknownTsUsesRenderedPtsBeforeFallbackAndNeverSavesHz() {
        for (fps in listOf(60f,24f,25f)) {
            val app = session()
            val key = "live-$fps"
            val format = Any()
            screen.requests.clear()
            val a = app.ready(format, -1f, key, 50)
            assertTrue(a.needsSamples)
            assertTrue(screen.requests.isEmpty())
            for (sample in frames(fps)) app.measured(a,sample)
            assertSame(a, app.ready(format, -1f, key, 50))
            app.timeout(a)
            assertEquals(listOf(when(fps) { 60f -> 1; 24f -> 3; else -> 2 }), screen.requests)
            assertEquals(fps, store[store.key(key)])
        }
    }

    @Test fun restartUsesMemoryImmediatelyAndNewStableRateReplacesIt() {
        val first = session()
        val channel = "sports"
        val a = first.ready(Any(),-1f,channel,50)
        first.measured(a, 25f)
        first.reset(true)
        val second = session(ChannelRates(ProfilePrefs(base,"m3u1")))
        val b = second.ready(Any(),-1f,channel,60)
        assertEquals(listOf(2,0,2), screen.requests)
        second.timeout(b)
        second.measured(b,25f)
        assertEquals(listOf(2,0,2), screen.requests)
        second.measured(b,60f)
        assertEquals(listOf(2,0,2,1), screen.requests)
        assertEquals(60f, store[store.key(channel)])
    }

    @Test fun timeoutOnlyUsesConfiguredFallbackAndCanRecoverLater() {
        val app = session()
        val a = app.ready(Any(),-1f,"first",50)
        app.timeout(a)
        assertEquals(listOf(2), screen.requests)
        assertNull(store[store.key("first")])
        app.measured(a,24f)
        assertEquals(listOf(2,3), screen.requests)
        val b = app.ready(Any(),Float.NaN,"other",0)
        app.timeout(b)
        assertEquals(listOf(2,3,0), screen.requests)
        assertNull(store[store.key("other")])
    }

    @Test fun oldFramesAndTimersDoNotReachNewChannelAfterZapSeekOrStop() {
        val app = session()
        val format = Any()
        val a = app.ready(format,-1f,"a",50)
        app.reset(false)
        val b = app.ready(format,-1f,"b",50)
        app.reset(false)
        val afterSeek = app.ready(format,-1f,"a",50)
        for (stale in listOf(a,b)) {
            app.measured(stale,24f)
            app.timeout(stale)
        }
        assertTrue(screen.requests.isEmpty())
        app.measured(afterSeek,60f)
        app.reset(true)
        app.measured(afterSeek,25f)
        app.timeout(afterSeek)
        assertEquals(listOf(1,0),screen.requests)
        assertEquals(60f,store[store.key("a")])
        assertNull(store[store.key("b")])
    }

    @Test fun declaredMetadataIsImmediateAndReplacesUnknownVariant() {
        val app = session()
        val old = app.ready(Any(),-1f,"film",50)
        val current = app.ready(Any(),24.02f,"film",50)
        assertFalse(current.needsSamples)
        app.timeout(old)
        app.measured(old,25f)
        app.measured(current,60f)
        val next = app.ready(Any(),-1f,"film",50)
        assertTrue(next.needsSamples)
        app.timeout(next)
        assertEquals(listOf(3),screen.requests)
        assertEquals(24f,store[store.key("film")])
    }

    @Test fun archiveAndBackupDoNotBorrowOrOverwriteLiveRates() {
        val app = session()
        app.ready(Any(),50f,"channel",50)
        app.reset(false)
        val archive = app.ready(Any(),-1f,null,50)
        assertEquals(0f,archive.fps)
        app.measured(archive,24f)
        app.ready(Any(),60f,null,50)
        app.ready(Any(),-1f,"channel",50)
        assertEquals(listOf(2,3,1,2),screen.requests)
        assertEquals(50f,store[store.key("channel")])
    }

    @Test fun separatePlaylistsForgetOnlyDeletedChannelRates() {
        val other = ChannelRates(ProfilePrefs(base,"m3u2"))
        val key = store.key("private-channel")
        store.remember(key,25f)
        assertNull(other[key])
        other.remember(key,60f)
        assertEquals(25f,store[key])
        assertFalse(base.all.toString().contains("private-channel"))
        prefs.forgetPlaylist()
        assertNull(store[key])
        assertEquals(60f,other[key])
    }
}
