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
    private enum class State { TEXT, OPEN, DECLARATION, TAG, COMMENT, CDATA, INSTRUCTION, DOCTYPE }
    private var state = State.TEXT
    private var run = 0
    private var previous = 0
    private var before = 0
    private var quote = 0
    private var eventBytes = 0
    private var parsing = false

    // Limit read-ahead per XML token independently of the encoding and markup scanner.
    fun nextToken() {
        PlaylistIO.checkActive()
        parsing = true
        eventBytes = 0
    }

    private fun scan(b: Int) {
        if (++run > maxRun) throw Limit()
        if (b == 0) return // UTF-16 ASCII markup
        when (state) {
            State.TEXT -> if (b == '<'.code) { run = 0; state = State.OPEN }
            State.OPEN -> state = when (b) {
                '!'.code -> State.DECLARATION
                '?'.code -> State.INSTRUCTION
                else -> State.TAG
            }
            State.DECLARATION -> state = when (b) {
                '-'.code -> State.COMMENT
                '['.code -> State.CDATA
                'D'.code -> State.DOCTYPE
                else -> throw Limit()
            }
            State.TAG, State.DOCTYPE -> when {
                quote != 0 -> if (b == quote) quote = 0
                b == 34 || b == 39 -> quote = b
                b == '['.code && state == State.DOCTYPE -> throw Limit() // DTD internal subset
                b == '>'.code -> state = State.TEXT
            }
            State.COMMENT -> if (b == '>'.code && previous == '-'.code && before == previous) state = State.TEXT
            State.CDATA -> if (b == '>'.code && previous == ']'.code && before == previous) state = State.TEXT
            State.INSTRUCTION -> if (b == '>'.code && previous == '?'.code) state = State.TEXT
        }
        before = previous
        previous = b
    }

    private val one = ByteArray(1)

    override fun read(): Int = if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 255

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        PlaylistIO.checkActive()
        val n = source.read(buffer, offset, length)
        if (n <= 0) return n
        remaining -= n
        if (remaining < 0) throw Limit()
        eventBytes += n
        if (parsing && eventBytes > maxRun + 65536) throw Limit()
        for (i in offset until offset + n) scan(buffer[i].toInt() and 255)
        return n
    }

    override fun close() = source.close()
}
