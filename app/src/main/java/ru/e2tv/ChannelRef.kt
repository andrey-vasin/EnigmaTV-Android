package ru.e2tv

import org.json.JSONArray

/** Portable identity independent of the playback URL and subscription tokens. */
internal object ChannelRef {
    const val PREFIX = "ref:"
    fun encode(c: Channel, source: String) = PREFIX + JSONArray()
        .put(c.origin.ifEmpty { source }).put(c.name).put(c.group).put(c.savedVariant).put(c.restricted).toString()

    // A provider can reorder two streams with the same EPG ID. Never persist URLs or query tokens.
    fun tag(c: Channel): String {
        val id = c.tvgId.orEmpty().takeUnless { "://" in it }.orEmpty()
        val path = c.url.substringBefore('?').substringBefore('#')
        val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
        val hash = java.math.BigInteger(1, bytes.copyOf(12)).toString(16)
        return "@$hash:$id"
    }

    /** Parse only keys emitted by Channel.keyFor, including old ordinal variants. */
    fun parts(key: String): Pair<String,String> {
        if (key.startsWith("[")) try {
            val a = JSONArray(PlaylistIO.checked(key))
            if (a.length() == 3) {
                val c = placeholder("", a.getString(0), a.getString(1))
                if (c.keyFor(a.getString(2)) == key) return c.key to a.getString(2)
            }
        } catch (_: Exception) { /* Plain channel names may start with a bracket. */ }
        return key to ""
    }

    fun decode(value: String): Channel? {
        if (!value.startsWith(PREFIX)) {
            val fields = value.split('|', limit = 3)
            if (fields.size != 3 || fields[0] !in Profiles.ids) return null
            return placeholder(fields[0], fields[1], fields[2])
        }
        return runCatching {
            val data = JSONArray(PlaylistIO.checked(value.removePrefix(PREFIX)))
            require(data.length() == 5 && data.getString(0) in Profiles.ids)
            placeholder(data.getString(0), data.getString(1), data.getString(2)).apply {
                variant = data.getString(3)
                restricted = data.getBoolean(4)
            }
        }.getOrNull()
    }

    private fun placeholder(source: String, name: String, group: String) =
        Channel(0, name, "", group, null, null, null, 0, null, null, 0, emptyMap()).also { it.origin = source }
}
