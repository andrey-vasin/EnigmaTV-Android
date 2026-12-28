package ru.e2tv

import java.io.*
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** Bound both the bytes on disk and the objects retained on a low-memory TV. */
internal object PlaylistIO {
    class TooLarge : IOException()
    const val LIMIT = 32 * 1024 * 1024
    const val LINE = 64 * 1024
    const val CHANNELS = 50000

    fun checkActive() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
    }

    fun copy(input: InputStream, output: OutputStream, limit: Int = LIMIT) {
        val buf = ByteArray(16384)
        var remaining = limit
        while (true) {
            checkActive()
            val n = input.read(buf)
            if (n < 0) break
            if (n > remaining) throw TooLarge()
            remaining -= n
            output.write(buf, 0, n)
        }
        checkActive()
    }

    fun read(file: File, hours: Int = 0, transform: (String) -> String = { it }): Playlist {
        if (file.length() > LIMIT) throw TooLarge()
        fun parse(charset: Charset) = file.inputStream().use { input ->
            InputStreamReader(input, charset.newDecoder()).use { reader ->
                M3u.parseLines(lines(reader).map(transform), hours)
            }
        }
        return try { parse(Charsets.UTF_8) }
        catch (_: CharacterCodingException) { parse(Charset.forName("windows-1251")) }
    }

    // BufferedReader.readLine() can allocate a whole binary file before finding a newline.
    private fun lines(reader: Reader) = sequence {
        val buf = CharArray(8192)
        val line = StringBuilder()
        var left = LIMIT
        while (true) {
            checkActive()
            val n = reader.read(buf)
            if (n < 0) break
            left -= n
            if (left < 0) throw TooLarge()
            for (i in 0 until n) when (val c = buf[i]) {
                '\r', '\n' -> if (line.isNotEmpty()) { yield(line.toString()); line.setLength(0) }
                '\u0000' -> throw IOException("Binary")
                else -> {
                    if (line.length >= LINE) throw TooLarge()
                    line.append(c)
                }
            }
        }
        if (line.isNotEmpty()) yield(line.toString())
    }

    /** Reject deeply nested responses before handing them to the recursive Android JSON parser. */
    fun checked(text: String): String {
        var depth = 0
        var quote = ' '
        var escaped = false
        var canStartString = true
        for ((i, c) in text.withIndex()) {
            if (quote != ' ') {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == quote) quote = ' '
                continue
            }
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') continue
            when (c) {
                '"', '\'' -> {
                    // Android accepts bare words. A quote inside one cannot start a string.
                    require(canStartString)
                    quote = c
                }
                '[', '{' -> require(++depth <= 48)
                ']', '}' -> require(--depth >= 0)
                '#' -> throw IllegalArgumentException("JSON comment")
                '/' -> require(text.getOrNull(i+1) != '/' && text.getOrNull(i+1) != '*')
            }
            canStartString = c == '[' || c == '{' || c == ',' || c == ':'
        }
        require(depth == 0 && quote == ' ')
        return text
    }
}
