// The Storage page (docs/design.md §8): every file from the largest, in four tabs, to compress, trash or keep.
package io.github.bert0ns.anteater.ui

import android.os.Build
import android.os.Environment
import android.text.format.Formatter
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.GAIN_MAP_SDK
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.AUDIO_ORDERS
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.review.VideoItem
import io.github.bert0ns.anteater.trash.TrashRetention
import java.io.File
import java.util.Locale

/** Everything the Storage page asks for. */
data class StorageActions(
    val onOpenSettings: () -> Unit = {},
    val onFolders: () -> Unit = {},
    val onOrganizeDownloads: () -> Unit = {},
    val onTab: (StorageTab) -> Unit = {},
    val onFilter: (MediaFilter) -> Unit = {},
    val onSource: (AudioSource?) -> Unit = {},
    val onKind: (FileKind?) -> Unit = {},
    val onOrder: (ReviewOrder) -> Unit = {},
    val onPage: (Int) -> Unit = {},
    val onToggle: (String) -> Unit = {},
    val onSelectPage: () -> Unit = {},
    val onClearSelection: () -> Unit = {},
    /** Gets the selection the user saw, so what is applied is what they confirmed: trashed, or kept. */
    val onApply: (paths: Set<String>, trash: Boolean) -> Unit = { _, _ -> },
    /** The whole selection, for the compare page, which says what stays of it and why. */
    val onCompress: (StorageTab, Set<String>) -> Unit = { _, _ -> },
    val onExcludeFolder: (MediaRef) -> Unit = {},
    val onFavorite: (MediaRef, Boolean) -> Unit = { _, _ -> },
    val onOpenQueue: () -> Unit = {},
    val onPause: (Long) -> Unit = {},
    val onResume: (Long) -> Unit = {},
)

/** The height of the line that replaces the header while files are selected. */
private val SELECTION_BAR_HEIGHT = 64.dp

/** Below this height the header scrolls with the files, or they would get almost none of the screen. */
private const val SHORT_WINDOW_DP = 480

@Composable
fun StorageScreen(
    state: StorageState,
    actions: StorageActions,
    modifier: Modifier = Modifier,
    /** Shown right above the actions, which a snackbar at the bottom of the screen would cover. */
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    retentionDays: Int = TrashRetention.DEFAULT_DAYS,
    /** A change is running: the list on screen is about to be replaced, so confirming it is off. */
    loading: Boolean = false,
    batches: List<Batch> = emptyList(),
    /** False while the phone is hot or in battery saver: the video tiles show the slideshow instead. */
    canPlay: Boolean = true,
    scrollToTop: Int = 0,
) {
    val haptics = LocalHapticFeedback.current
    val openFold = isOpenFold()
    val gridColumns = LocalGridColumns.current
    val selectedColumns = gridColumns.columns(openFold)
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val short = !openFold && windowHeight < SHORT_WINDOW_DP.dp
    val tab = state.tab
    val media = tab == StorageTab.PHOTOS || tab == StorageTab.VIDEOS
    val effectiveMediaColumns = selectedColumns ?: adaptiveGridColumnCount(minTile = 176.dp, minColumns = if (tab == StorageTab.PHOTOS) 3 else 2)
    val displayColumns = effectiveMediaColumns.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)
    val selecting = state.selected.isNotEmpty()
    val shown = remember(state.files, tab, state.filter, state.source, state.kind, state.order, state.shownPage, state.hearts) { state.shown }
    val dated = tab == StorageTab.AUDIO && state.order != ReviewOrder.SIZE
    var fullSize by rememberSaveable(tab) { mutableStateOf<String?>(null) }
    var askFavorites by rememberSaveable { mutableStateOf(false) }
    // Another width lays the header out anew, and one scrolled away is not measured again: its old height is not kept.
    var headerPx by rememberSaveable(LocalWindowInfo.current.containerSize.width) { mutableIntStateOf(0) }
    var organizePx by rememberSaveable { mutableIntStateOf(0) }
    // Room made for one list: another one, or another page of it, starts with none.
    var gapPx by rememberSaveable(tab, state.filter, state.source, state.kind, state.order, state.shownPage) { mutableIntStateOf(0) }
    val barPx = with(LocalDensity.current) { SELECTION_BAR_HEIGHT.roundToPx() }
    // Keep one LazyGridState across tab and filter switches so Compose reuses the grid instead of tearing it down;
    // reset to the top when the list identity changes while preserving scroll across rotation or Fold open/close.
    val listKey = remember(tab, state.filter, state.source, state.kind, state.order, state.shownPage) {
        "${tab.name}|${state.filter.name}|${state.source?.name}|${state.kind?.name}|${state.order.name}|${state.shownPage}"
    }
    val grid = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
    var lastListKey by rememberSaveable { mutableStateOf(listKey) }
    LaunchedEffect(listKey) {
        if (listKey != lastListKey) {
            grid.scrollToItem(0)
            lastListKey = listKey
        }
    }
    ScrollToTopEffect(scrollToTop) { reduced ->
        if (reduced) grid.scrollToItem(0) else grid.animateScrollToItem(0)
    }
    val externalRoot = remember { Environment.getExternalStorageDirectory() }
    val playback = rememberAudioPlayback(advance = true)
    val queue = remember(tab, shown) { if (tab == StorageTab.AUDIO) shown.map { it.file.path } else emptyList() }
    LaunchedEffect(queue) { playback.setQueue(queue) }
    // A page, source or sort change stops the file at once, not only once the new page leaves it out.
    LaunchedEffect(tab, state.source, state.order, state.shownPage) { playback.stop() }

    /**
     * Called before the first file of a selection: the header gives way to the shorter selection line, and the file at
     * [path], or the first one on screen, stays where it is under the finger.
     */
    fun keepInPlace(path: String?) {
        if (selecting) return
        val visible = grid.layoutInfo.visibleItemsInfo
        val anchor = visible.firstOrNull { it.key == path } ?: visible.firstOrNull { item -> shown.any { it.file.path == item.key } } ?: return
        val removed = (if (short) 0 else headerPx) - barPx
        // The empty first item takes the place of what left above, so there is room to scroll back into at the top: the
        // header, short windows included where it is in the list, and the row that leads to "Organize Downloads".
        val organize = if (tab == StorageTab.FILES && !openFold) organizePx else 0
        gapPx = (headerPx - barPx + organize).coerceAtLeast(0)
        grid.requestScrollToItem(anchor.index, -(anchor.offset.y + removed))
    }

    val toggle: (String) -> Unit = { path ->
        haptics.performHapticFeedback(Haptic.TICK.type)
        keepInPlace(path)
        actions.onToggle(path)
    }
    val open: (String) -> Unit = { path ->
        playback.stop()
        fullSize = path
    }
    val selectPage = {
        haptics.performHapticFeedback(Haptic.TICK.type)
        keepInPlace(null)
        actions.onSelectPage()
    }
    val goTo: (Int) -> Unit = {
        haptics.performHapticFeedback(Haptic.TICK.type)
        actions.onPage(it)
    }
    val apply: (Boolean) -> Unit = { trash ->
        haptics.performHapticFeedback(if (trash) Haptic.TRASH.type else Haptic.KEEP.type)
        if (trash && playback.current in state.selected) playback.stop()
        actions.onApply(state.selected, trash)
    }
    val favorites = state.chosen.count { it.favorite }
    val header: @Composable () -> Unit = {
        StorageHeader(
            state,
            actions,
            openFold,
            batches,
            selectPage,
            media,
            displayColumns,
            { gridColumns.cycle(openFold, fallback = displayColumns) },
            Modifier.onSizeChanged { headerPx = it.height },
        )
    }

    // Back leaves the selection first: leaving the page would drop it without a word.
    PredictiveBackHandler(enabled = selecting) { progress ->
        try {
            progress.collect { }
            actions.onClearSelection()
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Back gesture cancelled; keep the selection.
        }
    }
    Column(modifier.fillMaxSize()) {
        if (selecting) {
            SelectionBar(state, actions, loading, selectPage, apply, media, displayColumns) { gridColumns.cycle(openFold, fallback = displayColumns) }
        } else if (!short) {
            header()
        }
        val movers = remember(shown, tab) {
            if (tab != StorageTab.VIDEOS) emptyList() else shown.filterNot { it.unreadable }.map { Mover(it.file, it.pixels, it.durationMs, LONG_LOOP_MS) }
        }
        val loops = remember { LoopPlayers() }
        val motion = rememberTileMotion(grid, movers, fullSize != null, canPlay, loops)
        val cells = if (media) GridCells.Fixed(effectiveMediaColumns) else GridCells.Fixed(if (openFold) 2 else 1)
        val files = remember(shown, dated, state.order, state.firstDayOfWeek) {
            var under: java.time.LocalDate? = null
            ArrayList<Pair<java.time.LocalDate?, StorageItem>>(shown.size).apply {
                for (item in shown) {
                    val period = if (dated) state.period(item) else null
                    add((period.takeIf { it != under }) to item)
                    under = period
                }
            }
        }
        val reduced = isReducedMotion()
        val itemKeys = remember(shown) { shown.map { it.file.path } }
        LazyVerticalGrid(
            cells,
            Modifier
                .weight(1f)
                .dragToSelect(
                    gridState = grid,
                    itemKeys = itemKeys,
                    isSelected = { it in state.selected },
                    onToggle = { path ->
                        keepInPlace(path)
                        actions.onToggle(path)
                    },
                    enabled = media,
                ),
            grid,
            contentPadding = PaddingValues(horizontal = if (media) Spacing.margin - Spacing.tile / 2 else 0.dp),
        ) {
            item(key = "gap", span = { GridItemSpan(maxLineSpan) }) {
                if (selecting) {
                    Spacer(Modifier.height(with(LocalDensity.current) { gapPx.toDp() }))
                } else if (short) {
                    header()
                }
            }
            // On the open Fold it is a button beside the menu. The item stays while selecting, so the indexes do too.
            if (tab == StorageTab.FILES && !openFold) {
                item(key = "organize", span = { GridItemSpan(maxLineSpan) }) {
                    if (!selecting) OrganizeRow(actions.onOrganizeDownloads, Modifier.onSizeChanged { organizePx = it.height })
                }
            }
            if (state.loaded && state.listed.isEmpty()) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) { Empty(state) }
            }
            for ((heading, item) in files) {
                if (heading != null) {
                    item(key = "heading-$heading", span = { GridItemSpan(maxLineSpan) }) { DateHeading(state.order, heading) }
                }
                val path = item.file.path
                item(key = path) {
                    val selected = path in state.selected
                    val itemModifier = if (reduced) Modifier else Modifier.animateItem()
                    Box(itemModifier) {
                        when (tab) {
                            StorageTab.PHOTOS, StorageTab.VIDEOS -> StorageTile(item, selected, motion, { toggle(path) }) { open(path) }
                            StorageTab.AUDIO, StorageTab.FILES -> StorageRow(item, selected, playback.takeIf { tab == StorageTab.AUDIO }, externalRoot, { toggle(path) }) { open(path) }
                        }
                    }
                }
            }
            if (state.pageCount > 1) {
                item(key = "pages", span = { GridItemSpan(maxLineSpan) }) { Pages(state.shownPage, state.pageCount, goTo) }
            }
        }
        AppSnackbarHost(snackbar)
        AudioMiniPlayer(playback)
        val pageActions = if (selecting) selectionActions(state, loading, { if (favorites > 0) askFavorites = true else apply(true) }, { apply(false) }, actions.onCompress) else emptyList()
        // On the open Fold the actions go to the bar at the bottom, which also learns that there are none.
        if (selecting) ActionBar(pageActions) else FoldPageActions(emptyList())

        // A trash, a keep or a scan can take the file off the page while it is open.
        LaunchedEffect(shown, fullSize) {
            if (state.loaded && fullSize != null && shown.none { it.file.path == fullSize }) fullSize = null
        }
        val start = shown.firstOrNull { it.file.path == fullSize }
        if (start != null) {
            FullSize(shown, start, state, actions, toggle, loops) { fullSize = null }
        }
    }
    // Trashing a favourite is never a surprise: it was selected on purpose, and the dialog says so once more.
    if (askFavorites && favorites > 0) {
        val count = state.chosen.size
        val size = shortSize(state.chosen.sumOf { it.file.size })
        AlertDialog(
            onDismissRequest = { askFavorites = false },
            icon = { Icon(Icons.Filled.Favorite, contentDescription = null) },
            title = { Text(pluralStringResource(R.plurals.storage_favorites_title, count, count)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pluralStringResource(if (count == 1) R.plurals.storage_favorites_body_one else R.plurals.storage_favorites_body, retentionDays, size, retentionDays))
                    Text(pluralStringResource(R.plurals.storage_favorites_among, favorites, favorites), fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                TextButton({
                    askFavorites = false
                    apply(true)
                }, enabled = !loading, colors = destructive()) { Text(stringResource(R.string.summary_confirm_favorites)) }
            },
            dismissButton = { TextButton({ askFavorites = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The size as a button or a label says it, with a space that does not break. */
@Composable
private fun shortSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes).replace(' ', '\u00A0')

@Composable
private fun selectionActions(state: StorageState, loading: Boolean, onTrash: () -> Unit, onKeep: () -> Unit, onCompress: (StorageTab, Set<String>) -> Unit): List<PageAction> {
    val count = state.chosen.size
    val size = shortSize(state.chosen.sumOf { it.file.size })
    val smaller = state.compressible
    val trash = PageAction(stringResource(R.string.storage_trash, count), ActionStyle.DELETE, detail = size, icon = Icons.Filled.Delete, enabled = !loading, onClick = onTrash)
    if (smaller.isEmpty()) {
        return listOf(PageAction(stringResource(R.string.storage_keep, count), ActionStyle.OTHER, enabled = !loading, onClick = onKeep), trash)
    }
    val again = smaller.count { it.compressed }
    val text = if (smaller.size == count) {
        stringResource(R.string.storage_compress, count)
    } else {
        stringResource(R.string.storage_compress_of, smaller.size, count)
    }
    val detail = if (again > 0) {
        pluralStringResource(R.plurals.storage_second_time, again, again)
    } else {
        stringResource(R.string.storage_saves, shortSize(smaller.sumOf { it.saving }))
    }
    val compress = PageAction(text, ActionStyle.KEEP, detail = detail, icon = CompressIcon, enabled = !loading) { onCompress(state.tab, state.chosen.mapTo(HashSet()) { it.file.path }) }
    return listOf(compress, trash)
}

@Composable
private fun SelectionBar(
    state: StorageState,
    actions: StorageActions,
    loading: Boolean,
    onSelectPage: () -> Unit,
    onApply: (Boolean) -> Unit,
    showColumns: Boolean,
    columns: Int,
    onCycleColumns: () -> Unit,
) {
    val count = state.chosen.size
    val bytes = state.chosen.sumOf { it.file.size }
    val size = shortSize(bytes)
    val counted = when (state.tab) {
        StorageTab.PHOTOS -> R.plurals.storage_count_photos
        StorageTab.VIDEOS -> R.plurals.videos_count
        StorageTab.AUDIO -> R.plurals.storage_count_audio
        StorageTab.FILES -> R.plurals.files_count
    }
    val number = pluralStringResource(counted, count, count)
    val spoken = pluralStringResource(
        when (state.tab) {
            StorageTab.PHOTOS -> R.plurals.storage_selected_photos
            StorageTab.VIDEOS -> R.plurals.storage_selected_videos
            StorageTab.AUDIO -> R.plurals.storage_selected_audio
            StorageTab.FILES -> R.plurals.storage_selected_files
        },
        count,
        count,
        size,
    )
    Row(Modifier.fillMaxWidth().height(SELECTION_BAR_HEIGHT).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(actions.onClearSelection) { Icon(Icons.Filled.Close, stringResource(R.string.storage_clear_selection)) }
        Text(
            "$number · $size",
            Modifier.weight(1f).padding(horizontal = 8.dp).semantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (showColumns) GridColumnsButton(columns, onCycle = onCycleColumns)
        OverflowMenu(state.tab, onSelectPage, loading, onKeep = { onApply(false) })
    }
}

@Composable
private fun OverflowMenu(tab: StorageTab, onSelectPage: () -> Unit, loading: Boolean = false, onKeep: (() -> Unit)? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    var formats by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.storage_more)) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.storage_select_page)) },
                leadingIcon = { Icon(Icons.Filled.Check, null) },
                onClick = {
                    open = false
                    onSelectPage()
                },
            )
            if (onKeep != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (tab == StorageTab.PHOTOS) R.string.storage_mark_kept_photos else R.string.storage_mark_kept)) },
                    enabled = !loading,
                    leadingIcon = { Icon(Icons.Filled.Check, null) },
                    onClick = {
                        open = false
                        onKeep()
                    },
                )
            }
            if (tab == StorageTab.PHOTOS || tab == StorageTab.VIDEOS) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.compress_formats_open)) },
                    leadingIcon = { Icon(Icons.Filled.Info, null) },
                    onClick = {
                        open = false
                        formats = true
                    },
                )
            }
        }
    }
    if (formats) SupportedFormatsSheet(Build.VERSION.SDK_INT >= GAIN_MAP_SDK) { formats = false }
}

@Composable
private fun StorageHeader(
    state: StorageState,
    actions: StorageActions,
    openFold: Boolean,
    batches: List<Batch>,
    onSelectPage: () -> Unit,
    showColumns: Boolean,
    columns: Int,
    onCycleColumns: () -> Unit,
    modifier: Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        val used = state.device?.let { device ->
            val apps = (device.usedBytes - StorageTab.entries.sumOf { state.bytes(it) }).coerceAtLeast(0)
            stringResource(R.string.storage_in_use, shortSize(device.usedBytes), shortSize(device.totalBytes), shortSize(apps))
        }
        val line: @Composable (Modifier) -> Unit = {
            Text(used.orEmpty(), it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val folders: @Composable () -> Unit = {
            TextButton(actions.onFolders, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
                Icon(FolderIcon, null, Modifier.padding(end = 8.dp).size(20.dp))
                Text(stringResource(R.string.storage_folders))
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Spacing.margin - 8.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (openFold) {
                line(Modifier.weight(1f).padding(horizontal = 8.dp))
            } else {
                Text(
                    stringResource(R.string.storage),
                    Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showColumns) GridColumnsButton(columns, onCycle = onCycleColumns)
            folders()
            if (!openFold) SettingsGear(actions.onOpenSettings)
        }
        if (!openFold && used != null) line(Modifier.padding(horizontal = Spacing.margin, vertical = Spacing.tile))
        ProportionBar(state)
        val palette = LocalPalette.current
        SizeTabs(
            StorageTab.entries.map { tab ->
                val name = stringResource(tabName(tab))
                val size = if (state.loaded) shortSize(state.bytes(tab)) else stringResource(R.string.size_unknown)
                val spoken = if (state.loaded) size else stringResource(R.string.size_unknown_spoken)
                SizeTab(name, size, spoken = stringResource(R.string.clean_tab_spoken_state, name, spoken), dot = palette.storageColor(tab))
            },
            state.tab.ordinal,
            { actions.onTab(StorageTab.entries[it]) },
        )
        QueueRow(batches, actions)
        Row(Modifier.fillMaxWidth().padding(start = Spacing.margin, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // What is left of the line after the buttons, so a long filter with large text cannot push them out.
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Filter(state, actions)
                val dated = state.tab == StorageTab.AUDIO && state.order != ReviewOrder.SIZE
                val order = stringResource(
                    when {
                        dated -> state.order.title
                        state.tab == StorageTab.PHOTOS -> R.string.storage_largest_photos
                        else -> R.string.storage_largest
                    },
                )
                // A filter of the audio or of the files says how much it holds, where the order was.
                val filtered = when (state.tab) {
                    StorageTab.AUDIO -> state.source?.let { state.files?.bytes(it) }
                    StorageTab.FILES -> state.kind?.let { state.files?.bytes(it) }
                    else -> null
                }?.let { shortSize(it) }
                Text(
                    when {
                        filtered == null -> order
                        dated -> "$filtered · $order"
                        else -> filtered
                    },
                    Modifier.weight(1f).padding(horizontal = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.tab == StorageTab.AUDIO) ReviewOrderMenu(state.order, AUDIO_ORDERS, R.string.audio_order_size, actions.onOrder)
            if (state.tab == StorageTab.FILES && openFold) {
                TextButton(actions.onOrganizeDownloads, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
                    Icon(MoveIcon, null, Modifier.padding(end = 8.dp).size(18.dp))
                    Text(stringResource(R.string.organize_downloads))
                }
            }
            OverflowMenu(state.tab, onSelectPage)
        }
    }
}

private fun tabName(tab: StorageTab): Int = when (tab) {
    StorageTab.PHOTOS -> R.string.tab_photos
    StorageTab.VIDEOS -> R.string.tab_videos
    StorageTab.AUDIO -> R.string.tab_audio
    StorageTab.FILES -> R.string.tab_files
}

/** How the phone's storage splits: the four types in distinct pastel colors, then apps and system, then what is free. The line above says the figures. */
@Composable
private fun ProportionBar(state: StorageState) {
    val device = state.device ?: return
    val palette = LocalPalette.current
    val types = StorageTab.entries.map { state.bytes(it) to palette.storageColor(it) }
    val apps = (device.usedBytes - types.sumOf { it.first }).coerceAtLeast(0)
    val free = (device.totalBytes - device.usedBytes).coerceAtLeast(0)
    val parts = (types + (apps to palette.storageApps) + (free to palette.card)).filter { it.first > 0 }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.margin, vertical = Spacing.tile).height(8.dp).clip(CircleShape).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // A sliver too thin to see still takes a hundredth, so no type vanishes from the bar.
        val whole = parts.sumOf { it.first }.toFloat()
        for ((bytes, color) in parts) Box(Modifier.weight((bytes / whole).coerceAtLeast(0.01f)).height(8.dp).background(color))
    }
}

/** The part of a batch that is done, 0 for a batch of nothing. */
private fun share(done: Int, total: Int): Float = done.toFloat() / total.coerceAtLeast(1)

/** The first batch of the queue that has something to say, as one row that opens the queue (§9). */
@Composable
private fun QueueRow(batches: List<Batch>, actions: StorageActions) {
    val batch = batches.firstOrNull { it.state !is BatchState.Finished } ?: batches.firstOrNull() ?: return
    val state = batch.state
    val progress: Triple<String, Long?, Float?> = when (state) {
        is BatchState.Running -> Triple(stringResource(R.string.compress_progress, state.done, state.total), state.savedBytes, share(state.done, state.total))
        is BatchState.Queued -> Triple(stringResource(R.string.compress_progress, state.done, state.total), state.savedBytes, share(state.done, state.total))
        is BatchState.Paused -> Triple(stringResource(R.string.storage_queue_paused, state.done, state.total), state.savedBytes, share(state.done, state.total))
        is BatchState.Scheduled -> Triple(stringResource(R.string.compress_scheduled, state.at.format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))), null, null)
        is BatchState.WaitingForScan -> Triple(stringResource(R.string.compress_waiting), null, null)
        is BatchState.Finished -> Triple(stringResource(R.string.storage_queue_finished), state.result.savedBytes, null)
    }
    val (title, saved, fraction) = progress
    Card(
        actions.onOpenQueue,
        Modifier.fillMaxWidth().padding(horizontal = Spacing.margin, vertical = Spacing.card),
        colors = CardDefaults.cardColors(containerColor = LocalPalette.current.card),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                    }
                    if (saved != null) {
                        val size = shortSize(saved)
                        val text = stringResource(if (state is BatchState.Finished) R.string.compress_result_saved else R.string.compress_saved, size)
                        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                when (state) {
                    is BatchState.Running, is BatchState.Queued, is BatchState.WaitingForScan ->
                        IconButton({ actions.onPause(batch.id) }) { Icon(Pause, stringResource(R.string.storage_queue_pause)) }
                    is BatchState.Paused -> IconButton({ actions.onResume(batch.id) }) { Icon(Icons.Filled.PlayArrow, stringResource(R.string.storage_queue_resume)) }
                    else -> Unit
                }
            }
            if (fraction != null) LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth().padding(end = 8.dp))
        }
    }
}

@Composable
private fun Filter(state: StorageState, actions: StorageActions) {
    when (state.tab) {
        StorageTab.PHOTOS, StorageTab.VIDEOS -> {
            val photos = state.tab == StorageTab.PHOTOS
            val names = listOf(
                if (photos) R.string.storage_filter_all_photos else R.string.file_kind_all,
                R.string.storage_filter_to_review,
                R.string.storage_filter_compressible,
            )
            FilterMenuChip(names.map { FilterOption(stringResource(it)) }, state.filter.ordinal, { actions.onFilter(MediaFilter.entries[it]) })
        }
        StorageTab.AUDIO -> {
            val choices = listOf(null) + AudioSource.entries
            val options = choices.map { FilterOption(sourceName(it), shortSize(state.files?.bytes(it) ?: 0)) }
            FilterMenuChip(options, choices.indexOf(state.source), { actions.onSource(choices[it]) })
        }
        StorageTab.FILES -> {
            val choices = listOf(null) + FileKind.entries
            val options = choices.map { FilterOption(kindName(it), shortSize(state.files?.bytes(it) ?: 0)) }
            FilterMenuChip(options, choices.indexOf(state.kind), { actions.onKind(choices[it]) })
        }
    }
}

/** The chip's name of a source, "All" for null. */
@Composable
private fun sourceName(source: AudioSource?): String = stringResource(
    when (source) {
        null -> R.string.file_kind_all
        AudioSource.VOICE_NOTES -> R.string.audio_source_voice_notes
        AudioSource.CHAT -> R.string.audio_source_chat
        AudioSource.OTHER -> R.string.file_kind_other
    },
)

/** The kind of one file, in the singular where [kindName] names them all. */
@Composable
private fun rowKind(kind: FileKind?): String = when (kind) {
    FileKind.DOCUMENT -> stringResource(R.string.storage_row_document)
    FileKind.ARCHIVE -> stringResource(R.string.storage_row_archive)
    else -> kindName(kind)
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

@Composable
private fun Empty(state: StorageState) {
    val text = if (state.of(state.tab).isNotEmpty()) {
        R.string.storage_filter_empty
    } else {
        when (state.tab) {
            StorageTab.PHOTOS -> R.string.storage_photos_after_scan
            StorageTab.VIDEOS -> R.string.videos_after_scan
            StorageTab.AUDIO -> R.string.audio_after_scan
            StorageTab.FILES -> R.string.files_after_scan
        }
    }
    Text(stringResource(text), Modifier.padding(Spacing.margin), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DateHeading(order: ReviewOrder, period: java.time.LocalDate) {
    val locale: Locale = LocalConfiguration.current.locales[0]
    Text(
        order.label(period, locale),
        Modifier.padding(horizontal = Spacing.margin, vertical = Spacing.card).semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
    )
}

/** The way into "Organize Downloads" (§8), the first row of the files. */
@Composable
private fun OrganizeRow(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 64.dp).padding(horizontal = Spacing.margin),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp), Alignment.Center) { Icon(MoveIcon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(stringResource(R.string.organize_downloads), Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.bodyLarge)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider()
    }
}

/** The position in the pages of a long list, and the way to the next and the previous one. */
@Composable
private fun Pages(page: Int, count: Int, onPage: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(Spacing.card), Arrangement.Center, Alignment.CenterVertically) {
        IconButton({ onPage(page - 1) }, enabled = page > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.compress_page_previous)) }
        // Polite, so a screen reader says the new position when the page changes.
        Text(
            stringResource(R.string.storage_page, page + 1, count),
            Modifier.padding(horizontal = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleSmall,
        )
        IconButton({ onPage(page + 1) }, enabled = page < count - 1) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.compress_page_next)) }
    }
}

/** What a screen reader says after the type and the size: whether it is selected, then what the labels show. */
@Composable
private fun spokenMarks(item: StorageItem, selected: Boolean): List<String> {
    // In Italian these agree with what they describe, and only the photos are feminine.
    val photo = item.file.mediaType == MediaType.IMAGE
    val selection = when {
        selected -> if (photo) R.string.tile_selected else R.string.video_tile_selected
        else -> if (photo) R.string.compress_tile_not_selected else R.string.video_tile_not_selected
    }
    return listOfNotNull(
        stringResource(selection),
        stringResource(if (photo) R.string.storage_compressed else R.string.storage_compressed_other).takeIf { item.compressed },
        stringResource(if (photo) R.string.storage_kept_photo else R.string.kept_other).takeIf { item.kept },
        stringResource(if (photo) R.string.favorite else R.string.favorite_video).takeIf { item.favorite },
        stringResource(R.string.video_unreadable).takeIf { item.unreadable },
    )
}

/** One stop for a screen reader, with "Select" or "Deselect" and "Open full size" as its actions, as the tap and the long press. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.storageItem(description: String, isSelected: Boolean, onToggle: () -> Unit, onOpen: () -> Unit, extra: List<CustomAccessibilityAction> = emptyList()): Modifier {
    val toggle = stringResource(if (isSelected) R.string.action_deselect else R.string.action_select)
    val open = stringResource(R.string.action_open_full_size)
    return combinedClickable(onClick = onToggle, onClickLabel = toggle, onLongClick = onOpen, onLongClickLabel = open)
        .semantics {
            contentDescription = description
            selected = isSelected
            customActions = extra + listOf(
                CustomAccessibilityAction(toggle) {
                    onToggle()
                    true
                },
                CustomAccessibilityAction(open) {
                    onOpen()
                    true
                },
            )
        }
}

/** A photo or a video: its labels at the top, the size at the bottom, the mark that opens it, and a ring and a check once selected. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageTile(item: StorageItem, selected: Boolean, motion: TileMotion, onToggle: () -> Unit, onOpen: () -> Unit) {
    val path = item.file.path
    val video = item.file.mediaType == MediaType.VIDEO
    val size = Formatter.formatShortFileSize(LocalContext.current, item.file.size)
    val millis = item.durationMs ?: if (video && !item.unreadable) rememberLengthMillis(File(path), "$path|${item.file.size}|${item.file.mtimeNs}") else null
    val kind = if (video) {
        listOfNotNull(stringResource(R.string.storage_kind_video), millis?.let { spokenLength(it) }, size).joinToString(", ")
    } else {
        listOf(stringResource(R.string.storage_kind_photo), size).joinToString(", ")
    }
    val description = (listOf(kind) + spokenMarks(item, selected)).joinToString(". ")
    val ring = if (selected) {
        Modifier.border(4.dp, MaterialTheme.colorScheme.primary, TileShape).border(5.dp, MaterialTheme.colorScheme.background, TileShape)
    } else {
        Modifier
    }
    Box(
        Modifier.padding(Spacing.tile / 2).aspectRatio(1f).clip(TileShape).testTag(File(path).name)
            .storageItem(description, selected, onToggle, onOpen),
    ) {
        Box(Modifier.fillMaxSize().then(ring)) {
            when {
                video -> {
                    VideoFrame(File(path), "Videos.tile", Modifier.fillMaxSize(), unreadable = item.unreadable)
                    motion.Over(item.file, item.durationMs, Modifier.fillMaxSize())
                }
                item.unreadable -> UnreadableVideo(Modifier.fillMaxSize())
                else -> TracedAsyncImage(File(path), "Storage.tile", null, Modifier.fillMaxSize(), tile = true, meta = item.file)
            }
        }
        // The description says all of this, so the labels stay out of the screen reader's way.
        FlowRow(
            Modifier.align(Alignment.TopStart).padding(start = MarkInset, top = MarkInset, end = if (selected) 36.dp else MarkInset).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (video) LengthLabel(millis?.let(::formatLength).orEmpty())
            if (item.favorite) FavoriteHeart()
            if (item.compressed) PhotoLabel(stringResource(if (video) R.string.storage_compressed_other else R.string.storage_compressed), maxLines = 1)
            if (item.kept) PhotoLabel(stringResource(if (video) R.string.kept_other else R.string.storage_kept_photo), maxLines = 1)
        }
        if (selected) SelectedCheck(Modifier.align(Alignment.TopEnd).padding(MarkInset))
        Text(
            size,
            Modifier.align(Alignment.BottomStart).padding(start = MarkInset, bottom = MarkInset, end = 40.dp).clip(MaterialTheme.shapes.small).background(PhotoLabelColor)
                .padding(horizontal = 8.dp, vertical = 4.dp).clearAndSetSemantics {},
            color = Color.White,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        ExpandMark(onOpen, Modifier.align(Alignment.BottomEnd))
    }
}

/** An audio file or a file: Play or the icon of its kind, the check once selected, the name, the folder, the size and the expand mark. */
@Composable
private fun StorageRow(item: StorageItem, selected: Boolean, playback: AudioPlayback?, externalRoot: File, onToggle: () -> Unit, onOpen: () -> Unit) {
    val context = LocalContext.current
    val path = item.file.path
    val (name, folder, audioPlayable) = remember(path, externalRoot) {
        val file = File(path)
        // A chat app files voice notes by week, "202644", which says nothing: the folder above names them. A file at the top of
        // the phone's storage is in no folder to name.
        val parent = file.parentFile?.let { if (it.name.length == 6 && it.name.all(Char::isDigit)) it.parentFile else it }
        Triple(file.name, parent?.takeUnless { it == externalRoot }?.name.orEmpty(), canPlayAudio(path))
    }
    val length = item.durationMs?.takeIf { it > 0 }
    val cannotPlay = playback != null && (!audioPlayable || playback.failed == path)
    val playing = playback != null && playback.loaded == path && playback.playing
    val size = remember(context, item.file.size) { Formatter.formatShortFileSize(context, item.file.size) }
    // With large text the size would leave the name a few letters.
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT
    val what = when {
        playback == null && item.installedApk -> stringResource(R.string.storage_apk_installed)
        playback == null -> rowKind(item.kind)
        cannotPlay -> stringResource(R.string.audio_not_playable)
        else -> length?.let(::audioLength)
    }
    val detail = listOfNotNull(folder.takeIf { it.isNotEmpty() }, what, stringResource(R.string.kept_other).takeIf { item.kept }).joinToString(" · ")
    val spoken = listOfNotNull(
        name,
        length?.let { spokenLength(it) },
        size,
        folder.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.row_folder, it) },
        what.takeIf { playback == null || cannotPlay },
    ).joinToString(", ")
    val description = (listOf(spoken) + spokenMarks(item, selected)).joinToString(". ")
    val play = stringResource(if (playing) R.string.audio_pause else R.string.audio_play)
    val playAction = if (playback != null && !cannotPlay) {
        listOf(
            CustomAccessibilityAction(play) {
                playback.toggle(path)
                true
            },
        )
    } else {
        emptyList()
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).testTag(name)
            .then(if (selected) Modifier.background(LocalPalette.current.raised) else Modifier)
            .storageItem(description, selected, onToggle, onOpen, playAction)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            selected -> Box(Modifier.size(48.dp), Alignment.Center) { SelectedCheck(Modifier.size(40.dp)) }
            playback != null && !cannotPlay -> IconButton(
                { playback.toggle(path) },
                Modifier.clip(CircleShape).background(LocalPalette.current.card).clearAndSetSemantics { testTag = "play $name" },
            ) { Icon(if (playing) Pause else Icons.Filled.PlayArrow, null) }
            else -> Box(Modifier.size(48.dp), Alignment.Center) {
                Icon(painterResource(iconOf(item.file)), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // The row's description says all of it.
        Column(Modifier.weight(1f).padding(start = 4.dp).clearAndSetSemantics {}) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = if (largeText) 2 else 1, overflow = TextOverflow.MiddleEllipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (largeText) 2 else 1, overflow = TextOverflow.MiddleEllipsis)
            if (largeText) Text(size, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        if (!largeText) Text(size, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Box(Modifier.size(48.dp).clearAndSetSemantics { testTag = "expand" }.clickable(onClick = onOpen), Alignment.Center) {
            Icon(OpenInFullIcon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The page's files at full size, from [start], each over the viewer of its type. */
@Composable
private fun FullSize(shown: List<StorageItem>, start: StorageItem, state: StorageState, actions: StorageActions, toggle: (String) -> Unit, loops: LoopPlayers, onClose: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val selected = state.selected
    val exclude: @Composable (MediaRef) -> Unit = { file ->
        TextButton(
            onClick = {
                onClose()
                haptics.performHapticFeedback(Haptic.KEEP.type)
                actions.onExcludeFolder(file)
            },
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
        ) { Text(stringResource(R.string.exclude_folder)) }
    }
    when (state.tab) {
        StorageTab.VIDEOS -> {
            val videos = shown.map { VideoItem(it.file, it.durationMs, it.unreadable, it.favorite, it.pixels) }
            VideosFullSize(videos, videos.first { it.video.path == start.file.path }, selected, toggle, actions.onFavorite, loops, onClose) {
                onClose()
                actions.onExcludeFolder(it)
            }
        }
        StorageTab.PHOTOS -> FullSizeViewer(shown.map { it.file.path }, start.file.path, onClose) { page ->
            val item = shown.getOrNull(page) ?: return@FullSizeViewer
            val path = item.file.path
            FullSizeToggle(path in selected, stringResource(R.string.tile_selected), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary) { toggle(path) }
            FullSizeBar(
                path,
                item.favorite,
                heart = {
                    FavoriteToggle(item.favorite, enabled = path !in selected, offReason = R.string.favorite_off_selected_photo, inGallery = rememberInGallery(path)) {
                        haptics.performHapticFeedback(Haptic.TICK.type)
                        actions.onFavorite(item.file, it)
                    }
                },
            ) {
                Text(shortSize(item.file.size), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
        }
        StorageTab.AUDIO -> AudioFullSize(
            shown.map { FileView(it.file.path, it.file, FileKind.OTHER) },
            start.file.path,
            selected,
            toggle,
            onClose,
            durationMs = { path -> shown.firstOrNull { it.file.path == path }?.durationMs },
        ) { file ->
            OpenWithButton(file.path)
            exclude(file.original)
        }
        StorageTab.FILES -> FileFullSize(
            shown.map { FileView(it.file.path, it.file, it.kind ?: FileKind.OTHER) },
            start.file.path,
            selected,
            toggle,
            onClose,
        ) { file ->
            // The app has no right to install packages.
            if (file.kind != FileKind.APK) OpenWithButton(file.path)
            exclude(file.original)
        }
    }
}

private fun icon(name: String, paths: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit): ImageVector = materialIcon(name) { materialPath(pathBuilder = paths) }

/** The folder of Material, which the core icon set lacks, as [MoveIcon] and [CompressIcon]. */
private val FolderIcon = icon("Folder") {
    moveTo(10f, 4f)
    horizontalLineTo(4f)
    curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
    verticalLineToRelative(12f)
    curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
    horizontalLineToRelative(16f)
    curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
    verticalLineTo(8f)
    curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
    horizontalLineToRelative(-8f)
    close()
}

/** A folder with an arrow: files moving into folders. */
private val MoveIcon = icon("Move") {
    moveTo(10f, 4f)
    horizontalLineTo(4f)
    curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
    verticalLineToRelative(12f)
    curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
    horizontalLineToRelative(16f)
    curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
    verticalLineTo(8f)
    curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
    horizontalLineToRelative(-8f)
    close()
    moveTo(13f, 17f)
    verticalLineToRelative(-3f)
    horizontalLineTo(8f)
    verticalLineToRelative(-2f)
    horizontalLineToRelative(5f)
    verticalLineTo(9f)
    lineToRelative(4f, 4f)
    close()
}

/** Two arrows going towards each other: smaller. */
private val CompressIcon = icon("Compress") {
    moveTo(8f, 19f)
    horizontalLineToRelative(3f)
    verticalLineToRelative(3f)
    horizontalLineToRelative(2f)
    verticalLineToRelative(-3f)
    horizontalLineToRelative(3f)
    lineToRelative(-4f, -4f)
    close()
    moveTo(16f, 5f)
    horizontalLineToRelative(-3f)
    verticalLineTo(2f)
    horizontalLineToRelative(-2f)
    verticalLineToRelative(3f)
    horizontalLineTo(8f)
    lineToRelative(4f, 4f)
    close()
    moveTo(4f, 11f)
    horizontalLineToRelative(16f)
    verticalLineToRelative(2f)
    horizontalLineTo(4f)
    close()
}
