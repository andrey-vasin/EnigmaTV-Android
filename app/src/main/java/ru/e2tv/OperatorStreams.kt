package ru.e2tv

/** URL rules shared by Android and webOS. Preserve signed URL parameters byte for byte. */
internal object OperatorStreams {
    private fun path(url: String) = url.substringBefore('?').substringBefore('#').substringBefore('|')

    fun only4Live(url: String, mode: String): String {
        if (mode == "2" || !(url.startsWith("http://", true) || url.startsWith("https://", true))) return url
        val path = path(url)
        if (!path.endsWith("/index.m3u8") || path.lastIndexOf('/') <= path.indexOf("://") + 2) return url
        val file = if (mode == "1") "video.m3u8" else "mpegts"
        return path.removeSuffix("index.m3u8") + file + url.substring(path.length)
    }

    // Only4 and iTV number their modes differently. The actual live path identifies the stream.
    fun archive(url: String, start: Long, end: Long, now: Long): String {
        val path = path(url)
        val recent = start > now - 600
        val length = (if (end < start) now + 600 else end) - start
        val file = when (path.substringAfterLast('/')) {
            "mpegts" -> "timeshift_abs/$start"
            "video.m3u8" -> if (recent) "timeshift_abs_video-$start.m3u8" else "video-$start-$length.m3u8"
            else -> if (recent) "timeshift_abs-$start.m3u8" else "index-$start-$length.m3u8"
        }
        return path.substringBeforeLast('/') + "/" + file + url.substring(path.length)
    }
}
