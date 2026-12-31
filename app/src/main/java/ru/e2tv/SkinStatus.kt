package ru.e2tv

/** Only assets referenced by this InfoBar are eligible. No tuner, CA or recording lights. */
internal class SkinStatus(
    paths: List<String>,
    val hasSize: Boolean = false,
    val hasGroup: Boolean = false,
) {
    private val files = paths.associateBy { it.substringAfterLast('/').substringBeforeLast('.').lowercase() }

    fun active(info: (String) -> Boolean): List<String> {
        val result = ArrayList<String>(4)
        fun first(vararg names: String) {
            val file = names.firstNotNullOfOrNull { files[it] } ?: return
            result.add(file)
        }
        when {
            info("Is4K") -> first("ico_uhd_on", "ico_format_4k")
            info("Is1080") -> first("ico_fhd_on", "ico_hd_on", "icon_hd", "ico_format_hd")
            info("IsHD") -> first("ico_hd_on", "icon_hd", "ico_format_hd")
            info("IsSD") -> first("ico_sd_on")
        }
        when {
            info("IsWidescreen") -> first("ico_format_on", "icon_format", "ico_format_16_9")
            info("IsNotWidescreen") -> first("ico_format_4_3")
        }
        when {
            info("IsHLG") -> first("ico_hlg_on", "ico_hdr_on")
            info("IsHDR10") -> first("ico_hdr10_on", "ico_hdr_on")
        }
        when {
            info("IsDolby") -> first("ico_dolby_on", "icon_dolby")
            info("IsStereo") -> first("ico_stereo_on")
        }
        return result
    }
}
