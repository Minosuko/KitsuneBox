package com.minosuko.kitsunebox.data

import com.minosuko.kitsunebox.core.KeyboxMeta

/**
 * A read-only preview of a "prepare-to-write" operation. This is the product of stage A; stage B actually writes to disk.
 *
 * Confirmation is blocked when [issues] is non-empty (invalid structure, hash mismatching the index, parse failure, etc.); [warnings] only warn, they do not block.
 */
data class InstallPreview(
    val origin: String,
    val fileName: String,
    val targetPath: String,
    val meta: KeyboxMeta,
    /** SHA-256 claimed by the index; null means the source provided no checksum. */
    val expectedSha256: String?,
    val indexItem: KeyboxItem?,
    val currentMeta: KeyboxMeta?,
    val currentSha: String?,
    val issues: List<String>,
    val warnings: List<String>,
    val sourceItemUid: String? = null,
) {
    val canConfirm: Boolean get() = issues.isEmpty()
}
