package com.minosuko.kitsunebox.core

/**
 * A resolved RKP device-source brand.
 *
 * [color] is the brand's logo accent color (ARGB) and is intentionally fixed so the pill is
 * recognizable regardless of the active theme.
 */
data class RkpBrand(
    /** English display name, e.g. Xiaomi / OnePlus / Nubia / Samsung. */
    val name: String,
    /** Brand logo accent color (0xAARRGGBB). */
    val color: Long,
    /** Normalized id (used for tests / deduplication). */
    val id: String,
    /** Raw manufacturer string from the certificate provisioning extension. */
    val manufacturer: String,
)

/**
 * RKP manufacturer name → English brand name + logo accent color.
 *
 * Matching is case-insensitive and also accepts full company names such as
 * `Xiaomi Communications Co., Ltd.`; unknown manufacturers still show the cleaned English
 * value with a neutral fallback color.
 */
object RkpBrandCatalog {

    /** Fixed accent color for unknown brands (slate blue-gray). */
    const val FALLBACK_COLOR: Long = 0xFF607D8B

    private data class BrandSpec(
        val id: String,
        val name: String,
        val color: Long,
        val aliases: List<String>,
    )

    private val specs: List<BrandSpec> = listOf(
        BrandSpec("xiaomi", "Xiaomi", 0xFFFF6900, listOf("xiaomi", "redmi", "poco", "black shark", "blackshark")),
        BrandSpec("oneplus", "OnePlus", 0xFFEB0028, listOf("oneplus", "one plus")),
        BrandSpec("nubia", "Nubia", 0xFFE60012, listOf("nubia")),
        BrandSpec("oppo", "OPPO", 0xFF009B5F, listOf("oppo")),
        BrandSpec("vivo", "vivo", 0xFF415FFF, listOf("vivo")),
        BrandSpec("iqoo", "iQOO", 0xFFFF9000, listOf("iqoo")),
        BrandSpec("realme", "Realme", 0xFFE7AE00, listOf("realme")),
        BrandSpec("honor", "HONOR", 0xFF00A9F2, listOf("honor")),
        BrandSpec("huawei", "Huawei", 0xFFC7000B, listOf("huawei")),
        BrandSpec("meizu", "Meizu", 0xFF1E88E5, listOf("meizu")),
        BrandSpec("zte", "ZTE", 0xFF0071CE, listOf("zte", "zhongxing")),
        BrandSpec("lenovo", "Lenovo", 0xFFE2231A, listOf("lenovo")),
        BrandSpec("tcl", "TCL", 0xFFD90429, listOf("tcl")),
        BrandSpec("coolpad", "Coolpad", 0xFFB8002E, listOf("coolpad", "yulong")),
        BrandSpec("gionee", "Gionee", 0xFFFF6B00, listOf("gionee")),
        BrandSpec("smartisan", "Smartisan", 0xFF5A6472, listOf("smartisan", "nut")),
        BrandSpec("blackview", "Blackview", 0xFF2F6FED, listOf("blackview")),
        BrandSpec("doogee", "Doogee", 0xFF2C6ECB, listOf("doogee")),
        BrandSpec("ulefone", "Ulefone", 0xFFFFC600, listOf("ulefone")),
        BrandSpec("oukitel", "Oukitel", 0xFFF28101, listOf("oukitel")),
        BrandSpec("umidigi", "UMIDIGI", 0xFF7C4DFF, listOf("umidigi")),
        BrandSpec("cubot", "Cubot", 0xFFD6457A, listOf("cubot")),
        BrandSpec("agm", "AGM", 0xFF2FA84F, listOf("agm")),
        BrandSpec("wiko", "Wiko", 0xFF00B3E6, listOf("wiko")),
        BrandSpec("lava", "Lava", 0xFFD7263D, listOf("lava")),
        BrandSpec("micromax", "Micromax", 0xFFE65100, listOf("micromax")),
        BrandSpec("samsung", "Samsung", 0xFF1F45C8, listOf("samsung")),
        BrandSpec("google", "Google", 0xFF4285F4, listOf("google", "pixel")),
        BrandSpec("motorola", "Motorola", 0xFF0091FF, listOf("motorola", "moto")),
        BrandSpec("nothing", "Nothing", 0xFFD71921, listOf("nothing")),
        BrandSpec("asus", "ASUS", 0xFF0A5FC0, listOf("asus", "asustek", "asus computer")),
        BrandSpec("sony", "Sony", 0xFF5B6774, listOf("sony")),
        BrandSpec("htc", "HTC", 0xFF00B398, listOf("htc")),
        BrandSpec("lg", "LG", 0xFFC2185B, listOf("lg", "lg electronics")),
        BrandSpec("nokia", "Nokia", 0xFF1B5FD1, listOf("nokia", "hmd")),
        BrandSpec("sharp", "Sharp", 0xFFE8382F, listOf("sharp")),
        BrandSpec("fujitsu", "Fujitsu", 0xFFD7002C, listOf("fujitsu")),
        BrandSpec("kyocera", "Kyocera", 0xFFC8102E, listOf("kyocera")),
        BrandSpec("fairphone", "Fairphone", 0xFF1E8E5A, listOf("fairphone")),
        BrandSpec("infinix", "Infinix", 0xFF00A88F, listOf("infinix")),
        BrandSpec("tecno", "TECNO", 0xFF0067B1, listOf("tecno")),
        BrandSpec("itel", "itel", 0xFFE85D04, listOf("itel")),
        BrandSpec("alcatel", "Alcatel", 0xFF0096D6, listOf("alcatel")),
        BrandSpec("essential", "Essential", 0xFF00B0B9, listOf("essential")),
        BrandSpec("razer", "Razer", 0xFF3FCB25, listOf("razer")),
        BrandSpec("panasonic", "Panasonic", 0xFF0B6CC4, listOf("panasonic")),
        BrandSpec("nec", "NEC", 0xFF2B3FD6, listOf("nec")),
        BrandSpec("casio", "Casio", 0xFF0075C2, listOf("casio")),
        BrandSpec("polaroid", "Polaroid", 0xFFE5007D, listOf("polaroid")),
        BrandSpec("blu", "BLU", 0xFF0057FF, listOf("blu")),
        BrandSpec("qualcomm", "Qualcomm", 0xFF3253DC, listOf("qualcomm", "qti")),
        BrandSpec("mediatek", "MediaTek", 0xFFD7272E, listOf("mediatek", "mtk")),
        BrandSpec("unisoc", "Unisoc", 0xFF0072C6, listOf("unisoc", "spreadtrum")),
    )

    private val separator = Regex("[^a-z0-9]+")

    /** Resolves the manufacturer string from a certificate extension; null for empty input. */
    fun resolve(rawManufacturer: String?): RkpBrand? {
        val raw = rawManufacturer?.let { RkpExtension.sanitizeManufacturer(it) } ?: return null
        val norm = normalize(raw)
        if (norm.isEmpty()) return null
        val spec = specs.firstOrNull { spec -> spec.aliases.any { matches(norm, it) } }
        if (spec != null) {
            return RkpBrand(
                name = spec.name,
                color = spec.color,
                id = spec.id,
                manufacturer = raw,
            )
        }
        return RkpBrand(
            name = raw.take(24).trim(),
            color = FALLBACK_COLOR,
            id = "other:$norm",
            manufacturer = raw,
        )
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(separator, " ").trim()

    private fun matches(normalized: String, alias: String): Boolean {
        val a = alias.lowercase()
        if (a.isEmpty()) return false
        if (a.contains(' ')) return normalized.contains(a)
        if (a.length <= 3) return normalized.split(' ').any { it == a }
        return normalized.contains(a)
    }
}
