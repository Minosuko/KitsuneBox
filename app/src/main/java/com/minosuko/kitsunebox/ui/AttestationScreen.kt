package com.minosuko.kitsunebox.ui

import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppState
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.core.AttestationChecker
import com.minosuko.kitsunebox.core.AttestationResult
import com.minosuko.kitsunebox.core.AttestationVerdict
import com.minosuko.kitsunebox.core.BootTone
import com.minosuko.kitsunebox.core.RootKind
import com.minosuko.kitsunebox.data.AppSettings
import kotlinx.coroutines.launch
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.basic.Text

private const val KEY_ATTESTATION_PROJECT = "https://github.com/vvb2060/KeyAttestation"

/**
 * Key attestation: takes the device's own Google attestation key (AndroidKeyStore + attestation);
 * the top shows the root-certificate grade (e.g. "Google remote key configuration"), below it whether the bootloader is locked.
 *
 * Does not read keybox.xml and does not need Root; the certificate chain and revocation state are all software-layer checks, of which the revocation list needs a network connection.
 */
@Composable
fun AttestationScreen(
    state: AppState,
    settings: AppSettings,
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
    showToast: (String) -> Unit,
) {
    val result = state.attestation
    val running = state.attestationRunning
    val scheme = MochiTheme.colorScheme
    val context = LocalContext.current
    val showDetails = settings.attestationShowDetails
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showRevocationDialog by remember { mutableStateOf(false) }

    val glassColors = glassListColors()
MochiLazyCompactTitleScaffold(
        title = tr("Key Check"),
        subtitle = when {
            running -> tr("Checking…")
            result == null -> tr("Not checked yet")
            else -> tr("Checked {0}", AttestationChecker.formatTime(result.checkedAt))
        },
        navigationIcon = navigationIcon,
        listState = listState,
        actions = {
            MochiIconButton(
                onClick = {
                    // Scroll back to the top so the "checking" card and the conclusion are immediately visible.
                    scope.launch { listState.animateScrollToItem(0) }
                    viewModel.runAttestation()
                },
                style = MochiButtonStyle.Tonal,
                size = 36.dp,
                enabled = !running,
            ) {
                if (running) {
                    // While checking, spin the refresh icon, matching the refresh button on the home page.
                    val spin = rememberInfiniteTransition(label = "attest-refresh")
                    val angle by spin.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
                        label = "attest-angle",
                    )
                    MochiLucideIcon(
                        "rotate-cw",
                        contentDescription = tr("Check again"),
                        modifier = Modifier.rotate(angle),
                    )
                } else {
                    MochiLucideIcon("rotate-cw", contentDescription = tr("Check again"))
                }
            }
        },
    ) {
        if (running) {
            // On refresh the top of the page clearly shows "checking", even though the previous result is still kept below.
            item(key = "running") {
                KitsuneStatusCard(
                    icon = "refresh-cw",
                    title = tr("Checking"),
                    summary = tr("Generating a one-time key and validating the certificate chain. Please wait…"),
                    container = scheme.surfaceContainer,
                    content = scheme.onSurfaceVariant,
                    trailing = { MochiActivityIndicator(size = 22.dp) },
                )
            }
        } else if (result == null) {
            item(key = "idle") {
                KitsuneStatusCard(
                    icon = "shield-check",
                    title = tr("Not checked"),
                    summary = tr("Tap the refresh button in the top right, or go to Home and tap \"Check\" to start."),
                    container = scheme.surfaceContainer,
                    content = scheme.onSurfaceVariant,
                )
            }
        }

        if (result != null) {
            // First block at the top: root-certificate grade, wording identical to the reference implementation (Google remote key configuration / Google hardware attestation root ...).
            item(key = "grade") {
                val tone = gradeTone(result, scheme)
                KitsuneStatusCard(
                    icon = when (result.rootKind) {
                        RootKind.GOOGLE, RootKind.GOOGLE_RKP -> "shield-check"
                        RootKind.AOSP -> "triangle-exclamation-point"
                        RootKind.KNOX, RootKind.OEM -> "circle-exclamation-point"
                        else -> "circle-exclamation-point"
                    },
                    title = result.grade,
                    summary = result.gradeSummary,
                    container = tone.first,
                    content = tone.second,
                )
            }

            // The second block right below: whether the bootloader is locked.
            item(key = "boot") {
                val tone = when (result.bootTone) {
                    BootTone.SAFE -> scheme.primaryContainer to scheme.onPrimaryContainer
                    BootTone.WARN -> scheme.tertiaryContainer to scheme.onTertiaryContainer
                    BootTone.NEUTRAL -> scheme.surfaceContainer to scheme.onSurfaceVariant
                }
                KitsuneStatusCard(
                    icon = when (result.bootTone) {
                        BootTone.SAFE -> "lock"
                        BootTone.WARN -> "lock-open"
                        BootTone.NEUTRAL -> "lock-open"
                    },
                    title = result.bootTitle,
                    summary = result.bootSummary,
                    container = tone.first,
                    content = tone.second,
                )
            }

            if (result.error != null) {
                mochiListSection(colors = glassColors, key = "error", header = tr("Verdict")) {
                    row(key = "error-value") {
                        MochiListRow(
                            title = tr("Cannot be confirmed as a valid key"),
                            subtitle = result.error,
                            destructive = true,
                            leading = { MochiLucideIcon("circle-exclamation-point") },
                        )
                    }
                }
            }

            if (showDetails && result.certs.isNotEmpty()) {
                mochiListSection(colors = glassColors, 
                    key = "chain",
                    header = tr("Certificate chain"),
                    footer = tr("Starting from this key's certificate, each certificate is signed by the next one in the chain, up to the root certificate."),
                ) {
                    result.certs.forEach { cert ->
                        row(key = "cert-${cert.index}") {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                            ) {
                                CertLine(tr("Subject"), cert.subject)
                                CertLine(tr("Not before"), AttestationChecker.formatTime(cert.notBefore))
                                CertLine(tr("Not after"), AttestationChecker.formatTime(cert.notAfter))
                                CertLine(tr("Serial number"), cert.serial, monospace = true)
                                CertLine(
                                    tr("Validity"),
                                    if (cert.valid) tr("Valid") else tr("Invalid - {0}", cert.problems.joinToString("; ")),
                                    color = if (cert.valid) scheme.onSurfaceVariant else scheme.error,
                                )
                            }
                        }
                    }
                }

                mochiListSection(colors = glassColors, key = "tee", header = tr("Trusted execution environment")) {
                    row(key = "tee-value") {
                        MochiListRow(
                            title = tr("Trusted execution environment"),
                            value = result.teeStatus ?: tr("Unknown"),
                            destructive = result.teeTampered,
                        )
                    }
                }

                mochiListSection(colors = glassColors, key = "fingerprint", header = tr("Build fingerprint")) {
                    row(key = "fingerprint-value") {
                        WrappedValueRow(tr("Build fingerprint"), result.fingerprint)
                    }
                }

                mochiListSection(colors = glassColors, key = "trust-root", header = tr("Trust root")) {
                    row(key = "boot-key") {
                        WrappedValueRow(
                            "VerifiedBootKey",
                            result.verifiedBootKey ?: "—",
                            monospace = true,
                        )
                    }
                    row(key = "boot-hash") {
                        WrappedValueRow(
                            "VerifiedBootHash",
                            result.verifiedBootHash ?: "—",
                            monospace = true,
                        )
                    }
                    row(key = "boot-state") {
                        MochiListRow(
                            title = "VerifiedBootState",
                            value = result.verifiedBootState ?: tr("Unknown"),
                        )
                    }
                    row(key = "device-locked") {
                        MochiListRow(
                            title = "deviceLocked",
                            value = result.deviceLocked?.toString() ?: tr("Unknown"),
                        )
                    }
                }

                mochiListSection(colors = glassColors, key = "challenge", header = tr("Attestation challenge")) {
                    row(key = "challenge-value") {
                        WrappedValueRow(tr("Attestation challenge"), result.challenge ?: "—")
                    }
                }

                mochiListSection(colors = glassColors, 
                    key = "revocation",
                    header = tr("Revocation status"),
                    footer = tr("The revocation list comes from Google's official endpoint (android.googleapis.com/attestation/status) and is cached locally; after 24 hours you'll be prompted to update. Accessing Google from mainland China may require a VPN."),
                ) {
                    row(key = "revocation-value") {
                        val revoked = result.revoked
                        val unknown = result.revocationAt == null
                        MochiListRow(
                            title = tr("Certificate revocation check"),
                            subtitle = result.revocation ?: tr("Not verified"),
                            value = when {
                                revoked -> tr("Revoked")
                                unknown -> tr("Not verified")
                                result.revocationStale -> tr("Expired")
                                else -> tr("Passed")
                            },
                            destructive = revoked,
                            trailing = {
                                MochiIconButton(
                                    onClick = {
                                        if (state.revocationUpdating) {
                                            viewModel.cancelRevocationRefresh()
                                        } else {
                                            showRevocationDialog = true
                                        }
                                    },
                                    style = MochiButtonStyle.Tonal,
                                    size = 36.dp,
                                ) {
                                    MochiLucideIcon(
                                        if (state.revocationUpdating) "x" else "rotate-cw",
                                        contentDescription = if (state.revocationUpdating) tr("Cancel fetch") else tr("Fetch latest revocation list"),
                                    )
                                }
                            },
                        )
                    }
                    if (state.revocationUpdating) {
                        row(key = "revocation-updating") {
                            MochiListRow(
                                title = tr("Fetching the latest revocation list…"),
                                subtitle = tr("Tap × on the right to stop"),
                                loading = true,
                            )
                        }
                    }
                    if (state.revocationBlocked && !state.revocationUpdating) {
                        // The check was refused because no revocation list is available at all
                        // (cache and bundled snapshot both missing); point at the fetch action
                        // instead of showing a possibly wrong verdict.
                        row(key = "revocation-blocked") {
                            MochiListRow(
                                title = tr("Check not run: revocation list unavailable"),
                                subtitle = buildString {
                                    append(
                                        if (state.revocationAt <= 0L) {
                                            tr("No revocation list has been fetched yet")
                                        } else {
                                            tr("The revocation list is older than 24 hours")
                                        }
                                    )
                                    append(tr("Fetch the latest list, then run the check again"))
                                },
                                value = tr("Blocked"),
                                destructive = true,
                            )
                        }
                    }
                }
            }

        }

        mochiListSection(colors = glassColors, key = "credit", header = tr("Source")) {
            row(key = "note") {
                MochiListRow(
                    title = tr("Check performed on this device"),
                    subtitle = tr("Does not read keybox.xml or require Root; certificates are not uploaded, and the network is only used to check the revocation list."),
                )
            }
            // Open-source credit is placed at the very bottom of the page, as required by the reference project.
            row(key = "project") {
                MochiListRow(
                    title = "KeyAttestation",
                    subtitle = KEY_ATTESTATION_PROJECT,
                    value = tr("Open"),
                    chevron = true,
                    leading = { MochiLucideIcon("git-branch") },
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, KEY_ATTESTATION_PROJECT.toUri())
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { showToast(tr("No app can open this link")) }
                    },
                )
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }

    MochiDialog(
        visible = showRevocationDialog,
        onDismissRequest = { showRevocationDialog = false },
        title = tr("Fetch latest revocation list"),
        message = tr("Requires access to Google servers (android.googleapis.com/attestation/status).\n\n") +
            tr("Access from mainland China may require a VPN; if fetching fails, the existing cache is kept and existing results are unaffected."),
        actions = persistentListOf(
            MochiDialogAction(tr("Cancel"), MochiDialogActionRole.Cancel),
            MochiDialogAction(
                label = tr("Fetch"),
                onClick = {
                    showRevocationDialog = false
                    viewModel.refreshRevocationList()
                },
            ),
        ),
    )
}

private fun gradeTone(
    result: AttestationResult,
    scheme: ui.feice.mochi.theme.MochiColorScheme,
): Pair<Color, Color> = when{
    result.error != null && result.verdict == AttestationVerdict.UNSUPPORTED -> scheme.errorContainer to scheme.onErrorContainer
    result.rootKind == RootKind.GOOGLE || result.rootKind == RootKind.GOOGLE_RKP ->
        scheme.primaryContainer to scheme.onPrimaryContainer
    result.rootKind == RootKind.UNKNOWN || result.rootKind == RootKind.FAILED ->
        scheme.tertiaryContainer to scheme.onTertiaryContainer
    else -> scheme.tertiaryContainer to scheme.onTertiaryContainer
}

/** Top full-block status card: large icon + title + description, matching the reference app's style. */
@Composable
private fun KitsuneStatusCard(
    icon: String,
    title: String,
    summary: String?,
    container: Color,
    content: Color,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MochiLucideIcon(icon, tint = content, modifier = Modifier.size(28.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MochiTheme.textStyles.titleMedium, color = content)
            if (!summary.isNullOrBlank()) {
                Text(
                    summary,
                    style = MochiTheme.textStyles.bodySmall,
                    color = content.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        trailing?.invoke()
    }
}

/** A line in the certificate chain: label + wrap-capable value. */
@Composable
private fun CertLine(
    label: String,
    value: String,
    monospace: Boolean = false,
    color: Color? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Text(
            "$label: ",
            style = MochiTheme.textStyles.bodySmall,
            color = MochiTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            style = if (monospace) {
                MochiTheme.textStyles.bodySmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MochiTheme.textStyles.bodySmall
            },
            color = color ?: MochiTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Long text (hashes, fingerprints, challenges) uses a wrap-capable monospace line so it is not cut off by the list subtitle. */
@Composable
private fun WrappedValueRow(title: String, value: String, monospace: Boolean = false) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
    ) {
        Text(title, style = MochiTheme.textStyles.bodyLarge)
        Text(
            value,
            style = if (monospace) {
                MochiTheme.textStyles.footnote.copy(fontFamily = FontFamily.Monospace)
            } else {
                MochiTheme.textStyles.footnote
            },
            color = MochiTheme.colorScheme.onSurfaceVariant,
            softWrap = true,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
