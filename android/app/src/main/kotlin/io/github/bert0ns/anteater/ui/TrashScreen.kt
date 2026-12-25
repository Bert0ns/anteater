// The trash grouped by day (docs/design.md §8, §9): what is about to go away, and the way back.
package io.github.bert0ns.anteater.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.fileKind
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.trash.TrashRetention
import io.github.bert0ns.anteater.trash.TrashedImage
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
    trashed: List<TrashedImage>,
    selected: Set<String>,
    onSelect: (TrashedImage) -> Unit,
    onSelectAll: (List<TrashedImage>, Boolean) -> Unit,
    onRestore: (List<TrashedImage>) -> Unit,
    /**
     * Gets the trash items the user confirmed deleting for good, by their file in the trash: the selection, or the whole
     * trash. An original and its compressed copy share a path, so the path cannot tell them apart.
     */
    onDelete: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
    /** The list is still being read: the progress bar above says so, and the screen does not claim the trash is empty. */
    loading: Boolean = false,
    retentionDays: Int = TrashRetention.DEFAULT_DAYS,
    spaceFreedBytes: Long? = null,
    onOpenSpaceFreed: (() -> Unit)? = null,
    openDay: LocalDate? = null,
    onOpenDay: (LocalDate?) -> Unit = {},
    onTouchDay: (LocalDate) -> Unit = onOpenDay,
    activeTab: TrashDayTab = TrashDayTab.ALL,
    onSelectTab: (TrashDayTab) -> Unit = {},
    onClearSelection: () -> Unit = {},
    panelFolded: Boolean = false,
    onTogglePanelFolded: () -> Unit = {},
    onBack: () -> Unit = {},
    snackbar: SnackbarHostState? = null,
    openFold: Boolean = isOpenFold(),
    days: List<TrashDay>? = null,
    expiry: EarliestExpiry? = null,
    today: LocalDate? = null,
    onClockChange: (() -> Unit)? = null,
    now: Instant? = null,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val clockInstant = remember(now) { now ?: Instant.now() }
    val resolvedToday = remember(today, clockInstant, zone) { today ?: clockInstant.atZone(zone).toLocalDate() }
    val resolvedDays = days ?: remember(trashed, clockInstant, zone) { groupTrashByDay(trashed, clockInstant, zone) }
    val resolvedExpiry = if (days != null) expiry else remember(trashed, zone) { earliestExpiry(trashed, zone) }
    if (onClockChange != null) {
        val latestOnClockChange by rememberUpdatedState(onClockChange)
        DisposableEffect(context) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    latestOnClockChange()
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
            }
            context.registerReceiver(receiver, filter)
            onDispose { runCatching { context.unregisterReceiver(receiver) } }
        }
    }
    var confirmDeleteTargets by remember { mutableStateOf<List<TrashedImage>?>(null) }
    var fullSize by remember { mutableStateOf<TrashedImage?>(null) }
    val audio = rememberAudioPlayback(advance = true)
    val letGo: (Collection<TrashedImage>) -> Unit = { items ->
        if (audio.current != null && items.any { it.file.path == audio.current }) audio.stop()
    }

    // On the phone, system Back inside an open day returns to the day list.
    BackHandler(enabled = !openFold && openDay != null) {
        audio.stop()
        onOpenDay(null)
    }

    // Empty or loading states.
    if (resolvedDays.isEmpty()) {
        FoldPageActions(emptyList())
        Column(modifier.fillMaxSize().then(if (!openFold) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier)) {
            if (!openFold) {
                TopAppBar(
                    title = { Text(stringResource(R.string.trash)) },
                    navigationIcon = {
                        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                    },
                )
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(if (openFold) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier),
            ) {
                if (!loading) {
                    TrashEmptyState(
                        retentionDays = retentionDays,
                        spaceFreedBytes = spaceFreedBytes,
                        onOpenSpaceFreed = onOpenSpaceFreed,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                if (snackbar != null) {
                    Box(Modifier.align(Alignment.BottomCenter)) { AppSnackbarHost(snackbar) }
                }
            }
        }
        return
    }

    // Movable detail pane so opening, closing or rotating the Fold keeps the active day's grid scroll and full-size viewer.
    val activeDayForDetail = remember(resolvedDays, openDay) {
        resolvedDays.firstOrNull { it.date == openDay } ?: resolvedDays.first()
    }
    val effectiveTab = remember(activeDayForDetail, activeTab) {
        if (activeTab in activeDayForDetail.availableTabs) activeTab else activeDayForDetail.availableTabs.first()
    }
    val currentTabItems = remember(activeDayForDetail, effectiveTab) {
        activeDayForDetail.itemsFor(effectiveTab)
    }
    val audioPaths = remember(currentTabItems) {
        currentTabItems.filter { it.original.mediaType == MediaType.AUDIO }.map { it.file.path }
    }
    LaunchedEffect(audioPaths) { audio.setQueue(audioPaths) }

    val latestTrashed by rememberUpdatedState(trashed)
    val latestSelected by rememberUpdatedState(selected)
    val latestToday by rememberUpdatedState(resolvedToday)
    val latestLocale by rememberUpdatedState(locale)
    val latestSnackbar by rememberUpdatedState(snackbar)
    val latestOnOpenDay by rememberUpdatedState(onOpenDay)
    val latestOnTouchDay by rememberUpdatedState(onTouchDay)
    val latestOnSelectTab by rememberUpdatedState(onSelectTab)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnSelectAll by rememberUpdatedState(onSelectAll)
    val latestOnClearSelection by rememberUpdatedState(onClearSelection)
    val latestOnRestore by rememberUpdatedState(onRestore)

    val dayDetail = remember {
        movableContentOf<TrashDay, TrashDayTab, Boolean> { day, tab, isFold ->
            val tabItems = day.itemsFor(tab)
            val selectedTargets = latestTrashed.filter { it.file.path in latestSelected }
            TrashDayDetail(
                day = day,
                today = latestToday,
                locale = latestLocale,
                activeTab = tab,
                tabItems = tabItems,
                selected = latestSelected,
                selectedTargets = selectedTargets,
                audio = audio,
                openFold = isFold,
                snackbar = latestSnackbar,
                onBack = {
                    audio.stop()
                    latestOnOpenDay(null)
                },
                onSelectTab = { nextTab ->
                    if (isFold) latestOnTouchDay(day.date)
                    latestOnSelectTab(nextTab)
                },
                onSelect = { item ->
                    if (isFold) latestOnTouchDay(day.date)
                    latestOnSelect(item)
                },
                onSelectAll = { items, select ->
                    if (isFold) latestOnTouchDay(day.date)
                    latestOnSelectAll(items, select)
                },
                onClearSelection = latestOnClearSelection,
                onRestore = { items ->
                    letGo(items)
                    latestOnRestore(items)
                },
                onAskDelete = { targets -> confirmDeleteTargets = targets },
                onOpenFullSize = { item ->
                    audio.stop()
                    fullSize = item
                },
                onScrolled = {
                    if (isFold) latestOnTouchDay(day.date)
                },
            )
        }
    }

    if (openFold) {
        val totalSize = Formatter.formatShortFileSize(context, trashed.sumOf { it.original.size })
        val palette = LocalPalette.current
        FoldSplit(
            folded = panelFolded,
            onToggleFold = onTogglePanelFolded,
            panelHeader = {
                Column {
                    Text(
                        stringResource(R.string.trash_still_takes_up),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        totalSize,
                        style = MaterialTheme.typography.headlineMedium,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            panelSubheader = { folded, openAlpha ->
                if (folded) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            totalSize,
                            Modifier.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.bodyMedium.fontSize),
                        )
                        HorizontalDivider(Modifier.padding(horizontal = 4.dp))
                    }
                } else {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).alpha(openAlpha)) {
                        if (resolvedExpiry != null) {
                            Text(
                                pluralStringResource(
                                    R.plurals.trash_first_deleted,
                                    resolvedExpiry.count,
                                    resolvedExpiry.count,
                                    formatDayMonth(resolvedExpiry.date, resolvedToday, locale),
                                ),
                                Modifier.padding(vertical = 10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            },
            panelRows = { folded, openAlpha ->
                LazyColumn(
                    Modifier
                        .fillMaxSize()
                        .padding(vertical = 6.dp)
                        .semantics { collectionInfo = CollectionInfo(rowCount = resolvedDays.size, columnCount = 1) },
                ) {
                    itemsIndexed(resolvedDays, key = { _, day -> day.date.toString() }) { index, day ->
                        val title = formatDayTitle(context, day.date, resolvedToday, locale)
                        val countText = pluralStringResource(R.plurals.trash_section_files, day.items.size, day.items.size)
                        val sizeText = Formatter.formatShortFileSize(context, day.totalBytes)
                        val daysLeftText = pluralStringResource(R.plurals.trash_tile_days_left, day.daysLeft.toInt(), day.daysLeft)
                        val subtitle = stringResource(R.string.trash_day_panel_summary, countText, sizeText, daysLeftText)
                        val spoken = stringResource(R.string.trash_day_spoken, title, countText, sizeText, daysLeftText)
                        FoldPanelRow(
                            selected = day.date == activeDayForDetail.date,
                            folded = folded,
                            openAlpha = openAlpha,
                            leading = {
                                TrashDayPanelThumb(day, folded = folded)
                            },
                            title = title,
                            subtitle = subtitle,
                            subtitleMaxLines = 2,
                            index = index,
                            spokenDescription = spoken,
                            onClick = { onOpenDay(day.date) },
                        )
                    }
                }
            },
            panelFoot = { folded, openAlpha ->
                val emptyEnabled = selected.isEmpty()
                val emptySpoken = stringResource(R.string.trash_empty_spoken, totalSize)
                val footModifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (emptyEnabled) 1f else 0.38f)
                    .clickable(enabled = emptyEnabled, role = Role.Button, onClick = { confirmDeleteTargets = trashed })
                    .semantics(mergeDescendants = true) {
                        contentDescription = emptySpoken
                    }
                FoldPanelFoot(
                    folded = folded,
                    openAlpha = openAlpha,
                    modifier = footModifier,
                    button = {
                        Icon(EmptyTrashIcon, null, tint = palette.redtext)
                    },
                    content = {
                        Text(
                            stringResource(R.string.empty_trash),
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.redtext,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    },
                )
            },
            modifier = modifier,
        ) {
            dayDetail(activeDayForDetail, effectiveTab, true)
        }
    } else if (openDay != null) {
        Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {
            dayDetail(activeDayForDetail, effectiveTab, false)
        }
    } else {
        TrashOverview(
            days = resolvedDays,
            totalBytes = trashed.sumOf { it.original.size },
            expiry = resolvedExpiry,
            today = resolvedToday,
            locale = locale,
            snackbar = snackbar,
            onBack = onBack,
            onEmpty = { confirmDeleteTargets = trashed },
            onOpenDay = { onOpenDay(it.date) },
            onRestoreDay = { day ->
                letGo(day.items)
                onRestore(day.items)
            },
            modifier = modifier.windowInsetsPadding(WindowInsets.navigationBars),
        )
    }

    confirmDeleteTargets?.let { targets ->
        val files = targets.map { it.file.path }.toSet()
        AlertDialog(
            onDismissRequest = { confirmDeleteTargets = null },
            title = {
                Text(
                    pluralStringResource(
                        if (targets.any { it.original.mediaType != MediaType.IMAGE }) R.plurals.delete_files_title else R.plurals.empty_trash_title,
                        targets.size,
                        targets.size,
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        R.string.empty_trash_body,
                        Formatter.formatShortFileSize(context, targets.sumOf { it.original.size }),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteTargets = null
                        letGo(targets)
                        onDelete(files)
                    },
                    colors = destructive(),
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton({ confirmDeleteTargets = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    // A restore or a delete can take the item out of the trash while its full-size view is open.
    LaunchedEffect(currentTabItems, fullSize) {
        if (fullSize != null && fullSize !in currentTabItems) fullSize = null
    }

    fullSize?.let { start ->
        TrashFullSizeHost(
            start = start,
            tabItems = currentTabItems,
            selected = selected,
            now = clockInstant,
            onSelect = { item ->
                if (openFold) onTouchDay(activeDayForDetail.date)
                onSelect(item)
            },
            onClose = { fullSize = null },
        )
    }
}

@Composable
private fun TrashEmptyState(
    retentionDays: Int,
    spaceFreedBytes: Long?,
    onOpenSpaceFreed: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    Column(
        modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(palette.card),
            Alignment.Center,
        ) {
            Icon(Icons.Filled.Delete, null, Modifier.size(40.dp), tint = palette.muted)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.trash_empty_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            pluralStringResource(R.plurals.trash_empty_body, retentionDays, retentionDays),
            style = MaterialTheme.typography.bodyMedium,
            color = palette.muted,
            textAlign = TextAlign.Center,
        )
        if (spaceFreedBytes != null && spaceFreedBytes > 0L && onOpenSpaceFreed != null) {
            Spacer(Modifier.height(8.dp))
            Surface(
                onClick = onOpenSpaceFreed,
                shape = RoundedCornerShape(24.dp),
                color = palette.card,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Row(
                    Modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        Formatter.formatShortFileSize(context, spaceFreedBytes),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.keep,
                    )
                    Text(stringResource(R.string.trash_freed_so_far), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = palette.muted)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrashOverview(
    days: List<TrashDay>,
    totalBytes: Long,
    expiry: EarliestExpiry?,
    today: LocalDate,
    locale: Locale,
    snackbar: SnackbarHostState?,
    onBack: () -> Unit,
    onEmpty: () -> Unit,
    onOpenDay: (TrashDay) -> Unit,
    onRestoreDay: (TrashDay) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val totalSize = Formatter.formatShortFileSize(context, totalBytes)
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.trash)) },
            navigationIcon = {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item(key = "header") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.margin)) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.trash_still_takes_up), style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                                Text(totalSize, style = MaterialTheme.typography.displayMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = onEmpty,
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.redtext),
                                border = BorderStroke(1.dp, palette.outline),
                            ) {
                                Text(stringResource(R.string.trash_empty_action))
                            }
                        }
                        if (expiry != null) {
                            Text(
                                pluralStringResource(
                                    R.plurals.trash_first_deleted,
                                    expiry.count,
                                    expiry.count,
                                    formatDayMonth(expiry.date, today, locale),
                                ),
                                Modifier.padding(bottom = 12.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.muted,
                            )
                        }
                    }
                }
                itemsIndexed(days, key = { _, day -> day.date.toString() }) { _, day ->
                    TrashDayBlock(
                        day = day,
                        today = today,
                        locale = locale,
                        onOpen = { onOpenDay(day) },
                        onRestore = { onRestoreDay(day) },
                    )
                }
            }
            if (snackbar != null) {
                Box(Modifier.align(Alignment.BottomCenter)) { AppSnackbarHost(snackbar) }
            }
        }
    }
}

@Composable
private fun TrashDayBlock(
    day: TrashDay,
    today: LocalDate,
    locale: Locale,
    onOpen: () -> Unit,
    onRestore: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val title = formatDayTitle(context, day.date, today, locale)
    val countText = pluralStringResource(R.plurals.trash_section_files, day.items.size, day.items.size)
    val sizeText = Formatter.formatShortFileSize(context, day.totalBytes)
    val daysLeftText = pluralStringResource(R.plurals.trash_tile_days_left, day.daysLeft.toInt(), day.daysLeft)
    val summary = stringResource(R.string.trash_day_summary, countText, sizeText, daysLeftText)
    val spoken = stringResource(R.string.trash_day_spoken, title, countText, sizeText, daysLeftText)
    Column(Modifier.fillMaxWidth().padding(start = Spacing.margin, end = Spacing.margin, top = 4.dp, bottom = 16.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .clickable(role = Role.Button, onClick = onOpen)
                    .semantics(mergeDescendants = true) { contentDescription = spoken }
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = palette.text)
                }
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
            }
            TextButton(
                onClick = onRestore,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(UndoIcon, null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.restore, day.items.size), maxLines = 1)
            }
        }
        val preview = day.items.take(4)
        val extra = (day.items.size - 3).coerceAtLeast(0)
        Row(
            Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {}
                .clickable(onClick = onOpen),
            horizontalArrangement = Arrangement.spacedBy(Spacing.tile),
        ) {
            preview.forEachIndexed { index, item ->
                val showMore = index == 3 && day.items.size > 4
                Box(
                    Modifier
                        .weight(1f)
                        .aspectRatio(1f)
                        .clip(TileShape),
                ) {
                    TrashThumbPreview(item, showPlayBadge = !showMore)
                    if (showMore) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.6f)),
                            Alignment.Center,
                        ) {
                            Text("+$extra", style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            repeat(4 - preview.size) {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TrashDayPanelThumb(day: TrashDay, folded: Boolean) {
    val palette = LocalPalette.current
    val first = day.items.firstOrNull() ?: return
    val second = day.items.getOrNull(1)
    if (folded || second == null) {
        Box(Modifier.size(48.dp).clip(TileShape)) {
            TrashThumbPreview(first, showPlayBadge = false)
            if (folded) {
                Text(
                    stringResource(R.string.trash_day_short_days, day.daysLeft),
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(3.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(PhotoLabelColor)
                        .padding(vertical = 1.dp),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    } else {
        // Stacked two-photo thumbnail matching the open Fold panel drawings.
        Box(Modifier.size(48.dp)) {
            Box(
                Modifier
                    .size(40.dp)
                    .align(Alignment.TopEnd)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.raised),
            ) {
                TrashThumbPreview(second, showPlayBadge = false)
            }
            Box(
                Modifier
                    .size(40.dp)
                    .align(Alignment.BottomStart)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.card)
                    .padding(1.dp)
                    .clip(RoundedCornerShape(9.dp)),
            ) {
                TrashThumbPreview(first, showPlayBadge = false)
            }
        }
    }
}

@Composable
private fun TrashThumbPreview(item: TrashedImage, showPlayBadge: Boolean) {
    val palette = LocalPalette.current
    when (item.original.mediaType) {
        MediaType.VIDEO -> {
            Box(Modifier.fillMaxSize()) {
                VideoFrame(item.file, "Trash.videoTile", Modifier.fillMaxSize())
                if (showPlayBadge) {
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(MarkInset)
                            .clip(MaterialTheme.shapes.small)
                            .background(PhotoLabelColor)
                            .padding(horizontal = 5.dp, vertical = 3.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(14.dp), tint = Color.White)
                    }
                }
            }
        }
        MediaType.AUDIO, MediaType.FILE -> {
            Box(Modifier.fillMaxSize().background(palette.raised), Alignment.Center) {
                Icon(painterResource(iconOf(item.original)), null, Modifier.size(24.dp), tint = palette.muted)
            }
        }
        MediaType.IMAGE -> {
            TracedAsyncImage(File(item.file.path), "Trash.tile", null, Modifier.fillMaxSize(), tile = true)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrashDayDetail(
    day: TrashDay,
    today: LocalDate,
    locale: Locale,
    activeTab: TrashDayTab,
    tabItems: List<TrashedImage>,
    selected: Set<String>,
    selectedTargets: List<TrashedImage>,
    audio: AudioPlayback,
    openFold: Boolean,
    snackbar: SnackbarHostState?,
    onBack: () -> Unit,
    onSelectTab: (TrashDayTab) -> Unit,
    onSelect: (TrashedImage) -> Unit,
    onSelectAll: (List<TrashedImage>, Boolean) -> Unit,
    onClearSelection: () -> Unit,
    onRestore: (List<TrashedImage>) -> Unit,
    onAskDelete: (List<TrashedImage>) -> Unit,
    onOpenFullSize: (TrashedImage) -> Unit,
    onScrolled: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val title = formatDayTitle(context, day.date, today, locale)
    val countText = pluralStringResource(R.plurals.trash_section_files, day.items.size, day.items.size)
    val sizeText = Formatter.formatShortFileSize(context, day.totalBytes)
    val daysLeftText = pluralStringResource(R.plurals.trash_tile_days_left, day.daysLeft.toInt(), day.daysLeft)
    val daySummary = stringResource(R.string.trash_day_summary, countText, sizeText, daysLeftText)
    var menuOpen by remember { mutableStateOf(false) }
    val allSelected = tabItems.isNotEmpty() && tabItems.all { it.file.path in selected }

    val overflowMenu: @Composable () -> Unit = {
        Box {
            IconButton({ menuOpen = true }) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.trash_more_options))
            }
            DropdownMenu(menuOpen, { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (allSelected) R.string.deselect_all else R.string.select_all)) },
                    onClick = {
                        menuOpen = false
                        onSelectAll(tabItems, !allSelected)
                    },
                )
                if (selected.isEmpty() && !openFold && tabItems.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.restore, tabItems.size)) },
                        onClick = {
                            menuOpen = false
                            onRestore(tabItems)
                        },
                    )
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        val barWindowInsets = if (openFold) WindowInsets(0, 0, 0, 0) else WindowInsets.statusBars
        if (selected.isNotEmpty()) {
            val selCount = pluralStringResource(R.plurals.trash_section_files, selectedTargets.size, selectedTargets.size)
            val selSize = Formatter.formatShortFileSize(context, selectedTargets.sumOf { it.original.size })
            val selAnnounced = pluralStringResource(R.plurals.trash_selection_announced, selectedTargets.size, selectedTargets.size, selSize)
            TopAppBar(
                windowInsets = barWindowInsets,
                navigationIcon = {
                    IconButton(onClearSelection) {
                        Icon(Icons.Filled.Close, stringResource(R.string.trash_clear_selection))
                    }
                },
                title = {
                    Text(
                        stringResource(R.string.trash_selection_summary, selCount, selSize),
                        Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = selAnnounced
                        },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = { overflowMenu() },
            )
        } else {
            TopAppBar(
                windowInsets = barWindowInsets,
                navigationIcon = {
                    if (!openFold) {
                        IconButton(onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                        }
                    }
                },
                title = {
                    Column {
                        Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(daySummary, style = MaterialTheme.typography.bodySmall, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = { overflowMenu() },
            )
        }

        if (day.availableTabs.size > 1) {
            val sizeTabs = day.availableTabs.map { tab ->
                val tabLabel = stringResource(tab.label)
                val tabCount = day.itemsFor(tab).size
                SizeTab(
                    name = tabLabel,
                    detail = tabCount.toString(),
                    spoken = "$tabLabel, $tabCount",
                )
            }
            val selectedIndex = day.availableTabs.indexOf(activeTab).coerceAtLeast(0)
            SizeTabs(
                tabs = sizeTabs,
                selected = selectedIndex,
                onSelect = { onSelectTab(day.availableTabs[it]) },
            )
        }

        if (!openFold && selected.isNotEmpty()) {
            Text(
                formatTrashedOn(context, day.date, today, locale, daysLeftText),
                Modifier.padding(start = Spacing.margin, end = Spacing.margin, top = 10.dp, bottom = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.muted,
            )
        }

        val gridState = rememberSaveable(day.date.toString(), activeTab.name, saver = LazyGridState.Saver) {
            LazyGridState()
        }
        LaunchedEffect(gridState) {
            snapshotFlow { gridState.firstVisibleItemIndex }.collect { index ->
                if (index > 0) onScrolled()
            }
        }

        val visualItems = remember(tabItems, activeTab) {
            when (activeTab) {
                TrashDayTab.AUDIO, TrashDayTab.FILES -> emptyList()
                TrashDayTab.ALL -> tabItems.filter { it.original.mediaType in PHOTOS_AND_VIDEOS }
                else -> tabItems
            }
        }
        val audioItems = remember(tabItems, activeTab) {
            when (activeTab) {
                TrashDayTab.AUDIO, TrashDayTab.ALL -> tabItems.filter { it.original.mediaType == MediaType.AUDIO }
                else -> emptyList()
            }
        }
        val fileItems = remember(tabItems, activeTab) {
            when (activeTab) {
                TrashDayTab.FILES, TrashDayTab.ALL -> tabItems.filter { it.original.mediaType == MediaType.FILE }
                else -> emptyList()
            }
        }

        LazyVerticalGrid(
            columns = adaptiveGridCells(),
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("trashGrid"),
            state = gridState,
            contentPadding = PaddingValues(horizontal = Spacing.margin, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.tile),
            verticalArrangement = Arrangement.spacedBy(Spacing.tile),
        ) {
            if (visualItems.isNotEmpty()) {
                trashMediaTiles(visualItems, selected, onSelect, onOpenFullSize)
            }
            val hasListItems = audioItems.isNotEmpty() || fileItems.isNotEmpty()
            if (activeTab == TrashDayTab.ALL && visualItems.isNotEmpty() && hasListItems) {
                item(key = "audio-and-files-header", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        stringResource(R.string.trash_audio_and_files),
                        Modifier
                            .padding(top = 12.dp, bottom = 4.dp)
                            .semantics { heading() },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (audioItems.isNotEmpty()) {
                trashAudioRows(audioItems, selected, audio, onSelect, onOpenFullSize)
            }
            if (fileItems.isNotEmpty()) {
                trashFileRows(fileItems, selected, onSelect, onOpenFullSize)
            }
        }

        if (audio.loaded != null) {
            AudioMiniPlayer(audio, openWith = false)
        }
        if (snackbar != null) {
            AppSnackbarHost(snackbar)
        }

        // Actions: on open Fold they move into FoldBottomBar via ActionBar -> FoldPageActions.
        val actions = when {
            selected.isNotEmpty() -> listOf(
                PageAction(
                    text = stringResource(R.string.restore, selectedTargets.size),
                    style = ActionStyle.MAIN,
                    icon = UndoIcon,
                    foldWidth = 210.dp,
                    onClick = { onRestore(selectedTargets) },
                ),
                PageAction(
                    text = stringResource(R.string.delete_selected, selectedTargets.size),
                    style = ActionStyle.OTHER,
                    destructive = true,
                    foldWidth = 160.dp,
                    onClick = { onAskDelete(selectedTargets) },
                ),
            )
            openFold && tabItems.isNotEmpty() -> listOf(
                PageAction(
                    text = stringResource(R.string.restore, tabItems.size),
                    style = ActionStyle.MAIN,
                    icon = UndoIcon,
                    foldWidth = 352.dp,
                    onClick = { onRestore(tabItems) },
                ),
            )
            else -> emptyList()
        }
        if (actions.isNotEmpty()) {
            ActionBar(actions)
        } else if (openFold) {
            FoldPageActions(emptyList())
        }
    }
}

/**
 * Small photo/video/sticker tile kept in TrashScreen while #717 rebuilds the shared review tiles.
 * Shows size at bottom-left, video duration at top-left, selected ring + check at top-right, and expand icon at bottom-right.
 */
@OptIn(ExperimentalFoundationApi::class)
private fun LazyGridScope.trashMediaTiles(
    items: List<TrashedImage>,
    selected: Set<String>,
    onSelect: (TrashedImage) -> Unit,
    onOpenFullSize: (TrashedImage) -> Unit,
) {
    items(items, key = { it.file.path }) { item ->
        val context = LocalContext.current
        val isSelected = item.file.path in selected
        val open = stringResource(R.string.action_open_full_size)
        val sizeText = Formatter.formatShortFileSize(context, item.original.size)
        val duration = if (item.isVideo) rememberDuration(item.file) else null
        val details = if (item.isVideo) videoDetails(item.original.size, duration) else sizeText
        val description = stringResource(R.string.tile_description, File(item.original.path).name, details)
        val ringModifier = if (isSelected) Modifier.ring(MaterialTheme.colorScheme.primary) else Modifier
        Box(
            Modifier
                .aspectRatio(1f)
                .clip(TileShape)
                .then(ringModifier)
                .combinedClickable(
                    role = Role.Checkbox,
                    onClick = { onSelect(item) },
                    onLongClick = { onOpenFullSize(item) },
                    onLongClickLabel = open,
                )
                .semantics {
                    contentDescription = description
                    this.selected = isSelected
                    customActions = listOf(
                        CustomAccessibilityAction(open) {
                            onOpenFullSize(item)
                            true
                        },
                    )
                },
        ) {
            if (item.isVideo) {
                VideoFrame(item.file, "Trash.videoTile", Modifier.fillMaxSize())
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(MarkInset)
                        .clearAndSetSemantics {}
                        .clip(MaterialTheme.shapes.small)
                        .background(PhotoLabelColor)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(14.dp), tint = Color.White)
                    if (duration != null) Text(duration, color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
            } else {
                TracedAsyncImage(File(item.file.path), "Trash.tile", null, Modifier.fillMaxSize(), tile = true)
            }
            if (isSelected) {
                SelectedCheck(Modifier.align(Alignment.TopEnd).padding(MarkInset))
            }
            PhotoLabel(
                sizeText,
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(MarkInset)
                    .clearAndSetSemantics {},
            )
            // Expand button: 48 dp target inside the tile; clearAndSetSemantics before clickable so TalkBack keeps one stop per tile.
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(48.dp)
                    .clearAndSetSemantics {}
                    .clickable(onClick = { onOpenFullSize(item) }),
                Alignment.BottomEnd,
            ) {
                Box(
                    Modifier
                        .padding(MarkInset)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(PhotoLabelColor),
                    Alignment.Center,
                ) {
                    Icon(ExpandIcon, null, Modifier.size(16.dp), tint = Color.White)
                }
            }
        }
    }
}

private fun LazyGridScope.trashAudioRows(
    items: List<TrashedImage>,
    selected: Set<String>,
    playback: AudioPlayback,
    onSelect: (TrashedImage) -> Unit,
    onOpenFullSize: (TrashedImage) -> Unit,
) {
    items(items, key = { it.file.path }, span = { GridItemSpan(maxLineSpan) }) { item ->
        AudioRow(
            file = item.original,
            durationMs = rememberAudioLength(item.file),
            selected = item.file.path in selected,
            playback = playback,
            playPath = item.file.path,
            onToggle = { onSelect(item) },
            onHold = { onOpenFullSize(item) },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun LazyGridScope.trashFileRows(
    items: List<TrashedImage>,
    selected: Set<String>,
    onSelect: (TrashedImage) -> Unit,
    onOpenFullSize: (TrashedImage) -> Unit,
) {
    items(items, key = { it.file.path }, span = { GridItemSpan(maxLineSpan) }) { item ->
        val context = LocalContext.current
        val palette = LocalPalette.current
        val isSelected = item.file.path in selected
        val name = File(item.original.path).name
        val folder = storageRelative("${File(item.original.path).parent}/").trimEnd('/')
        val size = Formatter.formatShortFileSize(context, item.original.size)
        val description = stringResource(R.string.tile_description, name, "$folder, $size")
        val open = stringResource(R.string.action_open_full_size)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (isSelected) palette.raised else Color.Transparent)
                .combinedClickable(
                    role = Role.Checkbox,
                    onClick = { onSelect(item) },
                    onLongClick = { onOpenFullSize(item) },
                    onLongClickLabel = open,
                )
                .clearAndSetSemantics {
                    contentDescription = description
                    this.selected = isSelected
                    customActions = listOf(
                        CustomAccessibilityAction(open) {
                            onOpenFullSize(item)
                            true
                        },
                    )
                }
                .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp), Alignment.Center) {
                Icon(painterResource(iconOf(item.original)), null, Modifier.size(24.dp), tint = palette.muted)
            }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodyLarge, color = palette.text)
                if (folder.isNotEmpty()) {
                    Text(folder, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.bodySmall, color = palette.muted)
                }
            }
            Text(size, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = palette.text)
            if (isSelected) {
                Spacer(Modifier.width(8.dp))
                SelectedCheck()
            } else {
                Box(
                    Modifier
                        .size(48.dp)
                        .clearAndSetSemantics {}
                        .clickable(onClick = { onOpenFullSize(item) }),
                    Alignment.Center,
                ) {
                    Icon(ExpandIcon, null, Modifier.size(20.dp), tint = palette.muted)
                }
            }
        }
    }
}

@Composable
private fun TrashFullSizeHost(
    start: TrashedImage,
    tabItems: List<TrashedImage>,
    selected: Set<String>,
    now: Instant,
    onSelect: (TrashedImage) -> Unit,
    onClose: () -> Unit,
) {
    when (start.original.mediaType) {
        MediaType.AUDIO -> {
            val audioItems = tabItems.filter { it.original.mediaType == MediaType.AUDIO }
            val byPath = audioItems.associateBy { it.file.path }
            val views = audioItems.map { FileView(it.file.path, it.original, fileKind(it.original.path)) }
            AudioFullSize(views, start.file.path, selected, onToggle = { path -> byPath[path]?.let(onSelect) }, onClose = onClose) { file ->
                byPath[file.path]?.let { DaysLeft(it, now) }
            }
        }
        MediaType.FILE -> {
            val fileItems = tabItems.filter { it.original.mediaType == MediaType.FILE }
            val byPath = fileItems.associateBy { it.file.path }
            val views = fileItems.map { FileView(it.file.path, it.original, fileKind(it.original.path)) }
            FileFullSize(views, start.file.path, selected, onToggle = { path -> byPath[path]?.let(onSelect) }, onClose = onClose) { file ->
                byPath[file.path]?.let { DaysLeft(it, now) }
            }
        }
        MediaType.IMAGE, MediaType.VIDEO -> {
            val visualItems = tabItems.filter { it.original.mediaType in PHOTOS_AND_VIDEOS }
            val playback = rememberVideoPlayback()
            val paths = visualItems.map { it.file.path }
            LaunchedEffect(paths) { if (playback.loaded != null && playback.loaded !in paths) playback.stop() }
            val image: @Composable (Int) -> Unit = { page ->
                visualItems.getOrNull(page)?.let { item ->
                    if (item.isVideo) {
                        val read = rememberLengthRead(item.file)
                        VideoPage(item.file, "Trash.fullSize", playback, read == NO_LENGTH, onClose, autoplay = read != null)
                    } else {
                        ZoomableImage(item.file.path, onClose)
                    }
                }
            }
            FullSizeViewer(
                paths,
                start.file.path,
                onClose = onClose,
                image = image,
                onPage = { if (playback.loaded != paths.getOrNull(it)) playback.stop() },
                shareable = false,
                original = { visualItems.getOrNull(it)?.original?.path ?: paths[it] },
            ) { page ->
                val item = visualItems.getOrNull(page) ?: return@FullSizeViewer
                FullSizeToggle(item.file.path in selected, stringResource(R.string.tile_selected), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary) { onSelect(item) }
                FullSizeBar(item.original.path, item.favorite, playback = playback.takeIf { item.isVideo }) {
                    if (item.isVideo) {
                        val read = rememberLengthRead(item.file)
                        val length = read?.takeIf { it != NO_LENGTH }
                        VideoControls(playback, item.file, "Trash.fullSize", length, unreadable = read == NO_LENGTH)
                        Text(videoDetails(item.original.size, length?.let(::formatLength)), color = Color.White, style = MaterialTheme.typography.bodyMedium)
                    }
                    DaysLeft(item, now)
                }
            }
        }
    }
}

@Composable
private fun DaysLeft(item: TrashedImage, now: Instant) {
    val left = daysLeft(item.purgeAt, now)
    Text(pluralStringResource(R.plurals.trash_tile_days_left, left.toInt(), left), color = Color.White, style = MaterialTheme.typography.bodyMedium)
}

private val TrashedImage.isVideo get() = original.mediaType == MediaType.VIDEO

private fun formatDayTitle(context: Context, date: LocalDate, today: LocalDate, locale: Locale): String = when (date) {
    today -> context.getString(R.string.trash_day_today)
    today.minusDays(1) -> context.getString(R.string.trash_day_yesterday)
    else -> formatDayMonth(date, today, locale)
}

private fun formatDayMonth(date: LocalDate, today: LocalDate, locale: Locale): String {
    val skeleton = if (date.year == today.year) "dMMMM" else "dMMMMy"
    val pattern = DateFormat.getBestDateTimePattern(locale, skeleton) ?: "d MMMM"
    return date.format(DateTimeFormatter.ofPattern(pattern, locale))
}

private fun formatTrashedOn(context: Context, date: LocalDate, today: LocalDate, locale: Locale, daysLeftText: String): String = when (date) {
    today -> context.getString(R.string.trash_trashed_on_today, daysLeftText)
    today.minusDays(1) -> context.getString(R.string.trash_trashed_on_yesterday, daysLeftText)
    else -> context.getString(R.string.trash_trashed_on_date, formatDayMonth(date, today, locale), daysLeftText)
}

/** Undo arrow icon from the redesign specification. */
private val UndoIcon: ImageVector = ImageVector.Builder("Undo", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(12.5f, 8f)
        curveTo(9.85f, 8f, 7.45f, 8.99f, 5.6f, 10.6f)
        lineTo(2f, 7f)
        verticalLineTo(16f)
        horizontalLineTo(11f)
        lineTo(7.38f, 12.38f)
        curveTo(8.77f, 11.22f, 10.54f, 10.5f, 12.5f, 10.5f)
        curveTo(16.04f, 10.5f, 19.05f, 12.81f, 20.1f, 16f)
        lineTo(22.47f, 15.22f)
        curveTo(21.08f, 11.03f, 17.15f, 8f, 12.5f, 8f)
        close()
    }
}.build()

/** Diagonal expand arrows icon for opening full size (docs/redesign/README.md). */
private val ExpandIcon: ImageVector = ImageVector.Builder("Expand", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(15f, 3f)
        lineTo(17.3f, 5.3f)
        lineTo(14.41f, 8.17f)
        lineTo(15.83f, 9.59f)
        lineTo(18.7f, 6.7f)
        lineTo(21f, 9f)
        verticalLineTo(3f)
        close()
        moveTo(3f, 9f)
        lineTo(5.3f, 6.7f)
        lineTo(8.17f, 9.59f)
        lineTo(9.59f, 8.17f)
        lineTo(6.7f, 5.3f)
        lineTo(9f, 3f)
        horizontalLineTo(3f)
        close()
        moveTo(9f, 21f)
        lineTo(6.7f, 18.7f)
        lineTo(9.59f, 15.83f)
        lineTo(8.17f, 14.41f)
        lineTo(5.3f, 17.3f)
        lineTo(3f, 15f)
        verticalLineTo(21f)
        close()
        moveTo(21f, 15f)
        lineTo(18.7f, 17.3f)
        lineTo(15.83f, 14.41f)
        lineTo(14.41f, 15.83f)
        lineTo(17.3f, 18.7f)
        lineTo(15f, 21f)
        horizontalLineTo(21f)
        close()
    }
}.build()

/** Delete-forever bin icon for "Empty the trash" at the foot of the open Fold panel (docs/redesign/fold.py). */
private val EmptyTrashIcon: ImageVector = ImageVector.Builder("EmptyTrash", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.NonZero) {
        moveTo(6f, 19f)
        curveTo(6f, 20.1f, 6.9f, 21f, 8f, 21f)
        horizontalLineTo(16f)
        curveTo(17.1f, 21f, 18f, 20.1f, 18f, 19f)
        verticalLineTo(7f)
        horizontalLineTo(6f)
        verticalLineTo(19f)
        close()
        moveTo(8.46f, 11.88f)
        lineTo(9.87f, 10.47f)
        lineTo(12f, 12.59f)
        lineTo(14.12f, 10.47f)
        lineTo(15.53f, 11.88f)
        lineTo(13.41f, 14f)
        lineTo(15.53f, 16.12f)
        lineTo(14.12f, 17.53f)
        lineTo(12f, 15.41f)
        lineTo(9.88f, 17.53f)
        lineTo(8.47f, 16.12f)
        lineTo(10.59f, 14f)
        lineTo(8.46f, 11.88f)
        close()
        moveTo(15.5f, 4f)
        lineTo(14.5f, 3f)
        horizontalLineTo(9.5f)
        lineTo(8.5f, 4f)
        horizontalLineTo(5f)
        verticalLineTo(6f)
        horizontalLineTo(19f)
        verticalLineTo(4f)
        close()
    }
}.build()
