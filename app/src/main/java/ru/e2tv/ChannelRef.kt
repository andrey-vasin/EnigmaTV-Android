package ru.e2tv

import org.json.JSONArray

/** Portable identity independent of the playback URL and subscription tokens. */
internal object ChannelRef {
    const val PREFIX = "ref:"
    fun encode(c: Channel, source: String) = PREFIX + JSONArray()
        .put(c.origin.ifEmpty { source }).put(c.name).put(c.group).put(c.variant).put(c.restricted).toString()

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
