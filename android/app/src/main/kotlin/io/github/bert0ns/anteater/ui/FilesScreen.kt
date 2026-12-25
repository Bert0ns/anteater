// The Files tab of Clean (docs/design.md §6.7, §8), and "Open with" for a file at full size.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.FILE_PAGE_SIZE
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.FileItem
import kotlinx.coroutines.launch
import java.io.File

/**
 * The Files tab, under "Scan now": the space "Largest files" can free, then its row with the count and the size, which opens
 * the list, then the categories that have a file detector. Until a scan has recorded a file, it
 * says files appear after the next scan. The row of "Organize Downloads" comes last, scan or not, since that screen reads the
 * disk itself.
 */
@Composable
fun FilesTab(
    summary: Map<FileKind, FileCount>,
    indexed: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    categories: List<CategorySummary> = emptyList(),
    onOpenCategory: (Category) -> Unit = {},
    onOpenOrganizeDownloads: () -> Unit = {},
) {
    ListTab(
        indexed,
        R.string.files_after_scan,
        R.string.files_largest,
        R.plurals.files_count,
        summary.values.total(),
        onOpen,
        modifier,
        footer = {
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.organize_downloads)) },
                    supportingContent = { Text(stringResource(R.string.settings_organize_downloads_hint)) },
                    modifier = Modifier.clickable(onClick = onOpenOrganizeDownloads),
                )
            }
        },
    ) {
        categoryRows(categories, MediaType.FILE, R.plurals.files_count, onOpenCategory)
    }
}

/** The rows of the Files or the Audio tab's categories: the name, the count and the size. */
internal fun LazyListScope.categoryRows(categories: List<CategorySummary>, mediaType: MediaType, @PluralsRes counted: Int, onOpen: (Category) -> Unit) {
    items(categories, key = { it.category }) { category ->
        TabRow(categoryName(category.category, mediaType), counted, category.count, category.bytes) { onOpen(category.category) }
    }
}

/** What the Files and Audio tabs share: the sentence until anything is [indexed], the space the largest list can free, and its row. [footer] shows either way. */
@Composable
internal fun ListTab(
    indexed: Boolean,
    @StringRes beforeScan: Int,
    @StringRes largest: Int,
    @PluralsRes counted: Int,
    total: FileCount,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    footer: LazyListScope.() -> Unit = {},
    categories: LazyListScope.() -> Unit = {},
) {
    LazyColumn(modifier.fillMaxSize()) {
        if (indexed) {
            if (total.bytes > 0) {
                item {
                    Text(
                        stringResource(R.string.freeable_total, Formatter.formatShortFileSize(LocalContext.current, total.bytes)),
                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
            item { TabRow(stringResource(largest), counted, total.count, total.bytes, onOpen) }
            categories()
        } else {
            item { Text(stringResource(beforeScan), Modifier.padding(16.dp)) }
        }
        footer()
    }
}

internal fun Collection<FileCount>.total() = FileCount(sumOf { it.count }, sumOf { it.bytes })

/** A row of the Files or the Audio tab: a list of files with its count and size, greyed out when there is nothing to open. */
@Composable
private fun TabRow(title: String, @PluralsRes counted: Int, count: Int, bytes: Long, onOpen: () -> Unit) {
    val canOpen = count > 0
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            val files = pluralStringResource(counted, count, count)
            Text(if (canOpen) stringResource(R.string.scan_joined, files, Formatter.formatShortFileSize(LocalContext.current, bytes)) else files)
        },
        modifier = Modifier.clickable(enabled = canOpen, onClick = onOpen).alpha(if (canOpen) 1f else 0.5f),
    )
    HorizontalDivider()
}

/** A toast says so when the file cannot be opened. A tap while the file is being prepared does nothing. */
@Composable
internal fun OpenWithButton(path: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.open_with_failed)
    Button({
        if (!opening) {
            opening = true
            scope.launch {
                try {
                    if (!openWith(context, path)) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
                } finally {
                    opening = false
                }
            }
        }
    }) { Text(stringResource(R.string.open_with)) }
}
