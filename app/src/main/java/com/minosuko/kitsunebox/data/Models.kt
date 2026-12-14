package com.minosuko.kitsunebox.data

import com.minosuko.kitsunebox.i18n.tr

enum class KeyboxStatus { USABLE, EXPIRED, REVOKED, UNKNOWN }

enum class GreenRating { THREE_GREEN, NOT_THREE, UNVERIFIED }

data class KeyboxItem(
    val uid: String,
    val sourceId: String,
    val sourceTitle: String,
    val name: String,
    val updatedAt: Long?,
    val expiresAt: Long?,
    val status: KeyboxStatus,
    /** The source marks this item as Strong (only evoker provides this). */
    val strong: Boolean = false,
    val green: GreenRating,
    /** Number of green and red items reported by the source, used to show the three-green rating in the list. */
    val greenCount: Int = 0,
    val redCount: Int = 0,
    /** Whether this source provides the three-green rating; false means it only provides valid/expired/revoked. */
    val hasGreenRating: Boolean = false,
    /** True when the keybox chains to Google's Remote Key Provisioning root instead of a factory root. */
    val rkp: Boolean = false,
    /** Fragments composing [detail], joined in the current language; switching language takes effect immediately. */
    val detailParts: List<String> = emptyList(),
    val downloadUrl: String?,
    val certCount: Int?,
    val sizeBytes: Long?,
    val sha256: String?,
    val sourcePageUrl: String,
) {
    val usable: Boolean get() = status == KeyboxStatus.USABLE

    val statusLabel: String
        get() = when {
            status == KeyboxStatus.REVOKED -> tr("Revoked")
            status == KeyboxStatus.EXPIRED -> tr("Expired")
            status == KeyboxStatus.UNKNOWN -> tr("Unknown")
            strong -> "Strong"
            else -> tr("Valid")
        }

    val greenDetail: String?
        get() = when {
            greenCount > 0 || redCount > 0 -> tr("Source rating: {0} green, {1} red", greenCount, redCount)
            hasGreenRating -> tr("The source provided no rating")
            else -> tr("This source only provides valid/expired/revoked; there is no triple-green rating")
        }

    /** Descriptive text; joins [detailParts] together in the current language. */
    val detail: String
        get() = detailParts.filter { it.isNotBlank() }.joinToString(tr(","))
}

data class SourceResult(
    val sourceId: String,
    val sourceTitle: String,
    val items: List<KeyboxItem>,
    val error: String? = null,
)
