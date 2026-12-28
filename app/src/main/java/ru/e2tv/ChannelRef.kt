package ru.e2tv

import org.json.JSONArray

/** Portable identity independent of the playback URL and subscription tokens. */
internal object ChannelRef {
    const val PREFIX = "ref:"
    fun encode(c: Channel, source: String, variant: String = c.savedVariant, ordinal: Int = c.guideOrdinal) =
        PREFIX + JSONArray()
            .put(c.origin.ifEmpty { source }).put(c.name).put(c.group).put(variant).put(c.restricted)
            .apply { if (ordinal > 0) put(ordinal) }.toString()

    /** Only provider IDs or portable ordinals may leave the device. */
    fun portable(ref: String): String {
        val c = decode(ref) ?: return ref
        val path = pathId(c.variant) ?: return ref
        if (isProviderId(path)) return ref
        val id = c.variant.substringAfter(':', "")
        val variant = if (c.variant.startsWith("u@") && id.isEmpty()) "" else "${c.guideOrdinal}:$id"
        return PREFIX + JSONArray().put(c.origin).put(c.name).put(c.group).put(variant).put(c.restricted).toString()
    }

    // A provider can reorder two streams with the same EPG ID. Never persist URLs or query tokens.
    fun urlTag(c: Channel): String {
        val id = c.tvgId.orEmpty().takeUnless { "://" in it }.orEmpty()
        val path = c.url.substringBefore('?').substringBefore('#')
        val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
        val hash = java.math.BigInteger(1, bytes.copyOf(12)).toString(16)
        return "@$hash:$id"
    }

    fun pathId(tag: String): String? = tag.substringBefore(':').substringAfter('@', "").ifEmpty { null }

    private val numericId = Regex("[0-9]{1,32}")
    private val providerId = Regex("(?:xc|st)-[0-9]{1,32}")
    private val cachedXtream = Regex("/live/[^/]+/[^/]*/([0-9]{1,32})\\.ts$")
    fun isProviderId(value: String) = providerId.matches(value)

    // IDs are scoped by the source in the surrounding reference. Guide IDs are
    // unrelated to stream IDs and the login in the path can change independently.
    fun providerTag(c: Channel): String? {
        if (c.origin.isEmpty() || c.origin in Profiles.slots) return null
        if (c.origin == "stalker" && c.url.startsWith("portal:")) {
            return c.tvgId?.takeIf(numericId::matches)?.let { "@st-$it:" }
        }
        val id = c.streamId ?: if (c.origin == "xtream")
            cachedXtream.find(c.url.substringBefore('?'))?.groupValues?.get(1) else null
        return id?.takeIf(numericId::matches)?.let { "@xc-$it:" }
    }

    /** Old references migrate only while their original address is still identifiable. */
    fun matches(c: Channel, path: String): Boolean =
        pathId(c.tag) == path || (!isProviderId(path) && pathId(c.legacyTag) == path)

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
