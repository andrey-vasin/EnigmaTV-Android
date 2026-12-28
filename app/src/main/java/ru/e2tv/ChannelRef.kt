package ru.e2tv

import org.json.JSONArray

/** Portable identity independent of the playback URL and subscription tokens. */
internal object ChannelRef {
    const val PREFIX = "ref:"
    fun encode(c: Channel, source: String, variant: String = c.savedVariant, ordinal: Int = c.guideOrdinal) =
        PREFIX + JSONArray()
            .put(c.origin.ifEmpty { source }).put(c.name).put(c.group).put(variant).put(c.restricted)
            .apply { if (ordinal > 0) put(ordinal) }.toString()

    /** Export ordinal + guide ID only. Paths may contain subscriber credentials. */
    fun portable(ref: String): String {
        val c = decode(ref) ?: return ref
        if (pathId(c.variant) == null) return ref
        val id = c.variant.substringAfter(':', "")
        val variant = if (c.variant.startsWith("u@") && id.isEmpty()) "" else "${c.guideOrdinal}:$id"
        return PREFIX + JSONArray().put(c.origin).put(c.name).put(c.group).put(variant).put(c.restricted).toString()
    }

    // A provider can reorder two streams with the same EPG ID. Never persist URLs or query tokens.
    fun tag(c: Channel): String {
        val id = c.tvgId.orEmpty().takeUnless { "://" in it }.orEmpty()
        val path = c.url.substringBefore('?').substringBefore('#')
        val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
        val hash = java.math.BigInteger(1, bytes.copyOf(12)).toString(16)
        return "@$hash:$id"
    }

    fun pathId(tag: String): String? = tag.substringBefore(':').substringAfter('@', "").ifEmpty { null }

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
            require(data.length() in 5..6 && data.getString(0) in Profiles.ids)
            placeholder(data.getString(0), data.getString(1), data.getString(2)).apply {
                variant = data.getString(3)
                restricted = data.getBoolean(4)
                guideOrdinal = data.optInt(5, 0).also { require(it in 0..PlaylistIO.CHANNELS) }
            }
        }.getOrNull()
    }

    private fun placeholder(source: String, name: String, group: String) =
        Channel(0, name, "", group, null, null, null, 0, null, null, 0, emptyMap()).also { it.origin = source }
}
