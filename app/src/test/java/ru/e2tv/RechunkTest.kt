package ru.e2tv

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random

class RechunkTest {
    /** Порции MP2 (1152 отсчёта) → по 1024, приёмник иногда отказывается. */
    @Test fun `звук не теряется и время верное`() {
        val rnd = Random(5); val src = ByteArray(1152 * 4 * 40).also { rnd.nextBytes(it) }
        val got = java.io.ByteArrayOutputStream(); val times = ArrayList<Long>()
        val r = Rechunk(1024, 4, 48000)
        for (i in 0 until 40) {
            val b = ByteBuffer.wrap(src, i * 4608, 4608)
            while (!r.feed(b, 1_000_000L + i * 24_000L) { x, t -> if (rnd.nextInt(3) > 0) false else { assertEquals(4096, x.remaining()); val a = ByteArray(4096); x.get(a); got.write(a); times.add(t); true } }) {}
        }
        val out = got.toByteArray()
        assertEquals(1152 * 40 / 1024 * 4096, out.size)
        assertArrayEquals(src.copyOf(out.size), out)
        times.forEachIndexed { i, t -> assertEquals((1_000_000L + i * 1024L * 1_000_000 / 48000).toDouble(), t.toDouble(), 40.0) }
    }

    @Test fun `после перемотки старое не звучит`() {
        val r = Rechunk(4, 2, 48000); val got = ArrayList<Byte>(); val times = ArrayList<Long>()
        fun put(v: Int, n: Int, us: Long) = r.feed(ByteBuffer.wrap(ByteArray(n) { v.toByte() }), us) { x, t -> while (x.hasRemaining()) got.add(x.get()); times.add(t); true }
        put(1, 6, 0); r.clear(); put(2, 8, 5000)
        assertEquals(List(8) { 2.toByte() }, got); assertEquals(listOf(5000L), times)
    }
}
