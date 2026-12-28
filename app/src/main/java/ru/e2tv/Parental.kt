package ru.e2tv

import android.content.SharedPreferences
import android.os.Build
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** One grant per foreground source. Deadlines are monotonic, never saved to disk. */
class Parental(private val prefs: SharedPreferences, private val time: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    private val base = (prefs as? ProfilePrefs)?.base ?: prefs
    private val source = (prefs as? ProfilePrefs)?.id ?: "m3u1"
    private val locks = mutableMapOf<String, Pair<Set<String>,Set<String>>>()
    private var deadline = 0L
    val enabled get() = base.getBoolean("parentEnabled", mode != 0)
    val mode get() = base.getInt("o_adult", 0)
    val protectChannels get() = base.getBoolean("protectChannels", true)
    val channels get() = enabled && protectChannels
    val settings get() = enabled && base.getBoolean("protectSettings", false)
    val providers get() = enabled && base.getBoolean("protectProviders", false)
    val granted get() = deadline != 0L && time() < deadline
    val expired get() = deadline != 0L && !granted
    fun revoke() { deadline = 0L }
    internal fun grant() { deadline = time() + 3600000L }

    private fun overrides(c: Channel): Pair<Set<String>,Set<String>> {
        val id = c.origin.ifEmpty { source }
        return locks.getOrPut(id) {
            val p = ProfilePrefs(base, id)
            p.getStringSet("locks", null).orEmpty() to p.getStringSet("unlocks", null).orEmpty()
        }
    }

    // A favorite and the local catalog may have been saved at different times,
    // when the same stream was a unique row or one of several variants.
    private val Channel.lockKey get() = keyFor(savedVariant.removePrefix("u"))

    fun isProtected(c: Channel, adult: Boolean): Boolean {
        if (!channels) return false
        val (on, off) = overrides(c)
        if (on.isEmpty() && off.isEmpty()) return adult
        val family = c.keyFor("")
        if (family in on) return true
        val key = c.lockKey
        return key in on || (adult && key !in off)
    }

    /** Bind positive locks and explicit exceptions to the same keys used by foreign favorites. */
    internal fun rebind(resolve: (String, Boolean) -> List<Channel>) {
        val p = ProfilePrefs(base, source)
        val old = p.getStringSet("locks", null).orEmpty()
        val off = p.getStringSet("unlocks", null).orEmpty()
        // Keep the original lock separate from temporary protection for an
        // unidentified replacement. Removing the latter must not erase the former.
        val absent = p.getStringSet("absentLocks", null).orEmpty()
        val temporary = absent.mapTo(mutableSetOf()) { ChannelRef.parts(it).first }
        val missing = linkedSetOf<String>()
        val updated = linkedSetOf<String>()
        for (key in (old - temporary) + absent) {
            val matches = resolve(key, false)
            val (family, tag) = ChannelRef.parts(key)
            val path = ChannelRef.pathId(tag)
            when {
                path != null && !ChannelRef.isProviderId(path) && matches.none { ChannelRef.matches(it, path) } -> {
                    missing.add(key)
                    if (key !in absent || family in old) updated.add(family)
                }
                matches.isEmpty() || (key == family && matches.size == 1) -> updated.add(key)
                else -> matches.mapTo(updated) { it.lockKey }
            }
        }
        val allowed = off.mapNotNullTo(linkedSetOf()) { key ->
            resolve(key, true).singleOrNull()?.lockKey?.takeUnless { it in updated }
        }
        if (updated != old || allowed != off || missing != absent)
            p.edit().putStringSet("locks", updated).putStringSet("unlocks", allowed)
                .putStringSet("absentLocks", missing).apply()
        locks[source] = updated to allowed
    }

    fun toggle(c: Channel, adult: Boolean) {
        check(granted && channels)
        val id = c.origin.ifEmpty { source }
        val value = !isProtected(c, adult)
        val (on, off) = overrides(c)
        val key = c.lockKey
        val family = c.keyFor("")
        val add = if (value) on + key else on - key - family
        val remove = if (!value && adult) off + key else off - key - family
        ProfilePrefs(base,id).edit().putStringSet("locks",add).putStringSet("unlocks",remove).apply()
        locks[id] = add to remove
    }

    fun values() = booleanArrayOf(enabled, protectChannels, base.getBoolean("protectSettings", false),
        base.getBoolean("protectProviders", false))

    internal fun save(values: BooleanArray, proof: String? = null) {
        val enabling = values[0] && !enabled
        check(!enabled || granted)
        check(!enabling || proof != null)
        val keepHidden = mode == 2 && values[0] && values[1]
        val edit = base.edit().putBoolean("parentEnabled",values[0]).putBoolean("protectChannels",values[1])
            .putBoolean("protectSettings",values[2]).putBoolean("protectProviders",values[3])
            .putInt("o_adult", when { keepHidden -> 2; values[0] && values[1] -> 1; else -> 0 })
        if (!values[0]) edit.remove("pin").remove("pinProof")
        if (enabling) edit.putString("pinProof",proof).remove("pin")
        edit.apply()
        revoke()
        if (enabling) grant()
    }

    // Before the first successful login, older installations can still have a longer PIN.
    private val legacyPin get() = base.getString("pin", if (base.getBoolean("fossDefaults",false)) "1234" else "0000")!!
    val digits get() = base.getString("pinProof", null)?.substringBefore(':')?.toIntOrNull() ?: legacyPin.length
    fun matches(input: String): Boolean {
        val saved = base.getString("pinProof",null) ?: return legacyPin == input
        return PinProof.verify(input,saved)
    }
    fun needsMigration() = base.contains("pin") && !base.contains("pinProof")
    fun migrate(proof: String) {
        if (needsMigration()) base.edit().remove("pin").putString("pinProof",proof).apply()
    }

    companion object {
        /** Run before ProfilePrefs initializes the legacy source marker. */
        fun initialize(base: SharedPreferences) {
            if (base.all.isEmpty()) base.edit().putBoolean("fossDefaults",true).putInt("o_adult",1).apply()
        }
    }
}

/** Derive custom PIN verifiers off the UI thread. The API 24 fallback remains readable after OS upgrades. */
internal object PinProof {
    private fun derive(input: String, salt: String, algorithm: String): String {
        val spec = PBEKeySpec(input.toCharArray(), salt.toByteArray(), 600000, 256)
        return try {
            SecretKeyFactory.getInstance(algorithm).generateSecret(spec).encoded.joinToString("") { "%02x".format(it) }
        } finally { spec.clearPassword() }
    }
    fun create(input: String): String {
        val algorithm = if (Build.VERSION.SDK_INT >= 26) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        return "${input.length}:$algorithm:$salt:${derive(input,salt,algorithm)}"
    }
    fun verify(input: String, saved: String): Boolean {
        val fields = saved.split(':')
        if (fields.size != 4 || fields[1] !in listOf("PBKDF2WithHmacSHA256","PBKDF2WithHmacSHA1")) return false
        return MessageDigest.isEqual(fields[3].toByteArray(), derive(input,fields[2],fields[1]).toByteArray())
    }
}
