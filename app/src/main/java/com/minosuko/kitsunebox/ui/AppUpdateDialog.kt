package com.minosuko.kitsunebox.ui

import androidx.compose.runtime.Composable
import com.minosuko.kitsunebox.core.AppRelease
import com.minosuko.kitsunebox.core.AppUpdateChecker
import com.minosuko.kitsunebox.i18n.tr
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole

/** In-app update dialog shared by cold-start automatic checks and manual checks. */
@Composable
fun AppUpdateDialog(
    release: AppRelease,
    onDismiss: () -> Unit,
    onOpenRelease: (String) -> Unit,
) {
    val notes = AppUpdateChecker.displayNotes(release.notes).ifBlank {
        tr("This update contains improvements and bug fixes.")
    }
    MochiDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = tr("New version v{0} available", release.version),
        message = buildString {
            if (release.publishedAt != null) {
                appendLine(tr("Published: {0}", release.publishedAt.take(10)))
                appendLine()
            }
            append(notes)
        },
        actions = persistentListOf(
            MochiDialogAction(tr("Later"), MochiDialogActionRole.Cancel) { onDismiss() },
            MochiDialogAction(
                label = tr("Go to download"),
                role = MochiDialogActionRole.Primary,
                onClick = {
                    onDismiss()
                    onOpenRelease(release.htmlUrl)
                },
            ),
        ),
    )
}
