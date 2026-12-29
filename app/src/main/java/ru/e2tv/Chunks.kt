@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package ru.e2tv

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Repack a byte stream into equal chunks with timestamps. */
class Rechunk(private val frames: Int, private val frameBytes: Int, private val rate: Int) {
    private val block = ByteBuffer.allocateDirect(frames * frameBytes).order(ByteOrder.nativeOrder())
    private var at = 0L
    private var full = false
    private var from: ByteBuffer? = null
    private var start = 0

    /**
     * Accept b starting at us. Send complete chunks to out and retry the same chunk if out returns false.
     * Return true when all of b was consumed. On false call again with the same b.
     */
    fun feed(b: ByteBuffer, us: Long, out: (ByteBuffer, Long) -> Boolean): Boolean {
        if (from !== b) { from = b; start = b.position() }
        while (true) {
            if (full) { if (!out(block, at)) return false; full = false; block.clear() }
            if (!b.hasRemaining()) { from = null; return true }
            if (block.position() == 0) at = us + (b.position() - start).toLong() / frameBytes * 1_000_000 / rate
            val n = minOf(block.remaining(), b.remaining())
            val end = b.limit()
            b.limit(b.position() + n); block.put(b); b.limit(end)
            if (!block.hasRemaining()) { block.flip(); full = true }
        }
    }

    fun clear() { block.clear(); full = false; from = null }
}

/**
 * Tunneled audio (Sber TV smooth motion). Amlogic chips expect AAC-sized blocks of 1024 samples. MP2 and AC3
 * use other sizes and sound distorted. Repack into 1024 samples in tunnel mode only.
 */
class Chunks(sink: AudioSink) : ForwardingAudioSink(sink) {
    private var tunnel = false
    private var re: Rechunk? = null

    override fun configure(f: Format, bufferSize: Int, channels: IntArray?) {
        re = if (f.sampleMimeType == MimeTypes.AUDIO_RAW && f.pcmEncoding == C.ENCODING_PCM_16BIT && f.channelCount > 0 && f.sampleRate > 0) Rechunk(1024, 2 * f.channelCount, f.sampleRate) else null
        super.configure(f, bufferSize, channels)
    }

    override fun handleBuffer(b: ByteBuffer, us: Long, units: Int): Boolean {
        val r = re
        return if (tunnel && r != null) r.feed(b, us) { x, t -> super.handleBuffer(x, t, 1) } else super.handleBuffer(b, us, units)
    }

    override fun enableTunnelingV21() { tunnel = true; super.enableTunnelingV21() }
    override fun disableTunneling() { tunnel = false; re?.clear(); super.disableTunneling() }
    override fun flush() { re?.clear(); super.flush() }
    override fun reset() { tunnel = false; re?.clear(); super.reset() }
}
