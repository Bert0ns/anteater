// The pages of the Settings entries that have no file of their own (docs/design.md §8). SettingsScreen.kt lists them.
package io.github.bert0ns.anteater.ui

import android.os.Build
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.pipeline.DailyScan
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.trash.TrashRetention

@Composable
internal fun ExcludedFoldersPage(folders: List<String>, onRemove: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize()) {
        if (folders.isEmpty()) {
            item { ListItem(headlineContent = { Text(stringResource(R.string.settings_no_excluded_folders)) }) }
        }
        items(folders, key = { it }) { folder ->
            ListItem(
                headlineContent = { Text(storageRelative(folder)) },
                trailingContent = {
                    IconButton({ onRemove(folder) }) { Icon(Icons.Default.Close, stringResource(R.string.remove)) }
                },
            )
        }
    }
}

@Composable
internal fun HiddenFoldersPage(state: ReviewState, onChange: (String, Boolean) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize()) {
        item { PageNote(stringResource(R.string.settings_hidden_folders_hint)) }
        items(state.hiddenFolders, key = { it.id }) { rule ->
            val label = hiddenRuleName(rule.id) ?: return@items
            val hidden = rule.id !in state.shownHiddenFolders
            ListItem(
                headlineContent = { Text(stringResource(label)) },
                supportingContent = { Text(mediaTotal(R.plurals.files_count, MediaTotal(rule.count, rule.bytes))) },
                trailingContent = { Switch(hidden, null) },
                modifier = Modifier.toggleable(hidden, role = Role.Switch) { onChange(rule.id, it) },
            )
        }
    }
}

private fun hiddenRuleName(id: String): Int? = when (id) {
    "whatsapp_databases" -> R.string.hidden_rule_whatsapp_databases
    "whatsapp_backups" -> R.string.hidden_rule_whatsapp_backups
    "whatsapp_sticker_backups" -> R.string.hidden_rule_whatsapp_sticker_backups
    "dot_folders" -> R.string.hidden_rule_dot_folders
    else -> null
}

/**
 * The daily scan and, each with a switch of its own, the images and the videos it takes (docs/design.md §4). A tap on its
 * window picks the time and whether it waits for the charger.
 */
@Composable
internal fun DailyScanPage(daily: DailyScan?, imagesAtNight: Boolean, videosAtNight: Boolean, actions: SettingsActions, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var picking by rememberSaveable { mutableStateOf(false) }
    // Off, the sheet starts from the time picked last.
    val at = daily?.at ?: (context.applicationContext as AnteaterApp).dailyScan.at
    val charging = daily?.charging ?: (context.applicationContext as AnteaterApp).dailyScan.charging
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.margin)) {
        Card {
            val window = if (daily == null) {
                stringResource(R.string.scan_daily_off)
            } else {
                stringResource(
                    if (daily.charging) R.string.scan_daily_window_short_charging else R.string.scan_daily_window_short,
                    scheduledTime(daily.at),
                    scheduledTime(daily.at.plus(Indexing.DAILY_WINDOW)),
                )
            }
            val change = stringResource(R.string.daily_scan_change_time)
            ListItem(
                headlineContent = { Text(stringResource(R.string.daily_scan)) },
                modifier = Modifier.toggleable(daily != null, role = Role.Switch, onValueChange = actions.onDaily),
                trailingContent = { Switch(daily != null, null) },
                colors = cardColors(),
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            ListItem(
                headlineContent = { Text(window) },
                supportingContent = { Text(change) },
                modifier = Modifier.clickable(role = Role.Button) { picking = true },
                colors = cardColors(),
            )
        }
        Text(
            stringResource(R.string.daily_scan_what),
            Modifier.padding(top = 16.dp, bottom = 6.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = LocalPalette.current.muted,
        )
        Card {
            SwitchRow(R.string.daily_scan_images, R.string.daily_scan_images_hint, imagesAtNight, actions.onImagesAtNight)
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            SwitchRow(R.string.daily_scan_videos, R.string.daily_scan_videos_hint, videosAtNight, actions.onVideosAtNight)
        }
        Text(
            stringResource(R.string.daily_scan_footer),
            Modifier.padding(vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalPalette.current.muted,
        )
    }
    if (picking) {
        ScheduleTimeSheet(
            target = ScheduleTarget.DAILY,
            initialTime = at,
            initialCharging = charging,
            onDismiss = { picking = false },
            onConfirm = { time, onCharger ->
                picking = false
                actions.onChangeDaily(time, onCharger)
            },
        )
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.readableWidth().fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(LocalPalette.current.card)) { content() }
}

@Composable
private fun cardColors() = androidx.compose.material3.ListItemDefaults.colors(containerColor = LocalPalette.current.card)

@Composable
private fun SwitchRow(title: Int, hint: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(hint)) },
        trailingContent = { Switch(checked, null) },
        modifier = Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange),
        colors = cardColors(),
    )
}

@Composable
internal fun ScanStatusPage(state: ReviewState, modifier: Modifier = Modifier) {
    var showingFailedFiles by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize()) {
        state.coverage?.let { coverage -> scanStatusSection(coverage, state.lastScan, state.lastScanFailed, showingFailedFiles) { showingFailedFiles = !showingFailedFiles } }
    }
}

/** How long the trash keeps a file. A lower time that would delete files at the next scan asks first. */
@Composable
internal fun RetentionPage(days: Int, pending: RetentionChange?, actions: SettingsActions, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize().selectableGroup()) {
        items(TrashRetention.CHOICES) { choice ->
            ListItem(
                headlineContent = { Text(pluralStringResource(R.plurals.settings_trash_days, choice, choice)) },
                leadingContent = { RadioButton(choice == days, null) },
                modifier = Modifier.selectable(choice == days, role = Role.RadioButton) { actions.onRetention(choice) },
            )
        }
        item { PageNote(stringResource(R.string.settings_trash_retention_applies)) }
        item { PageNote(stringResource(R.string.settings_uninstall_warning)) }
    }
    if (pending != null) {
        AlertDialog(
            onDismissRequest = actions.onCancelRetention,
            // A setting, not a delete: the deletion comes at the next scan, and the body says so.
            title = { Text(pluralStringResource(R.plurals.settings_trash_retention_title, pending.days, pending.days)) },
            text = { Text(pluralStringResource(R.plurals.settings_trash_retention_confirm, pending.expiring, pending.expiring, pending.days)) },
            confirmButton = { TextButton(actions.onConfirmRetention, colors = destructive()) { Text(stringResource(R.string.confirm)) } },
            dismissButton = { TextButton(actions.onCancelRetention) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * "Anteater's data": the analysis data, which can be deleted, and what the app indexed and takes on the phone. A scan writes
 * the data as it goes, so deleting waits for it.
 */
@Composable
internal fun AppDataPage(embeddingCount: Int, storage: StorageUse?, scanning: Boolean, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.settings_delete_embeddings_title)) },
            text = { Text(stringResource(R.string.settings_delete_embeddings_confirm)) },
            confirmButton = {
                TextButton({
                    confirming = false
                    haptics.performHapticFeedback(Haptic.TRASH.type)
                    onDelete()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton({ confirming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    LazyColumn(modifier.fillMaxSize()) {
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_delete_embeddings)) },
                supportingContent = {
                    Column {
                        Text(
                            when {
                                scanning -> stringResource(R.string.settings_delete_embeddings_scanning)
                                embeddingCount == 0 -> stringResource(R.string.settings_no_embeddings)
                                else -> pluralStringResource(R.plurals.settings_embeddings_stored, embeddingCount, embeddingCount)
                            },
                        )
                        if (storage != null && embeddingCount > 0) Text(stringResource(R.string.settings_embeddings_size, size(storage.embeddings)))
                    }
                },
                modifier = Modifier.clickable(enabled = !scanning && embeddingCount > 0, role = Role.Button) { confirming = true },
            )
        }
        if (storage != null) {
            item { Size(R.string.settings_storage_images, mediaTotal(R.plurals.category_images, storage.images)) }
            item { Size(R.string.settings_storage_videos, mediaTotal(R.plurals.videos_count, storage.videos)) }
            item { IndexedRow(R.string.settings_storage_audio, mediaTotal(R.plurals.audio_count, storage.audio), storage.hiddenAudio) }
            item { IndexedRow(R.string.settings_storage_files, mediaTotal(R.plurals.files_count, storage.files), storage.hiddenFiles) }
            storage.app?.let { item { Size(R.string.settings_storage_app, size(it)) } }
            item { Size(R.string.settings_storage_index, stringResource(R.string.settings_storage_index_size, size(storage.index))) }
            storage.cache?.let { item { Size(R.string.settings_storage_cache, size(it)) } }
            item { Size(R.string.settings_storage_trash, size(storage.trash)) }
        }
    }
}

/** The open Fold's page of the "Language" entry, which on the phone opens Android's page at once. */
@Composable
internal fun LanguagePage(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(modifier.fillMaxSize().padding(Spacing.margin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.settings_language_hint), style = MaterialTheme.typography.bodyMedium)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Button({ openLanguageSettings(context) }, Modifier.heightIn(min = 48.dp).align(Alignment.Start)) { Text(stringResource(R.string.settings_language_open)) }
        }
    }
}

/** The open Fold's page of "Haptic feedback", which on the phone is a switch in the list. */
@Composable
internal fun HapticsPage(enabled: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_haptics)) },
            supportingContent = { Text(stringResource(R.string.settings_haptics_hint)) },
            trailingContent = { Switch(enabled, null) },
            modifier = Modifier.toggleable(enabled, role = Role.Switch, onValueChange = onChange),
        )
    }
}

internal fun themeModeLabel(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.settings_theme_system
    ThemeMode.LIGHT -> R.string.settings_theme_light
    ThemeMode.DARK -> R.string.settings_theme_dark
}

/** Theme mode (system, light, dark) and Material You dynamic colors on Android 12+. */
@Composable
internal fun AppearancePage(
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    onThemeMode: (ThemeMode) -> Unit,
    onDynamicColor: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.margin)) {
        Text(
            stringResource(R.string.settings_theme),
            Modifier.padding(top = 12.dp, bottom = 6.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = LocalPalette.current.muted,
        )
        Card {
            Column(Modifier.selectableGroup()) {
                ThemeMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    ListItem(
                        headlineContent = { Text(stringResource(themeModeLabel(mode))) },
                        leadingContent = { RadioButton(mode == themeMode, null) },
                        modifier = Modifier.selectable(mode == themeMode, role = Role.RadioButton) { onThemeMode(mode) },
                        colors = cardColors(),
                    )
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Text(
                stringResource(R.string.settings_colors),
                Modifier.padding(top = 16.dp, bottom = 6.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
                color = LocalPalette.current.muted,
            )
            Card {
                SwitchRow(
                    R.string.settings_dynamic_color,
                    R.string.settings_dynamic_color_hint,
                    dynamicColor,
                    onDynamicColor,
                )
            }
        }
    }
}

@Composable
internal fun AboutPage(onLicenses: () -> Unit, modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    val websiteUrl = stringResource(R.string.settings_website_url)
    val privacyUrl = stringResource(R.string.settings_privacy_url)
    val sourceUrl = stringResource(R.string.settings_source_url)
    LazyColumn(modifier.fillMaxWidth()) {
        item { ListItem(headlineContent = { Text(stringResource(R.string.settings_version, appVersion())) }) }
        for ((title, url) in listOf(R.string.settings_website to websiteUrl, R.string.settings_privacy to privacyUrl, R.string.settings_source to sourceUrl)) {
            item {
                ListItem(
                    headlineContent = { Text(stringResource(title)) },
                    supportingContent = { Text(url) },
                    modifier = Modifier.clickable(role = Role.Button) { uriHandler.openUri(url) },
                )
            }
        }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_licenses)) },
                modifier = Modifier.clickable(role = Role.Button) { onLicenses() },
            )
        }
    }
}

@Composable
private fun PageNote(text: String) = Text(
    text,
    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun Size(label: Int, size: String) = ListItem(headlineContent = { Text(stringResource(label)) }, supportingContent = { Text(size) })

/** An "Indexed" row, which says how many of its files sit in hidden app folders when any does. */
@Composable
private fun IndexedRow(label: Int, total: String, hidden: Int) = ListItem(
    headlineContent = { Text(stringResource(label)) },
    supportingContent = {
        Column {
            Text(total)
            if (hidden > 0) Text(pluralStringResource(R.plurals.settings_storage_files_hidden, hidden, hidden))
        }
    },
)

@Composable
private fun mediaTotal(count: Int, total: MediaTotal) = stringResource(R.string.scan_joined, pluralStringResource(count, total.count, total.count), size(total.bytes))

@Composable
private fun size(bytes: Long) = Formatter.formatShortFileSize(LocalContext.current, bytes)
