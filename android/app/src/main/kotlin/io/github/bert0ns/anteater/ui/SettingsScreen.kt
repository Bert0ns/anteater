// Settings (docs/design.md §8): its entries in four groups, as a list of cards on the phone and as the panel of the open
// Fold. SettingsPages.kt holds the page of each entry.
package io.github.bert0ns.anteater.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.pipeline.DailyScan
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.ranker.Preset
import io.github.bert0ns.anteater.trash.totalBytes

internal enum class SettingsGroup(@param:StringRes val title: Int) {
    SUGGESTIONS(R.string.settings_group_suggestions),
    SCAN_AND_TRASH(R.string.settings_group_scan),
    STORAGE(R.string.settings_group_storage),
    APP(R.string.settings_group_app),
}

/** One row of Settings and the [page] it stands for, in the order they are listed. */
internal enum class SettingsEntry(val page: Screen, val group: SettingsGroup, @param:StringRes val title: Int, val icon: ImageVector) {
    THRESHOLDS(Screen.Thresholds, SettingsGroup.SUGGESTIONS, R.string.settings_thresholds, TuneIcon),
    EXCLUDED_FOLDERS(Screen.ExcludedFolders, SettingsGroup.SUGGESTIONS, R.string.settings_excluded_folders, BlockIcon),
    HIDDEN_FOLDERS(Screen.HiddenFolders, SettingsGroup.SUGGESTIONS, R.string.settings_hidden_folders, HiddenFolderIcon),
    DAILY_SCAN(Screen.DailyScan, SettingsGroup.SCAN_AND_TRASH, R.string.daily_scan, ClockIcon),
    SCAN_STATUS(Screen.ScanStatus, SettingsGroup.SCAN_AND_TRASH, R.string.settings_scan_status, Icons.Filled.Refresh),
    RETENTION(Screen.Retention, SettingsGroup.SCAN_AND_TRASH, R.string.settings_retention, Icons.Filled.Delete),
    SPACE_FREED(Screen.SpaceFreed, SettingsGroup.STORAGE, R.string.space_freed, Icons.Filled.Check),
    ORGANIZE_DOWNLOADS(Screen.OrganizeDownloads, SettingsGroup.STORAGE, R.string.organize_downloads, MoveFilesIcon),
    APP_DATA(Screen.AppData, SettingsGroup.STORAGE, R.string.settings_app_data, SaveIcon),
    LANGUAGE(Screen.Language, SettingsGroup.APP, R.string.settings_language, LanguageIcon),
    APPEARANCE(Screen.Appearance, SettingsGroup.APP, R.string.settings_appearance, PaletteIcon),
    HAPTICS(Screen.Haptics, SettingsGroup.APP, R.string.settings_haptics, VibrationIcon),
    DIAGNOSTICS(Screen.Diagnostics, SettingsGroup.APP, R.string.diagnostics, DocumentIcon),
    ABOUT(Screen.About, SettingsGroup.APP, R.string.settings_about, Icons.Filled.Info),
}

/** The entry [this] page belongs to: the licenses are About's. */
internal val Screen.settingsEntry: SettingsEntry? get() = SettingsEntry.entries.find { it.page == (if (this == Screen.Licenses) Screen.About else this) }

/** The title of a page of Settings, and of the list. */
@Composable
internal fun settingsTitle(page: Screen): String = stringResource(
    when (page) {
        Screen.Licenses -> R.string.settings_licenses
        else -> page.settingsEntry?.title ?: R.string.nav_settings
    },
)

/**
 * The entries on view: the language page of Android exists from Android 13, and the hidden app folders only when one of
 * them holds a file.
 */
internal fun settingsEntries(state: ReviewState): List<SettingsEntry> = SettingsEntry.entries.filter {
    when (it) {
        SettingsEntry.LANGUAGE -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        SettingsEntry.HIDDEN_FOLDERS -> state.hiddenFolders.isNotEmpty()
        else -> true
    }
}

/** What Settings and its pages do. */
data class SettingsActions(
    val onOpen: (Screen) -> Unit = {},
    val onLicenses: () -> Unit = {},
    val onRetention: (Int) -> Unit = {},
    val onConfirmRetention: () -> Unit = {},
    val onCancelRetention: () -> Unit = {},
    val onRemoveExcludedFolder: (String) -> Unit = {},
    val onHiddenFolder: (String, Boolean) -> Unit = { _, _ -> },
    val onDeleteEmbeddings: () -> Unit = {},
    val onHaptics: (Boolean) -> Unit = {},
    val onThemeMode: (ThemeMode) -> Unit = {},
    val onDynamicColor: (Boolean) -> Unit = {},
    val onDaily: (Boolean) -> Unit = {},
    val onChangeDaily: (java.time.LocalTime, Boolean) -> Unit = { _, _ -> },
    val onImagesAtNight: (Boolean) -> Unit = {},
    val onVideosAtNight: (Boolean) -> Unit = {},
)

/** Android's page where the app's language is picked. Its callers show it from Android 13 only. */
@SuppressLint("InlinedApi")
internal fun openLanguageSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)))
}

/** The list of Settings on the phone: a card for each group. */
@Composable
internal fun SettingsList(state: ReviewState, daily: DailyScan?, actions: SettingsActions, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val entries = settingsEntries(state)
    LazyColumn(modifier.fillMaxSize()) {
        for (group in SettingsGroup.entries) {
            item(key = group) {
                Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.margin)) {
                    Text(
                        stringResource(group.title),
                        Modifier.padding(start = 0.dp, top = 12.dp, bottom = 6.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall,
                        color = LocalPalette.current.muted,
                    )
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(LocalPalette.current.card)) {
                        for (entry in entries.filter { it.group == group }) {
                            val subtitle = settingsSubtitle(entry, state, daily, short = false)
                            val title = if (entry == SettingsEntry.RETENTION) {
                                pluralStringResource(R.plurals.settings_retention_row, state.retentionDays, state.retentionDays)
                            } else {
                                stringResource(entry.title)
                            }
                            if (entry == SettingsEntry.HAPTICS) {
                                SettingsRow(entry.icon, title, subtitle, Modifier.toggleable(state.hapticsEnabled, role = Role.Switch, onValueChange = actions.onHaptics)) {
                                    Switch(state.hapticsEnabled, null)
                                }
                            } else {
                                val open = { if (entry == SettingsEntry.LANGUAGE) openLanguageSettings(context) else actions.onOpen(entry.page) }
                                SettingsRow(entry.icon, title, subtitle, Modifier.clickable(role = Role.Button, onClick = open)) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = LocalPalette.current.muted)
                                }
                            }
                        }
                    }
                }
            }
        }
        item(key = "end") { Column(Modifier.heightIn(min = 16.dp)) {} }
    }
}

@Composable
internal fun SettingsRow(icon: ImageVector?, title: String, subtitle: String?, modifier: Modifier = Modifier, end: (@Composable () -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 62.dp).padding(start = 16.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(24.dp), tint = LocalPalette.current.muted)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)
        }
        end?.invoke()
    }
}

/** Under an entry's name, what it is set to. [short] is the panel of the open Fold, which has less room. */
@Composable
private fun settingsSubtitle(entry: SettingsEntry, state: ReviewState, daily: DailyScan?, short: Boolean): String? {
    val context = LocalContext.current
    return when (entry) {
        SettingsEntry.THRESHOLDS -> stringResource(
            when (Preset.entries.firstOrNull { it.thresholds == state.thresholds && it.videoThresholds == state.videoThresholds && it.audioThresholds == state.audioThresholds }) {
                Preset.CONSERVATIVE -> R.string.settings_sensitivity_conservative
                Preset.BALANCED -> R.string.settings_sensitivity_balanced
                Preset.AGGRESSIVE -> R.string.settings_sensitivity_aggressive
                null -> R.string.settings_sensitivity_custom
            },
        )
        SettingsEntry.EXCLUDED_FOLDERS -> {
            val folders = state.excludedFolders
            when (folders.size) {
                0 -> stringResource(R.string.settings_excluded_none)
                1 -> storageRelative(folders.first())
                else -> pluralStringResource(R.plurals.settings_excluded_more, folders.size - 1, storageRelative(folders.first()), folders.size - 1)
            }
        }
        SettingsEntry.HIDDEN_FOLDERS -> {
            val hidden = state.hiddenFolders.count { it.id !in state.shownHiddenFolders }
            if (hidden == 0) stringResource(R.string.settings_hidden_none) else pluralStringResource(R.plurals.settings_hidden_count, hidden, hidden)
        }
        SettingsEntry.DAILY_SCAN -> dailySummary(state, daily, short)
        SettingsEntry.SCAN_STATUS -> {
            val failures = state.lastScan?.failures?.values?.sum() ?: 0
            when {
                state.coverage == null -> null
                state.lastScanFailed -> stringResource(R.string.settings_scan_status_failed)
                state.lastScan == null -> stringResource(R.string.settings_scan_status_none)
                failures > 0 -> pluralStringResource(R.plurals.settings_scan_status_failures, failures, failures)
                else -> stringResource(if (short) R.string.settings_scan_status_no_failures_short else R.string.settings_scan_status_no_failures)
            }
        }
        SettingsEntry.RETENTION -> if (short) {
            pluralStringResource(R.plurals.settings_trash_days, state.retentionDays, state.retentionDays)
        } else {
            stringResource(R.string.settings_uninstall_warning)
        }
        SettingsEntry.SPACE_FREED -> state.spaceFreed?.totalBytes()?.let {
            if (it > 0) stringResource(R.string.settings_space_freed_total, Formatter.formatShortFileSize(context, it)) else stringResource(R.string.space_freed_none)
        }
        SettingsEntry.ORGANIZE_DOWNLOADS -> stringResource(if (short) R.string.settings_organize_short else R.string.settings_organize_downloads_hint)
        SettingsEntry.APP_DATA -> stringResource(if (short) R.string.settings_app_data_short else R.string.settings_app_data_hint)
        SettingsEntry.LANGUAGE -> {
            val locale = LocalConfiguration.current.locales[0]
            locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
        }
        SettingsEntry.APPEARANCE -> stringResource(themeModeLabel(state.themeMode))
        SettingsEntry.HAPTICS -> stringResource(
            when {
                !short -> R.string.settings_haptics_when
                state.hapticsEnabled -> R.string.settings_on
                else -> R.string.scan_daily_off
            },
        )
        SettingsEntry.DIAGNOSTICS -> stringResource(R.string.settings_diagnostics_hint)
        SettingsEntry.ABOUT -> stringResource(R.string.settings_about_hint, appVersion())
    }
}

/** What the night analyses and when, or that it is off. */
@Composable
private fun dailySummary(state: ReviewState, daily: DailyScan?, short: Boolean): String {
    if (daily == null) return stringResource(R.string.scan_daily_off)
    val from = scheduledTime(daily.at)
    val to = scheduledTime(daily.at.plus(Indexing.DAILY_WINDOW))
    if (short) return stringResource(R.string.scan_daily_window_short, from, to)
    return stringResource(
        when {
            state.imagesAtNight && state.videosAtNight -> R.string.settings_daily_both
            state.imagesAtNight -> R.string.settings_daily_photos
            state.videosAtNight -> R.string.settings_daily_videos
            else -> R.string.settings_daily_trash_only
        },
        from,
        to,
    )
}

@Composable
internal fun appVersion(): String {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    return context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
}

/**
 * The panel of Settings on the open Fold: the entries under their groups, the one [selected] marked. Folded, a line takes
 * the place of each group's name.
 */
@Composable
internal fun SettingsPanelRows(state: ReviewState, daily: DailyScan?, selected: SettingsEntry, folded: Boolean, openAlpha: Float, onOpen: (Screen) -> Unit) {
    val entries = settingsEntries(state)
    LazyColumn(Modifier.fillMaxSize()) {
        for (group in SettingsGroup.entries) {
            item(key = group) {
                if (folded) {
                    HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                } else {
                    Text(
                        stringResource(group.title),
                        Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall,
                        color = LocalPalette.current.muted,
                    )
                }
            }
            for (entry in entries.filter { it.group == group }) {
                item(key = entry) {
                    val title = stringResource(entry.title)
                    val subtitle = settingsSubtitle(entry, state, daily, short = true)
                    FoldPanelRow(
                        selected = entry == selected,
                        folded = folded,
                        openAlpha = openAlpha,
                        leading = { Icon(entry.icon, null, Modifier.size(24.dp)) },
                        title = title,
                        spokenDescription = listOfNotNull(title, subtitle).joinToString(", "),
                        onClick = { onOpen(entry.page) },
                        subtitle = subtitle,
                        index = entries.indexOf(entry),
                    )
                }
            }
        }
    }
}

private fun settingsIcon(name: String, path: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

// The paths of the approved drawings. The core icon set lacks them and the extended one is large.
private val TuneIcon = settingsIcon("Tune", "M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z")
private val BlockIcon = settingsIcon("Block", "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zM4 12c0-4.42 3.58-8 8-8 1.85 0 3.55.63 4.9 1.69L5.69 16.9C4.63 15.55 4 13.85 4 12zm8 8c-1.85 0-3.55-.63-4.9-1.69L18.31 7.1C19.37 8.45 20 10.15 20 12c0 4.42-3.58 8-8 8z")
private val HiddenFolderIcon = settingsIcon("Folder", "M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z")
private val MoveFilesIcon = settingsIcon("Move", "M20 6h-8l-2-2H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2zm-6 12v-3h-4v-4h4V8l5 5-5 5z")
private val SaveIcon = settingsIcon("Save", "M17 3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V7l-4-4zm-5 16c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3zm3-10H5V5h10v4z")
private val LanguageIcon = settingsIcon(
    "Language",
    "M11.99 2C6.47 2 2 6.48 2 12s4.47 10 9.99 10C17.52 22 22 17.52 22 12S17.52 2 11.99 2zm6.93 6h-2.95c-.32-1.25-.78-2.45-1.38-3.56 1.84.63 3.37 1.91 4.33 3.56zM12 4.04c.83 1.2 1.48 2.53 1.91 3.96h-3.82c.43-1.43 1.08-2.76 1.91-3.96zM4.26 14C4.1 13.36 4 12.69 4 12s.1-1.36.26-2h3.38c-.08.66-.14 1.32-.14 2 0 .68.06 1.34.14 2H4.26zm.82 2h2.95c.32 1.25.78 2.45 1.38 3.56-1.84-.63-3.37-1.9-4.33-3.56zm2.95-8H5.08c.96-1.66 2.49-2.93 4.33-3.56C8.81 5.55 8.35 6.75 8.03 8zM12 19.96c-.83-1.2-1.48-2.53-1.91-3.96h3.82c-.43 1.43-1.08 2.76-1.91 3.96zM14.34 14H9.66c-.09-.66-.16-1.32-.16-2 0-.68.07-1.35.16-2h4.68c.09.65.16 1.32.16 2 0 .68-.07 1.34-.16 2zm.25 5.56c.6-1.11 1.06-2.31 1.38-3.56h2.95c-.96 1.65-2.49 2.93-4.33 3.56zM16.36 14c.08-.66.14-1.32.14-2 0-.68-.06-1.34-.14-2h3.38c.16.64.26 1.31.26 2s-.1 1.36-.26 2h-3.38z",
)
private val PaletteIcon = settingsIcon(
    "Palette",
    "M12 3c-4.97 0-9 4.03-9 9s4.03 9 9 9c.83 0 1.5-.67 1.5-1.5 0-.39-.15-.74-.39-1.01-.23-.26-.38-.61-.38-.99 0-.83.67-1.5 1.5-1.5H16c2.76 0 5-2.24 5-5 0-4.42-4.03-8-9-8zm-5.5 9c-.83 0-1.5-.67-1.5-1.5S5.67 9 6.5 9 8 9.67 8 10.5 7.33 12 6.5 12zm3-4C8.67 8 8 7.33 8 6.5S8.67 5 9.5 5s1.5.67 1.5 1.5S10.33 8 9.5 8zm5 0c-.83 0-1.5-.67-1.5-1.5S13.67 5 14.5 5s1.5.67 1.5 1.5S15.33 8 14.5 8zm3 4c-.83 0-1.5-.67-1.5-1.5S16.67 9 17.5 9s1.5.67 1.5 1.5-.67 1.5-1.5 1.5z",
)
private val VibrationIcon = settingsIcon("Vibration", "M0 15h2V9H0v6zm3 2h2V7H3v10zm19-8v6h2V9h-2zm-3 8h2V7h-2v10zM16.5 3h-9C6.67 3 6 3.67 6 4.5v15c0 .83.67 1.5 1.5 1.5h9c.83 0 1.5-.67 1.5-1.5v-15c0-.83-.67-1.5-1.5-1.5zM16 19H8V5h8v14z")
private val DocumentIcon = settingsIcon("Document", "M14,2L6,2c-1.1,0 -1.99,0.9 -1.99,2L4,20c0,1.1 0.89,2 1.99,2L18,22c1.1,0 2,-0.9 2,-2L20,8l-6,-6zM16,18L8,18v-2h8v2zM16,14L8,14v-2h8v2zM13,9L13,3.5L18.5,9L13,9z")

/** [path] from its storage volume's root, "Pictures/Memes": every folder on the phone starts with the same few segments. */
internal fun storageRelative(path: String): String = path.replace(STORAGE_ROOT, "").ifEmpty { path }

private val STORAGE_ROOT = Regex("^/(sdcard|storage/emulated/\\d+|storage/[^/]+)/")

/**
 * Settings on the open Fold: the list beside the page of the entry picked, or of the thresholds before one is. A touch on
 * that first page picks its entry, so closing the Fold then keeps the page on screen.
 */
@Composable
internal fun SettingsFold(
    state: ReviewState,
    daily: DailyScan?,
    onToggleFold: () -> Unit,
    onOpen: (Screen) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    detail: @Composable (Screen) -> Unit,
) {
    val page = if (state.screen == Screen.Settings) Screen.Thresholds else state.screen
    val selected = page.settingsEntry ?: SettingsEntry.THRESHOLDS
    val saveable = rememberSaveableStateHolder()
    val untouched by rememberUpdatedState(state.screen == Screen.Settings)
    val latestOnOpen by rememberUpdatedState(onOpen)
    FoldSplit(
        folded = state.panelFolded,
        onToggleFold = onToggleFold,
        panelHeader = { Text(stringResource(R.string.nav_settings), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, maxLines = 1) },
        panelRows = { folded, openAlpha -> SettingsPanelRows(state, daily, selected, folded, openAlpha, onOpen) },
        modifier = modifier,
    ) {
        Column(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (untouched) latestOnOpen(Screen.Thresholds)
                }
            },
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                // The licenses are a step below "About", the only page with somewhere to go back to beside the list.
                if (page == Screen.Licenses) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                Text(settingsTitle(page), Modifier.weight(1f).padding(horizontal = 12.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            }
            saveable.SaveableStateProvider(page.toString()) { detail(page) }
        }
    }
}
