package com.minosuko.kitsunebox.core

import android.content.Context
import com.minosuko.kitsunebox.data.Http
import com.minosuko.kitsunebox.data.KeyboxItem
import com.minosuko.kitsunebox.data.KeyboxRepository
import com.minosuko.kitsunebox.data.KeyboxStatus
import com.minosuko.kitsunebox.data.RkpSeedStore
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Refreshes the keybox module's keybox.xml from the remote keybox repositories.
 *
 * Source priority: the primary source is tried first, then the fallback. Inside a candidate pool
 * the RKP-rooted keyboxes (`root.kind == rkp` / `is_rkp`) outrank ordinary factory-rooted keys —
 * they come from Google's remote provisioning infrastructure and renew themselves — followed by
 * free community keyboxes. Every candidate is downloaded, parsed and validated by
 * [KeyboxInstaller] (which also keeps a backup of the previous keybox) before anything is written.
 */
object KeyboxAutoUpdater {

    /** Epoch ms TTL between automatic refreshes. */
    const val TTL_MS = 24L * 60 * 60 * 1000

    /** Hard cap for one keybox.xml; the real files are a few KB. */
    private const val MAX_KEYBOX_BYTES = 512L * 1024

    data class Outcome(
        val ok: Boolean,
        val message: String,
        val sourceTitle: String? = null,
        val keyboxName: String? = null,
        val rkp: Boolean = false,
    )

    suspend fun run(
        context: Context,
        targetPath: String,
        primary: String,
        fallback: String,
    ): Outcome =
        withContext(Dispatchers.IO) {
            // Source order: primary, then the fallback (deduplicated). The RKP pseudo source
            // expands to both repositories with the RKP-rooted entries ranked first. The CDI_Leaf
            // source signs a fresh keybox locally with the saved encrypted seed before installing.
            val errors = mutableListOf<String>()
            for (sourceId in orderedSources(primary, fallback)) {
                try {
                    if (sourceId == KeyboxRepository.CDI_ID) {
                        val seed = RkpSeedStore(context).loadSeed()
                        if (seed.isNullOrBlank()) {
                            errors += tr(
                                "{0}: {1}",
                                KeyboxRepository.sourceTitle(sourceId),
                                tr("Save a CDI_Leaf seed before signing"),
                            )
                            continue
                        }
                        val signed = RkpCdiSign.sign(context, seed, autoOverwrite = false)
                        if (!signed.success) {
                            errors += tr(
                                "{0}: {1}",
                                KeyboxRepository.sourceTitle(sourceId),
                                signed.error ?: tr("Unknown error"),
                            )
                            continue
                        }
                        val xml = signed.keyboxXml
                        if (xml.isNullOrBlank()) {
                            errors += tr("{0}: the downloaded keybox failed validation", KeyboxRepository.sourceTitle(sourceId))
                            continue
                        }
                        val bytes = xml.toByteArray(Charsets.UTF_8)
                        if (!KeyboxParser.parse(bytes).valid) {
                            errors += tr("{0}: the downloaded keybox failed validation", KeyboxRepository.sourceTitle(sourceId))
                            continue
                        }
                        val installed = KeyboxInstaller.install(targetPath, bytes) { }
                        if (installed.success) {
                            return@withContext Outcome(
                                ok = true,
                                message = tr("Keybox updated: CDI_Leaf seed"),
                                sourceTitle = KeyboxRepository.sourceTitle(sourceId),
                                keyboxName = tr("CDI_Leaf seed"),
                                rkp = true,
                            )
                        }
                        errors += tr("{0}: {1}", KeyboxRepository.sourceTitle(sourceId), installed.title)
                        continue
                    }
                    val pool = poolFor(sourceId)
                    val best = pool.firstOrNull() ?: continue
                    val url = best.downloadUrl ?: continue
                    val bytes = Http.getBytes(url, maxBytes = MAX_KEYBOX_BYTES)
                    if (!KeyboxParser.parse(bytes).valid) {
                        errors += tr("{0}: the downloaded keybox failed validation", best.sourceTitle)
                        continue
                    }
                    val result = KeyboxInstaller.install(targetPath, bytes) { }
                    if (result.success) {
                        return@withContext Outcome(
                            ok = true,
                            message = tr("Keybox updated: {0} ({1})", best.name, best.sourceTitle),
                            sourceTitle = best.sourceTitle,
                            keyboxName = best.name,
                            rkp = best.rkp,
                        )
                    }
                    errors += tr("{0}: {1}", best.sourceTitle, result.title)
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (t: Throwable) {
                    errors += tr("{0}: {1}", KeyboxRepository.sourceTitle(sourceId), t.message ?: t.javaClass.simpleName)
                }
            }
            Outcome(
                ok = false,
                message = if (errors.isEmpty()) {
                    tr("No usable keybox found in the selected sources")
                } else {
                    tr("Keybox update failed: {0}", errors.joinToString(tr(",")))
                },
            )
        }

    /** Ordered list of concrete source ids to try, honouring the primary / fallback choice. */
    internal fun orderedSources(primary: String, fallback: String): List<String> {
        val ids = mutableListOf<String>()
        fun push(id: String) {
            if (ids.contains(id)) return
            when (id) {
                KeyboxRepository.RKP_ID -> {
                    // The RKP pseudo source consults every repository that tags RKP keyboxes.
                    ids += KeyboxRepository.EVOKER_ID
                    ids += KeyboxRepository.KOWX712_ID
                }
                KeyboxRepository.EVOKER_ID,
                KeyboxRepository.KOWX712_ID,
                KeyboxRepository.CDI_ID -> ids += id
            }
        }
        push(primary)
        if (fallback != primary) push(fallback)
        return ids
    }

    /**
     * Candidates for one source, best first: usable, then RKP-rooted, then strong, then the
     * freshest update / longest expiry. Revoked and expired entries never qualify.
     */
    private suspend fun poolFor(sourceId: String): List<KeyboxItem> =
        KeyboxRepository.loadSource(sourceId)
            .asSequence()
            .filter { it.downloadUrl != null }
            .filter { it.status == KeyboxStatus.USABLE }
            .sortedWith(
                compareByDescending<KeyboxItem> { it.rkp }
                    .thenByDescending { it.strong }
                    .thenByDescending { it.greenCount }
                    .thenByDescending { it.updatedAt ?: 0L }
                    .thenByDescending { it.expiresAt ?: 0L },
            )
            .toList()
}
