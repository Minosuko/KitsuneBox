package com.minosuko.kitsunebox.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.minosuko.kitsunebox.AppViewModel
import com.minosuko.kitsunebox.i18n.AppLanguage
import com.minosuko.kitsunebox.i18n.I18n
import com.minosuko.kitsunebox.i18n.tr
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.navigation.LocalMochiBottomBarInset
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold

/** Language picker, opened as a sub-page from Settings. */
@Composable
fun LanguageScreen(
    viewModel: AppViewModel,
    navigationIcon: @Composable () -> Unit,
) {
    val glassColors = glassListColors()
    MochiLazyCompactTitleScaffold(
        title = tr("Language"),
        subtitle = tr("The interface refreshes immediately after changing"),
        navigationIcon = navigationIcon,
    ) {
        mochiListSection(colors = glassColors, key = "languages") {
            row(key = "system") {
                MochiListRow(
                    title = tr("Follow system"),
                    leading = { MochiIonicon("phone-portrait") },
                    checked = I18n.language == AppLanguage.SYSTEM,
                    onClick = { viewModel.setLanguage(AppLanguage.SYSTEM) },
                )
            }
            row(key = "english") {
                MochiListRow(
                    title = "English",
                    leading = { MochiIonicon("language") },
                    checked = I18n.language == AppLanguage.ENGLISH,
                    onClick = { viewModel.setLanguage(AppLanguage.ENGLISH) },
                )
            }
            row(key = "chinese") {
                MochiListRow(
                    title = "简体中文",
                    leading = { MochiIonicon("language") },
                    checked = I18n.language == AppLanguage.CHINESE,
                    onClick = { viewModel.setLanguage(AppLanguage.CHINESE) },
                )
            }
            row(key = "traditional") {
                MochiListRow(
                    title = "繁體中文",
                    leading = { MochiIonicon("language") },
                    checked = I18n.language == AppLanguage.TRADITIONAL_CHINESE,
                    onClick = { viewModel.setLanguage(AppLanguage.TRADITIONAL_CHINESE) },
                )
            }
            row(key = "vietnamese") {
                MochiListRow(
                    title = "Tiếng Việt",
                    leading = { MochiIonicon("language") },
                    checked = I18n.language == AppLanguage.VIETNAMESE,
                    onClick = { viewModel.setLanguage(AppLanguage.VIETNAMESE) },
                )
            }
            row(key = "spanish") {
                MochiListRow(
                    title = "Español",
                    leading = { MochiIonicon("language") },
                    checked = I18n.language == AppLanguage.SPANISH,
                    onClick = { viewModel.setLanguage(AppLanguage.SPANISH) },
                )
            }
        }

        item(key = "bottom-space") {
            Spacer(Modifier.height(LocalMochiBottomBarInset.current + 24.dp))
        }
    }
}