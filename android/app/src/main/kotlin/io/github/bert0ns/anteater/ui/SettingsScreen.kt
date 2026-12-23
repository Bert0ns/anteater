package io.github.bert0ns.anteater.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.folders.HiddenFolderSummary
import io.github.bert0ns.anteater.pipeline.Coverage
import io.github.bert0ns.anteater.pipeline.ScanReport
import io.github.bert0ns.anteater.trash.TrashRetention

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    onOpenStorageMap: () -> Unit = {},
    onOpenOrganizeDownloads: () -> Unit = {},
    onOpenThresholds: () -> Unit = {},
    onOpenSpaceFreed: () -> Unit = {},
    /** All the space freed so far, null until the history is read. */
    spaceFreed: Long? = null,
    onOpenLicenses: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    retentionDays: Int = TrashRetention.DEFAULT_DAYS,
    onRetentionChange: (Int) -> Unit = {},
    pendingRetention: RetentionChange? = null,
    onConfirmRetention: () -> Unit = {},
    onCancelRetention: () -> Unit = {},
    excludedFolders: List<String> = emptyList(),
    onRemoveExcludedFolder: (String) -> Unit = {},
    hiddenFolders: List<HiddenFolderSummary> = emptyList(),
    shownHiddenFolders: Set<String> = emptySet(),
    onHiddenFolderChange: (String, Boolean) -> Unit = { _, _ -> },
    embeddingCount: Int = 0,
    storage: StorageUse? = null,
    /** A scan writes embeddings as it goes: deleting them under it would leave the images it already did without results. */
    scanning: Boolean = false,
    onDeleteEmbeddings: () -> Unit = {},
    hapticsEnabled: Boolean = true,
    onHapticsChange: (Boolean) -> Unit = {},
    /** Whether the daily scan is on: its request exists (docs/design.md §4). */
    dailyScan: Boolean = true,
    onDailyScanChange: (Boolean) -> Unit = {},
    imagesAtNight: Boolean = true,
    onImagesAtNightChange: (Boolean) -> Unit = {},
    videosAtNight: Boolean = true,
    onVideosAtNightChange: (Boolean) -> Unit = {},
    coverage: List<Coverage>? = null,
    lastScan: ScanReport? = null,
    lastScanFailed: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    @Suppress("DEPRECATION")
    val version = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }
    val websiteUrl = stringResource(R.string.settings_website_url)
    val privacyUrl = stringResource(R.string.settings_privacy_url)
    val sourceUrl = stringResource(R.string.settings_source_url)
    var choosingRetention by remember { mutableStateOf(false) }
    var confirmingEmbeddings by remember { mutableStateOf(false) }
    var showingFailedFiles by remember { mutableStateOf(false) }

    if (confirmingEmbeddings) {
        AlertDialog(
            onDismissRequest = { confirmingEmbeddings = false },
            title = { Text(stringResource(R.string.settings_delete_embeddings_title)) },
            text = { Text(stringResource(R.string.settings_delete_embeddings_confirm)) },
            confirmButton = {
                TextButton({
                    confirmingEmbeddings = false
                    haptics.performHapticFeedback(Haptic.TRASH.type)
                    onDeleteEmbeddings()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton({ confirmingEmbeddings = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (pendingRetention != null) {
        AlertDialog(
            onDismissRequest = onCancelRetention,
            // A setting, not a delete: the deletion comes at the next scan, and the body says so.
            title = { Text(pluralStringResource(R.plurals.settings_trash_retention_title, pendingRetention.days, pendingRetention.days)) },
            text = {
                Text(
                    pluralStringResource(
                        R.plurals.settings_trash_retention_confirm,
                        pendingRetention.expiring,
                        pendingRetention.expiring,
                        pendingRetention.days,
                    ),
                )
            },
            confirmButton = { TextButton(onConfirmRetention, colors = destructive()) { Text(stringResource(R.string.confirm)) } },
            dismissButton = { TextButton(onCancelRetention) { Text(stringResource(R.string.cancel)) } },
        )
    }

    LazyColumn(modifier.fillMaxSize()) {
        // What the user changes first, then what the app reports, then About.
        // First, so a user with a problem finds it without scrolling.
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.diagnostics)) },
                supportingContent = { Text(stringResource(R.string.settings_diagnostics_hint)) },
                modifier = Modifier.clickable { onOpenDiagnostics() },
            )
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { SectionTitle(R.string.trash) }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_trash_retention)) },
                supportingContent = {
                    Box {
                        Column {
                            Text(pluralStringResource(R.plurals.settings_trash_days, retentionDays, retentionDays))
                            Text(stringResource(R.string.settings_trash_retention_applies))
                            Text(stringResource(R.string.settings_uninstall_warning))
                        }
                        DropdownMenu(choosingRetention, { choosingRetention = false }) {
                            for (days in TrashRetention.CHOICES) {
                                DropdownMenuItem(
                                    text = { Text(pluralStringResource(R.plurals.settings_trash_days, days, days)) },
                                    leadingIcon = { if (days == retentionDays) Icon(Icons.Default.Check, null) },
                                    onClick = {
                                        choosingRetention = false
                                        onRetentionChange(days)
                                    },
                                    // The check is for the eye, this is for a screen reader.
                                    modifier = Modifier.semantics { selected = days == retentionDays },
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.clickable { choosingRetention = true },
            )
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { SectionTitle(R.string.settings_excluded_folders) }
        if (excludedFolders.isEmpty()) {
            item { ListItem(headlineContent = { Text(stringResource(R.string.settings_no_excluded_folders)) }) }
        }
        items(excludedFolders, key = { it }) { folder ->
            ListItem(
                headlineContent = { Text(storageRelative(folder)) },
                trailingContent = {
                    IconButton({ onRemoveExcludedFolder(folder) }) {
                        Icon(Icons.Default.Close, stringResource(R.string.remove))
                    }
                },
            )
        }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.storage_map)) },
                supportingContent = { Text(stringResource(R.string.settings_storage_map_hint)) },
                modifier = Modifier.clickable { onOpenStorageMap() },
            )
        }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.organize_downloads)) },
                supportingContent = { Text(stringResource(R.string.settings_organize_downloads_hint)) },
                modifier = Modifier.clickable { onOpenOrganizeDownloads() },
            )
        }
        if (hiddenFolders.isNotEmpty()) {
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { SectionTitle(R.string.settings_hidden_folders) }
            item {
                Text(
                    stringResource(R.string.settings_hidden_folders_hint),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(hiddenFolders, key = { it.id }) { rule ->
                val label = hiddenRuleName(rule.id) ?: return@items
                val hidden = rule.id !in shownHiddenFolders
                ListItem(
                    headlineContent = { Text(stringResource(label)) },
                    supportingContent = { Text(mediaTotal(R.plurals.files_count, MediaTotal(rule.count, rule.bytes))) },
                    trailingContent = { Switch(hidden, null) },
                    modifier = Modifier.toggleable(hidden, role = Role.Switch) { onHiddenFolderChange(rule.id, it) },
                )
            }
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_thresholds)) },
                modifier = Modifier.clickable { onOpenThresholds() },
            )
        }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_haptics)) },
                supportingContent = { Text(stringResource(R.string.settings_haptics_hint)) },
                trailingContent = { Switch(hapticsEnabled, null) },
                modifier = Modifier.toggleable(hapticsEnabled, role = Role.Switch, onValueChange = onHapticsChange),
            )
        }
        // The daily scan, and its image and video parts, each turned off on its own (docs/design.md §4).
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.daily_scan)) },
                supportingContent = { Text(stringResource(R.string.settings_daily_scan_hint)) },
                trailingContent = { Switch(dailyScan, null) },
                modifier = Modifier.toggleable(dailyScan, role = Role.Switch, onValueChange = onDailyScanChange),
            )
        }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_images_at_night)) },
                supportingContent = { Text(stringResource(R.string.settings_images_at_night_hint)) },
                trailingContent = { Switch(imagesAtNight, null) },
                modifier = Modifier.toggleable(imagesAtNight, role = Role.Switch, onValueChange = onImagesAtNightChange),
            )
        }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_videos_at_night)) },
                supportingContent = { Text(stringResource(R.string.settings_videos_at_night_hint)) },
                trailingContent = { Switch(videosAtNight, null) },
                modifier = Modifier.toggleable(videosAtNight, role = Role.Switch, onValueChange = onVideosAtNightChange),
            )
        }
        // The app's language page exists from Android 13, where the system picks the language per app.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_language)) },
                    modifier = Modifier.clickable {
                        context.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    },
                )
            }
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        // One heading for what the app reports about itself: the scans, the space it takes and the data it keeps.
        item { SectionTitle(R.string.settings_details) }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.space_freed)) },
                supportingContent = spaceFreed?.let { { Text(if (it > 0) stringResource(R.string.settings_space_freed_total, size(it)) else stringResource(R.string.space_freed_none)) } },
                modifier = Modifier.clickable { onOpenSpaceFreed() },
            )
        }
        if (coverage != null) scanStatusSection(coverage, lastScan, lastScanFailed, showingFailedFiles) { showingFailedFiles = !showingFailedFiles }
        // Next to the steps, which say how much of it the scan has made.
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
                        if (storage != null && embeddingCount > 0) {
                            Text(stringResource(R.string.settings_embeddings_size, size(storage.embeddings)))
                        }
                    }
                },
                modifier = Modifier.clickable(enabled = !scanning && embeddingCount > 0) { confirmingEmbeddings = true },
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
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item { SectionTitle(R.string.settings_about) }
        item { ListItem(headlineContent = { Text(stringResource(R.string.settings_version, version ?: "")) }) }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_website)) },
                supportingContent = { Text(websiteUrl) },
                modifier = Modifier.clickable { uriHandler.openUri(websiteUrl) },
            )
        }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_privacy)) },
                supportingContent = { Text(privacyUrl) },
                modifier = Modifier.clickable { uriHandler.openUri(privacyUrl) },
            )
        }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_source)) },
                supportingContent = { Text(sourceUrl) },
                modifier = Modifier.clickable { uriHandler.openUri(sourceUrl) },
            )
        }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_licenses)) },
                modifier = Modifier.clickable { onOpenLicenses() },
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

@Composable
private fun SectionTitle(title: Int) = Text(
    text = stringResource(title),
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 8.dp),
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

/** [path] from its storage volume's root, "Pictures/Memes": every folder on the phone starts with the same few segments. */
internal fun storageRelative(path: String): String = path.replace(STORAGE_ROOT, "").ifEmpty { path }

private val STORAGE_ROOT = Regex("^/(sdcard|storage/emulated/\\d+|storage/[^/]+)/")
