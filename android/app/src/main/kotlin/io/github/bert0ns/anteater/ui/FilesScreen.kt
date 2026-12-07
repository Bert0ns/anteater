// The Files tab of Clean and "Largest files" (docs/design.md §6.7, §8): every file not reviewed, largest first, as rows.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.review.FILE_PAGE_SIZE
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.FileItem
import kotlinx.coroutines.launch
import java.io.File

/**
 * The Files tab, under "Scan now": the space "Largest files" can free, then its row with the count and the size, which opens
 * the list. Only the categories with a file detector would follow, and none has one yet. Until a scan has recorded a file, it
 * says files appear after the next scan.
 */
@Composable
fun FilesTab(summary: Map<FileKind, FileCount>, indexed: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize()) {
        if (!indexed) {
            item { Text(stringResource(R.string.files_after_scan), Modifier.padding(16.dp)) }
            return@LazyColumn
        }
        val count = summary.values.sumOf { it.count }
        val bytes = summary.values.sumOf { it.bytes }
        if (bytes > 0) {
            item {
                Text(
                    stringResource(R.string.freeable_total, Formatter.formatShortFileSize(LocalContext.current, bytes)),
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        item {
            val canOpen = count > 0
            ListItem(
                headlineContent = { Text(stringResource(R.string.files_largest)) },
                supportingContent = {
                    val counted = pluralStringResource(R.plurals.files_count, count, count)
                    Text(if (canOpen) stringResource(R.string.scan_joined, counted, Formatter.formatShortFileSize(LocalContext.current, bytes)) else counted)
                },
                // Greyed out like a category with nothing to open.
                modifier = Modifier.clickable(enabled = canOpen, onClick = onOpen).alpha(if (canOpen) 1f else 0.5f),
            )
            HorizontalDivider()
        }
    }
}

/**
 * "Largest files": single-choice chips by kind, then rows with the kind's icon, the name, the folder and the size, largest
 * first, [FILE_PAGE_SIZE] a page. Nothing is selected for the user, a tap selects, and a long press does nothing until the
 * full size view of a file ships. The main button trashes the selection and says what it holds; "Keep" marks it kept.
 */
@Composable
fun FilesScreen(
    files: List<FileItem>,
    summary: Map<FileKind, FileCount>,
    kind: FileKind?,
    page: Int,
    selected: Set<String>,
    onKind: (FileKind?) -> Unit,
    onPage: (Int) -> Unit,
    onToggle: (String) -> Unit,
    /** Gets the selection the user saw, so an apply is of what they confirmed: trashed, or kept. */
    onApply: (paths: Set<String>, trash: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Shown right above the buttons, which a snackbar at the bottom of the screen would cover. */
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    /** A change is running: the list on screen is about to be replaced, so confirming it is off. */
    loading: Boolean = false,
) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val listed = if (kind == null) FileCount(summary.values.sumOf { it.count }, summary.values.sumOf { it.bytes }) else summary[kind] ?: FileCount(0, 0)
    val chosen = files.filter { it.file.path in selected }
    Column(modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (listed.count == 0) {
                Text(stringResource(R.string.files_none_left), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    stringResource(R.string.scan_joined, pluralStringResource(R.plurals.files_count, listed.count, listed.count), Formatter.formatShortFileSize(context, listed.bytes)),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(stringResource(R.string.files_hint), style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in listOf(null) + FileKind.entries) {
                FilterChip(option == kind, {
                    if (option != kind) {
                        onKind(option)
                        scope.launch { list.scrollToItem(0) }
                    }
                }, { Text(kindName(option)) })
            }
        }
        LazyColumn(Modifier.weight(1f), list) {
            val paged = listed.count > FILE_PAGE_SIZE
            // A new page starts at its top.
            val goTo: (Int) -> Unit = {
                onPage(it)
                scope.launch { list.scrollToItem(0) }
            }
            if (paged) item(key = "pages-top") { PageControls(page, listed.count, goTo, FILE_PAGE_SIZE) }
            items(files, key = { it.file.path }) { item ->
                FileRow(item, item.file.path in selected) {
                    haptics.performHapticFeedback(Haptic.TICK.type)
                    onToggle(item.file.path)
                }
            }
            if (paged) item(key = "pages-bottom") { PageControls(page, listed.count, goTo, FILE_PAGE_SIZE) }
        }
        AppSnackbarHost(snackbar)
        if (chosen.isNotEmpty()) {
            val paths = chosen.mapTo(HashSet()) { it.file.path }
            val size = Formatter.formatShortFileSize(context, chosen.sumOf { it.file.size }).replace(' ', '\u00A0')
            Buttons(Modifier.fillMaxWidth().padding(16.dp)) {
                Button(onClick = {
                    haptics.performHapticFeedback(Haptic.TRASH.type)
                    onApply(paths, true)
                }, enabled = !loading) { Text(pluralStringResource(R.plurals.files_trash, chosen.size, chosen.size, size)) }
                OutlinedButton(onClick = {
                    haptics.performHapticFeedback(Haptic.KEEP.type)
                    onApply(paths, false)
                }, enabled = !loading) { Text(stringResource(R.string.videos_keep)) }
            }
        }
    }
}

/** A row of "Largest files": the kind's icon, the name, the folder and the size. A tap selects it. */
@Composable
private fun FileRow(item: FileItem, selected: Boolean, onToggle: () -> Unit) {
    val file = File(item.file.path)
    ListItem(
        headlineContent = { Text(file.name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis) },
        // The folder from the volume's root, as Settings shows folders.
        supportingContent = { Text(storageRelative("${file.parent}/").trimEnd('/'), maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
        leadingContent = { Icon(painterResource(item.kind.icon), null) },
        trailingContent = {
            // The check says it is selected without the colour alone.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Formatter.formatShortFileSize(LocalContext.current, item.file.size))
                if (selected) SelectedCheck()
            }
        },
        colors = if (selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
        modifier = Modifier.toggleable(selected, role = Role.Checkbox, onValueChange = { onToggle() }),
    )
}

/** The chip's name of a kind, "All" for null. */
@Composable
private fun kindName(kind: FileKind?): String = stringResource(
    when (kind) {
        null -> R.string.file_kind_all
        FileKind.DOCUMENT -> R.string.file_kind_document
        FileKind.ARCHIVE -> R.string.file_kind_archive
        FileKind.APK -> R.string.file_kind_apk
        FileKind.AUDIO -> R.string.file_kind_audio
        FileKind.OTHER -> R.string.file_kind_other
    },
)
