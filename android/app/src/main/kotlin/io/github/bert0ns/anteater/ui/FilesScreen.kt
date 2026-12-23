// The Files tab of Clean and "Largest files" (docs/design.md §6.7, §8): every file not reviewed, largest first, as rows.
// "Largest audio" (AudioScreen.kt) is built from the same parts.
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

/**
 * "Largest files": single-choice chips by kind, then rows with the kind's icon, the name, the folder and the size, largest
 * first, [FILE_PAGE_SIZE] a page. See [FileListScreen] for what a tap, a long press and the buttons do.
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
    onExcludeFolder: (MediaRef) -> Unit,
    modifier: Modifier = Modifier,
    /** Shown right above the buttons, which a snackbar at the bottom of the screen would cover. */
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    /** A change is running: the list on screen is about to be replaced, so confirming it is off. */
    loading: Boolean = false,
) {
    FileListScreen(
        files,
        view = { FileView(it.file.path, it.file, it.kind) },
        listed = if (kind == null) summary.values.total() else summary[kind] ?: FileCount(0, 0),
        counted = R.plurals.files_count,
        noneLeft = R.string.files_none_left,
        chips = { toTop ->
            Choices(listOf(null) + FileKind.entries, kind, { kindName(it) }) {
                onKind(it)
                toTop()
            }
        },
        page = page,
        selected = selected,
        onPage = onPage,
        onToggle = onToggle,
        onApply = onApply,
        onExcludeFolder = onExcludeFolder,
        modifier = modifier,
        snackbar = snackbar,
        loading = loading,
    ) { item, isSelected, toggle, hold -> FileRow(item, isSelected, onToggle = toggle, onHold = hold) }
}

/** Single-choice filter chips in one scrolling row. The chip already on does nothing. */
@Composable
internal fun <T> Choices(options: List<T>, selected: T, name: @Composable (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in options) {
            FilterChip(option == selected, { if (option != selected) onSelect(option) }, { Text(name(option)) })
        }
    }
}

/** The full size view of a list, shaped as [FileFullSize], so a list with a view of its own can give it. */
internal typealias FullSizeFiles = @Composable (
    files: List<FileView>,
    start: String,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClose: () -> Unit,
    actions: @Composable ColumnScope.(FileView) -> Unit,
) -> Unit

/**
 * The list "Largest files" and "Largest audio" share: the count and size of what is [listed], the [chips], then a page of rows,
 * under a heading where [heading] changes. Nothing is selected for the user, a tap selects, and a long press opens the file at
 * full size, with "Open with" (not for an APK) and the button that excludes its folder. The main button trashes the selection
 * and says what it holds; "Keep" marks it kept.
 */
@Composable
internal fun <T> FileListScreen(
    items: List<T>,
    view: (T) -> FileView,
    listed: FileCount,
    @PluralsRes counted: Int,
    @StringRes noneLeft: Int,
    chips: @Composable (toTop: () -> Unit) -> Unit,
    page: Int,
    selected: Set<String>,
    onPage: (Int) -> Unit,
    onToggle: (String) -> Unit,
    onApply: (paths: Set<String>, trash: Boolean) -> Unit,
    onExcludeFolder: (MediaRef) -> Unit,
    modifier: Modifier,
    snackbar: SnackbarHostState,
    loading: Boolean,
    /** The list starts again from its top when this changes. */
    order: Any = Unit,
    heading: (T) -> String? = { null },
    /** Shown above the buttons, such as a player. */
    aboveButtons: @Composable () -> Unit = {},
    /** Called with the selection before it goes to the trash, so whatever holds one of those files can let it go. */
    beforeTrash: (Set<String>) -> Unit = {},
    /** Called with the file whose full size view opens. */
    onOpenFullSize: (String) -> Unit = {},
    fullSizeView: FullSizeFiles = { files, start, marked, onMark, close, actions -> FileFullSize(files, start, marked, onMark, close, actions) },
    row: @Composable (item: T, selected: Boolean, onToggle: () -> Unit, onHold: () -> Unit) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val list = rememberSaveable(order, saver = LazyListState.Saver) { LazyListState() }
    val scope = rememberCoroutineScope()
    // The files of the page, in the order of the rows.
    val views = items.map(view)
    val chosen = views.filter { it.path in selected }
    var fullSize by remember { mutableStateOf<String?>(null) }
    val toggle: (String) -> Unit = {
        haptics.performHapticFeedback(Haptic.TICK.type)
        onToggle(it)
    }
    Column(modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (listed.count == 0) {
                Text(stringResource(noneLeft), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    stringResource(R.string.scan_joined, pluralStringResource(counted, listed.count, listed.count), Formatter.formatShortFileSize(context, listed.bytes)),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(stringResource(R.string.files_hint), style = MaterialTheme.typography.bodySmall)
            }
        }
        chips { scope.launch { list.scrollToItem(0) } }
        LazyColumn(Modifier.weight(1f), list) {
            val paged = listed.count > FILE_PAGE_SIZE
            // A new page starts at its top.
            val goTo: (Int) -> Unit = {
                onPage(it)
                scope.launch { list.scrollToItem(0) }
            }
            if (paged) item(key = "pages-top") { PageControls(page, listed.count, goTo, FILE_PAGE_SIZE) }
            var under: String? = null
            for ((index, item) in items.withIndex()) {
                val title = heading(item)
                if (title != null && title != under) {
                    under = title
                    item(key = "heading-$title") {
                        Text(title, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                val path = views[index].path
                val hold = {
                    onOpenFullSize(path)
                    fullSize = path
                }
                item(key = path) { row(item, path in selected, { toggle(path) }, hold) }
            }
            if (paged) item(key = "pages-bottom") { PageControls(page, listed.count, goTo, FILE_PAGE_SIZE) }
        }
        AppSnackbarHost(snackbar)
        aboveButtons()
        if (chosen.isNotEmpty()) {
            val paths = chosen.mapTo(HashSet()) { it.path }
            val size = Formatter.formatShortFileSize(context, chosen.sumOf { it.original.size }).replace(' ', '\u00A0')
            Buttons(Modifier.fillMaxWidth().padding(16.dp)) {
                Button(onClick = {
                    haptics.performHapticFeedback(Haptic.TRASH.type)
                    beforeTrash(paths)
                    onApply(paths, true)
                }, enabled = !loading) { Text(pluralStringResource(R.plurals.files_trash, chosen.size, chosen.size, size)) }
                OutlinedButton(onClick = {
                    haptics.performHapticFeedback(Haptic.KEEP.type)
                    onApply(paths, false)
                }, enabled = !loading) { Text(stringResource(R.string.videos_keep)) }
            }
        }
    }
    // A keep, a trash or an exclusion can take the file off the list while it is open.
    LaunchedEffect(items, fullSize) {
        if (fullSize != null && views.none { it.path == fullSize }) fullSize = null
    }
    fullSize?.let { start ->
        fullSizeView(views, start, selected, toggle, { fullSize = null }) { file ->
            // The app has no right to install packages.
            if (file.kind != FileKind.APK) OpenWithButton(file.path)
            TextButton(
                onClick = {
                    fullSize = null
                    haptics.performHapticFeedback(Haptic.KEEP.type)
                    onExcludeFolder(file.original)
                },
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
            ) { Text(stringResource(R.string.exclude_folder)) }
        }
    }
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

/** A row of "Largest files", of "Largest audio" or of a file or audio category: the file's icon, the name, the folder, the size and the category's reason. A tap selects it, and a hold opens it. */
@Composable
internal fun FileRow(item: FileItem, selected: Boolean, reason: String? = null, onToggle: () -> Unit, onHold: () -> Unit) {
    val file = File(item.file.path)
    val toggle = stringResource(if (selected) R.string.action_deselect else R.string.action_select)
    val open = stringResource(R.string.action_open_full_size)
    ListItem(
        headlineContent = { Text(file.name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis) },
        // The folder from the volume's root, as Settings shows folders.
        supportingContent = {
            val folder = storageRelative("${file.parent}/").trimEnd('/')
            // One text, so the reason wraps under the folder and a screen reader says both.
            Text(if (reason == null) folder else "$folder\n$reason", maxLines = if (reason == null) 1 else 3, overflow = TextOverflow.MiddleEllipsis)
        },
        leadingContent = { Icon(painterResource(iconOf(item.file)), null) },
        trailingContent = {
            // The check says it is selected without the colour alone.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Formatter.formatShortFileSize(LocalContext.current, item.file.size))
                if (selected) SelectedCheck()
            }
        },
        colors = if (selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
        modifier = Modifier
            .combinedClickable(onClick = onToggle, onClickLabel = toggle, onLongClick = onHold, onLongClickLabel = open)
            .semantics {
                role = Role.Checkbox
                toggleableState = ToggleableState(selected)
                customActions = listOf(
                    CustomAccessibilityAction(open) {
                        onHold()
                        true
                    },
                )
            },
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
        FileKind.OTHER -> R.string.file_kind_other
    },
)
