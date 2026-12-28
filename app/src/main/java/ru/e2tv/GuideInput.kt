package ru.e2tv

import java.io.IOException
import java.io.InputStream

/** Check bytes after inflation, before the XML parser can allocate a whole text token. */
internal class GuideInput(
    private val source: InputStream,
    private var remaining: Long = 512L * 1024 * 1024,
    private val maxRun: Int = 1024 * 1024
) : InputStream() {
    class Limit : IOException("XMLTV size limit")
    private var sinceOpen = 0
    private var sinceClose = 0
    private val one = ByteArray(1)

    override fun read(): Int = if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 255

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        PlaylistIO.checkActive()
        val n = source.read(buffer, offset, length)
        if (n <= 0) return n
        remaining -= n
        if (remaining < 0) throw Limit()
        for (i in offset until offset + n) {
            val b = buffer[i].toInt()
            sinceOpen = if (b == 60) 0 else sinceOpen + 1
            sinceClose = if (b == 62) 0 else sinceClose + 1
            if (sinceOpen > maxRun || sinceClose > maxRun) throw Limit()
        }
        return n
    }

    override fun close() = source.close()
}
