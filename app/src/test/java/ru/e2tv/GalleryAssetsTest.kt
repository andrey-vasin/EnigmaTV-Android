package ru.e2tv

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

/** Approved list + divider + panel for channel 05, or the original Dreambox preview.
 * Update only after reviewing a new capture.
 * The generator must never update this baseline, even if a different skin looks similar. */
class GalleryAssetsTest {
    private val approved = mapOf(
        "Default-FHD" to "c76b8c6e1a7391731dbb95d2713a1ce8ca29b963ca2f264133a3f8f803630409",
        "Crystal" to "54d9cf536544db5a421f0b7f0caa3efa995ede558f527e40c0a90d7be17717b7",
        "Premiere" to "22423ff9f611860c75fb741b87adbb567d06d4f8b43707bb9fe28c60d09a912f",
        "Mosaic" to "bc96f90b694b589ba9c7cc07773eab732001e8362d0ef09ea80e4d8a1f4c1d9e",
        "Deck" to "dfb79b1775836a595f7391dcb5cdcdad97e1f1f03537c6469fb7722875a01e4e",
        CLASSIC_SKIN to "bb8dc6d66fc2397e3e11f3791c4a95c7c9c406488f8d81c7d9495a7e3a685dac"
    )

    @Test fun eachSkinContainsItsOwnReviewedListAndFullPlaybackBar() {
        val actual = approved.keys.associateWith { name ->
            val bitmap = File("src/main/assets/skins/$name/prev.png").readBytes()
            MessageDigest.getInstance("SHA-256").digest(bitmap).joinToString("") { "%02x".format(it) }
        }
        for ((name, hash) in approved) {
            assertEquals(name, hash, actual[name])
            for ((other, value) in actual) if (name != other) assertNotEquals("$name swapped with $other", hash, value)
        }
    }
}
