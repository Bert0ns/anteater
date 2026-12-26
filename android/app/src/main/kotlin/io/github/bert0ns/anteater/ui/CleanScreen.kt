// Clean screen by type for phone and open Fold (docs/design.md §8, issue #723).
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.pipeline.DailyScan
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanProgress
import io.github.bert0ns.anteater.pipeline.ScheduledScan
import io.github.bert0ns.anteater.review.CategorySummary
import java.io.File
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime

/**
 * Clean page split by type (Photos, Videos, Audio, Files). On the phone it shows the scan bar, the four type tabs,
 * the freeable total with Start/Continue and the categories heaviest first. On the open Fold it hosts the foldable
 * category panel on the left (with the scan at its foot) and the live review page on the right.
 */
@Composable
fun CleanScreen(
    state: ReviewState,
    progress: ScanProgress?,
    heat: Heat?,
    compressing: Boolean,
    scheduled: List<ScheduledScan>,
    daily: DailyScan?,
    openFold: Boolean,
    onSelectTab: (CleanTab) -> Unit,
    onOpenCategory: (Category, MediaType) -> Unit,
    onScanImages: () -> Unit,
    onScanVideos: () -> Unit,
    onStopScan: () -> Unit,
    onScheduleScan: (ScanKind, LocalTime, Boolean) -> Unit,
    onCancelSchedule: (ScanKind) -> Unit,
    onToggleDaily: (Boolean) -> Unit,
    onChangeDaily: (LocalTime, Boolean) -> Unit,
    onOpenTrash: () -> Unit,
    onTogglePanelFolded: () -> Unit,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState? = null,
    // Temporary entry points until #724 moves Storage to the bottom bar.
    onOpenLargestVideos: (() -> Unit)? = null,
    onOpenLargestAudio: (() -> Unit)? = null,
    onOpenLargestFiles: (() -> Unit)? = null,
    onOpenOrganizeDownloads: (() -> Unit)? = null,
    categoryDetail: @Composable () -> Unit = {},
) {
    var scanSheetOpen by rememberSaveable { mutableStateOf(false) }
    var scheduleVideosOpen by rememberSaveable { mutableStateOf(false) }

    val tabs = buildCleanTabs(state, progress)
    val tab = state.cleanTab
    val mediaType = tab.mediaType
    val isVideoTab = tab == CleanTab.VIDEOS
    val scanNowForTab = {
        if (isVideoTab) onScanVideos() else onScanImages()
    }
    val tabLastScanAt = if (isVideoTab) state.lastScan?.videosAt else state.lastScan?.imagesAt
    // One place in the list for each tab.
    val listState = CleanTab.entries.map { key(it) { rememberLazyListState() } }[tab.ordinal]

    if (openFold) {
        CleanFoldContent(
            state = state,
            tabs = tabs,
            progress = progress,
            compressing = compressing,
            tabLastScanAt = tabLastScanAt,
            onSelectTab = onSelectTab,
            onOpenCategory = onOpenCategory,
            onScanTab = scanNowForTab,
            onStopScan = onStopScan,
            onOpenScanSheet = { scanSheetOpen = true },
            onScanVideos = onScanVideos,
            onScheduleVideos = { scheduleVideosOpen = true },
            onOpenTrash = onOpenTrash,
            onOpenLargestVideos = onOpenLargestVideos,
            onOpenLargestAudio = onOpenLargestAudio,
            onOpenLargestFiles = onOpenLargestFiles,
            onOpenOrganizeDownloads = onOpenOrganizeDownloads,
            onTogglePanelFolded = onTogglePanelFolded,
            categoryDetail = categoryDetail,
            snackbar = snackbar,
            listState = listState,
            modifier = modifier,
        )
    } else {
        CleanPhoneContent(
            state = state,
            tabs = tabs,
            progress = progress,
            compressing = compressing,
            tabLastScanAt = tabLastScanAt,
            onSelectTab = onSelectTab,
            onOpenCategory = onOpenCategory,
            onScanTab = scanNowForTab,
            onStopScan = onStopScan,
            onOpenScanSheet = { scanSheetOpen = true },
            onScanVideos = onScanVideos,
            onScheduleVideos = { scheduleVideosOpen = true },
            onOpenTrash = onOpenTrash,
            onOpenLargestVideos = onOpenLargestVideos,
            onOpenLargestAudio = onOpenLargestAudio,
            onOpenLargestFiles = onOpenLargestFiles,
            onOpenOrganizeDownloads = onOpenOrganizeDownloads,
            snackbar = snackbar,
            listState = listState,
            modifier = modifier,
        )
    }

    if (scanSheetOpen) {
        ScanSheet(
            progress = progress,
            heat = heat,
            compressing = compressing,
            imagesLastScanAt = state.lastScan?.imagesAt,
            videosLastScanAt = state.lastScan?.videosAt,
            scheduled = scheduled,
            daily = daily,
            openFold = openFold,
            onDismiss = { scanSheetOpen = false },
            onScanImages = onScanImages,
            onScanVideos = onScanVideos,
            onStop = onStopScan,
            onSchedule = onScheduleScan,
            onCancelSchedule = onCancelSchedule,
            onToggleDaily = onToggleDaily,
            onChangeDaily = onChangeDaily,
        )
    }

    if (scheduleVideosOpen) {
        ScheduleTimeSheet(
            target = ScheduleTarget.VIDEOS,
            initialTime = LocalTime.of(23, 0),
            initialCharging = false,
            onDismiss = { scheduleVideosOpen = false },
            onConfirm = { at, charging ->
                scheduleVideosOpen = false
                onScheduleScan(ScanKind.VIDEOS, at, charging)
            },
        )
    }
}

/**
 * Whether what [tab] holds is known. Not before Clean has loaded, and not for an empty tab while the scan that fills it
 * runs: it must not say "nothing to clean", or "0 B", before that is true.
 */
private fun known(state: ReviewState, tab: CleanTab, progress: ScanProgress?): Boolean = state.cleanLoaded && (state.cleanCategoriesFor(tab).isNotEmpty() || progress == null || (progress.kind == ScanKind.VIDEOS) != (tab == CleanTab.VIDEOS))

/** The last scan counted the videos and found none (#411). A report from before it counted them says nothing. */
private val ReviewState.noVideos: Boolean
    get() = lastScan?.videosFound == 0 && videos.isEmpty()

private val ReviewState.videosToScan: Boolean
    get() = cleanLoaded && !videoScanRan && !noVideos

@Composable
private fun buildCleanTabs(state: ReviewState, progress: ScanProgress?): List<SizeTab> {
    val context = LocalContext.current
    val waitingText = stringResource(R.string.clean_tab_waiting)
    val doneText = stringResource(R.string.clean_tab_done)
    val toScanText = stringResource(R.string.clean_tab_to_scan)
    return CleanTab.entries.map { tab ->
        val name = cleanTabName(tab)
        val categories = state.cleanCategoriesFor(tab)
        val bytes = state.freeableBytesFor(tab)
        val unindexed = when (tab) {
            CleanTab.PHOTOS -> state.indexEmpty
            CleanTab.AUDIO -> !state.audioIndexed
            CleanTab.FILES -> !state.filesIndexed
            CleanTab.VIDEOS -> false
        }
        when {
            tab == CleanTab.VIDEOS && state.videosToScan -> SizeTab(
                name = name,
                detail = toScanText,
                spoken = stringResource(R.string.clean_tab_spoken_state, name, toScanText),
            )
            !known(state, tab, progress) || (categories.isEmpty() && unindexed) -> SizeTab(
                name = name,
                detail = waitingText,
                spoken = stringResource(R.string.clean_tab_spoken_state, name, waitingText),
            )
            categories.isEmpty() -> SizeTab(
                name = name,
                detail = doneText,
                done = true,
                spoken = stringResource(R.string.clean_tab_spoken_state, name, doneText),
            )
            else -> {
                val formatted = Formatter.formatShortFileSize(context, bytes)
                SizeTab(
                    name = name,
                    detail = formatted,
                    spoken = stringResource(R.string.clean_tab_spoken, name, formatted),
                )
            }
        }
    }
}

@Composable
private fun cleanTabName(tab: CleanTab): String = stringResource(
    when (tab) {
        CleanTab.PHOTOS -> R.string.tab_photos
        CleanTab.VIDEOS -> R.string.tab_videos
        CleanTab.AUDIO -> R.string.tab_audio
        CleanTab.FILES -> R.string.tab_files
    },
)

@Composable
private fun freeableLabel(tab: CleanTab, hasProgress: Boolean): String = stringResource(
    when (tab) {
        CleanTab.PHOTOS -> if (hasProgress) R.string.clean_freeable_more_photos else R.string.clean_freeable_photos
        CleanTab.VIDEOS -> if (hasProgress) R.string.clean_freeable_more_videos else R.string.clean_freeable_videos
        CleanTab.AUDIO -> if (hasProgress) R.string.clean_freeable_more_audio else R.string.clean_freeable_audio
        CleanTab.FILES -> if (hasProgress) R.string.clean_freeable_more_files else R.string.clean_freeable_files
    },
)

@Composable
private fun countLabel(mediaType: MediaType, count: Int): String = pluralStringResource(
    when (mediaType) {
        MediaType.IMAGE -> R.plurals.review_photos
        MediaType.VIDEO -> R.plurals.review_videos
        MediaType.AUDIO -> R.plurals.review_audio
        MediaType.FILE -> R.plurals.review_files
    },
    count,
    count,
)

/** A temporary way to a page of the old tabs, until #724 gives Storage and Trash their place in the bottom bar. */
private data class LegacyEntry(val label: Int, val onClick: () -> Unit, val icon: ImageVector? = null)

private fun legacyEntries(
    state: ReviewState,
    onOpenLargestVideos: (() -> Unit)?,
    onOpenLargestAudio: (() -> Unit)?,
    onOpenLargestFiles: (() -> Unit)?,
    onOpenOrganizeDownloads: (() -> Unit)?,
    onOpenTrash: (() -> Unit)? = null,
): List<LegacyEntry> = if (!state.cleanLoaded) {
    emptyList()
} else {
    listOfNotNull(
        // Not before the categories: a list keeps its place by key, and would open scrolled down to these rows.
        when (state.cleanTab) {
            CleanTab.VIDEOS -> onOpenLargestVideos?.takeIf { state.videos.isNotEmpty() }?.let { LegacyEntry(R.string.videos_largest, it) }
            CleanTab.AUDIO -> onOpenLargestAudio?.takeIf { state.audioSummary.isNotEmpty() }?.let { LegacyEntry(R.string.audio_largest, it) }
            CleanTab.FILES -> onOpenLargestFiles?.takeIf { state.fileSummary.isNotEmpty() }?.let { LegacyEntry(R.string.files_largest, it) }
            CleanTab.PHOTOS -> null
        },
        onOpenOrganizeDownloads?.takeIf { state.cleanTab == CleanTab.FILES }?.let { LegacyEntry(R.string.organize_downloads, it) },
        onOpenTrash?.let { LegacyEntry(R.string.trash, it, Icons.Filled.Delete) },
    )
}

private fun LazyListScope.legacyRows(entries: List<LegacyEntry>, margin: Dp) {
    if (entries.isEmpty()) return
    item(key = "legacyDivider") { HorizontalDivider(Modifier.padding(horizontal = margin, vertical = 8.dp)) }
    items(entries, key = { it.label }) { LegacyRow(it, margin) }
}

@Composable
private fun LegacyRow(entry: LegacyEntry, margin: Dp) {
    val muted = LocalPalette.current.muted
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = entry.onClick)
            .padding(horizontal = margin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (entry.icon != null) Icon(entry.icon, null, Modifier.size(20.dp), tint = muted)
        Text(stringResource(entry.label), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = muted)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = muted)
    }
}

@Composable
private fun CleanPhoneContent(
    state: ReviewState,
    tabs: List<SizeTab>,
    progress: ScanProgress?,
    compressing: Boolean,
    tabLastScanAt: Long?,
    onSelectTab: (CleanTab) -> Unit,
    onOpenCategory: (Category, MediaType) -> Unit,
    onScanTab: () -> Unit,
    onStopScan: () -> Unit,
    onOpenScanSheet: () -> Unit,
    onScanVideos: () -> Unit,
    onScheduleVideos: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenLargestVideos: (() -> Unit)?,
    onOpenLargestAudio: (() -> Unit)?,
    onOpenLargestFiles: (() -> Unit)?,
    onOpenOrganizeDownloads: (() -> Unit)?,
    snackbar: SnackbarHostState?,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val tab = state.cleanTab
    val mediaType = tab.mediaType
    val categories = state.cleanCategoriesFor(tab)
    val bytes = state.freeableBytesFor(tab)
    val hasProgress = state.categorySessions.any { (screen, session) ->
        screen.mediaType == mediaType && (session.inProgress || session.finished)
    }
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT
    val entries = legacyEntries(state, onOpenLargestVideos, onOpenLargestAudio, onOpenLargestFiles, onOpenOrganizeDownloads)

    Column(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
        CleanPhoneTopBar(
            tab = tab,
            progress = progress,
            compressing = compressing,
            lastScanAt = tabLastScanAt,
            onScan = onScanTab,
            onStop = onStopScan,
            onOpenScanSheet = onOpenScanSheet,
            onOpenTrash = onOpenTrash,
        )
        SizeTabs(tabs = tabs, selected = tab.ordinal, onSelect = { onSelectTab(CleanTab.entries[it]) })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                tab == CleanTab.VIDEOS && state.videosToScan -> {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), Alignment.Center) {
                            VideosUnscannedState(
                                compressing = compressing || progress != null,
                                onScanVideos = onScanVideos,
                                onSchedule = onScheduleVideos,
                            )
                        }
                        entries.forEach { LegacyRow(it, Spacing.margin) }
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("cleanList")
                            .semantics {
                                if (categories.isNotEmpty()) {
                                    collectionInfo = CollectionInfo(rowCount = categories.size, columnCount = 1)
                                }
                            },
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        if (categories.isEmpty()) {
                            if (state.hasCleanedInSession && state.cleanTrashBytes > 0) {
                                item(key = "trashSummary") {
                                    CleanTrashSummaryRow(
                                        bytes = state.cleanTrashBytes,
                                        nextPurge = state.cleanTrashNextPurge,
                                        onClick = onOpenTrash,
                                    )
                                }
                            }
                            if (tab == CleanTab.VIDEOS && state.videosWaiting > 0) {
                                item(key = "videosWaiting") {
                                    VideosWaitingRow(count = state.videosWaiting, onClick = onOpenScanSheet)
                                }
                            }
                            item(key = "empty") {
                                CleanAllDoneState(
                                    tab = tab,
                                    known = known(state, tab, progress),
                                    indexEmpty = state.indexEmpty,
                                    audioIndexed = state.audioIndexed,
                                    filesIndexed = state.filesIndexed,
                                    noVideos = state.noVideos,
                                    onScan = onScanTab,
                                    compressing = compressing || progress != null,
                                )
                            }
                        } else {
                            item(key = "hero") {
                                val sizeText = Formatter.formatShortFileSize(context, bytes)
                                val label = freeableLabel(tab, hasProgress)
                                val buttonText = stringResource(if (hasProgress) R.string.clean_continue else R.string.clean_start)
                                val startTarget = categories.first().category
                                Column(Modifier.fillMaxWidth().padding(start = Spacing.margin, end = Spacing.margin, top = 12.dp, bottom = 8.dp)) {
                                    Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                                    if (largeText) {
                                        Text(sizeText, style = MaterialTheme.typography.displayMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(Modifier.height(8.dp))
                                        StartCleanButton(buttonText) { onOpenCategory(startTarget, mediaType) }
                                    } else {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                sizeText,
                                                Modifier.weight(1f),
                                                style = MaterialTheme.typography.displayMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                autoSize = TextAutoSize.StepBased(minFontSize = 28.sp, maxFontSize = MaterialTheme.typography.displayMedium.fontSize),
                                            )
                                            StartCleanButton(buttonText) { onOpenCategory(startTarget, mediaType) }
                                        }
                                    }
                                }
                            }
                            if (state.hasCleanedInSession && state.cleanTrashBytes > 0) {
                                item(key = "trashSummary") {
                                    CleanTrashSummaryRow(
                                        bytes = state.cleanTrashBytes,
                                        nextPurge = state.cleanTrashNextPurge,
                                        onClick = onOpenTrash,
                                    )
                                }
                            }
                            if (tab == CleanTab.VIDEOS && state.videosWaiting > 0) {
                                item(key = "videosWaiting") {
                                    VideosWaitingRow(count = state.videosWaiting, onClick = onOpenScanSheet)
                                }
                            }
                            itemsIndexed(categories, key = { _, summary -> summary.category.name }) { index, summary ->
                                val session = state.categorySessions[Screen.Category(summary.category, mediaType)]
                                CleanCategoryRow(
                                    summary = summary,
                                    mediaType = mediaType,
                                    session = session,
                                    index = index,
                                    onClick = { onOpenCategory(summary.category, mediaType) },
                                )
                            }
                        }
                        legacyRows(entries, Spacing.margin)
                    }
                }
            }
            if (snackbar != null) {
                Box(Modifier.align(Alignment.BottomCenter)) { AppSnackbarHost(snackbar) }
            }
        }
    }
}

@Composable
private fun StartCleanButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 56.dp).testTag("cleanStart"),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp))
    }
}

@Composable
private fun CleanPhoneTopBar(
    tab: CleanTab,
    progress: ScanProgress?,
    compressing: Boolean,
    lastScanAt: Long?,
    onScan: () -> Unit,
    onStop: () -> Unit,
    onOpenScanSheet: () -> Unit,
    onOpenTrash: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val locale = LocalConfiguration.current.locales[0]
    val numberFormat = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val isVideoTab = tab == CleanTab.VIDEOS

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(start = Spacing.margin, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF14181B))
                    .clearAndSetSemantics {},
                Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.mipmap.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            val topLine: String
            val bottomLine: String
            val spokenScanRow: String
            if (progress != null) {
                val phaseNum = Indexing.phaseNumber(progress.step, progress.kind)
                val phaseTotal = Indexing.phases(progress.kind)
                topLine = if (progress.waiting) {
                    stringResource(Indexing.scanName(progress.kind))
                } else {
                    stringResource(R.string.scan_bar_phase, stringResource(Indexing.phaseTitle(progress.step, progress.kind)), phaseNum, phaseTotal)
                }
                bottomLine = when {
                    progress.waiting -> stringResource(R.string.scan_starting)
                    progress.total > 0 -> listOfNotNull(
                        stringResource(R.string.scan_count_of, numberFormat.format(progress.done), numberFormat.format(progress.total)),
                        progress.leftMs?.let { formatShortTimeLeft(resources, it) },
                    ).joinToString(", ")
                    else -> stringResource(R.string.scan_progress_open, progress.done)
                }
                spokenScanRow = "$topLine. $bottomLine. ${stringResource(R.string.scan_open_sheet_action)}"
            } else {
                val formattedDate = formatScanDate(context, lastScanAt)
                topLine = stringResource(if (isVideoTab) R.string.scan_last_videos_label else R.string.scan_last_label)
                bottomLine = formattedDate
                spokenScanRow = stringResource(R.string.scan_date_spoken, formattedDate)
            }
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onOpenScanSheet)
                    .testTag("cleanScanHeader")
                    .semantics(mergeDescendants = true) { contentDescription = spokenScanRow },
                verticalArrangement = Arrangement.Center,
            ) {
                Text(topLine, style = MaterialTheme.typography.bodySmall, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(bottomLine, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(18.dp), tint = palette.text)
                }
            }
            if (progress != null) {
                val phaseNum = Indexing.phaseNumber(progress.step, progress.kind)
                val phaseTotal = Indexing.phases(progress.kind)
                val stopSpoken = progress.leftMs?.let {
                    stringResource(R.string.scan_btn_stop_time_spoken, phaseNum, phaseTotal, formatShortTimeLeft(resources, it))
                } ?: stringResource(R.string.scan_btn_stop_spoken, phaseNum, phaseTotal)
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(Haptic.KEEP.type)
                        onStop()
                    },
                    modifier = Modifier.size(48.dp).testTag("cleanScanAction"),
                ) {
                    Icon(StopCircleIcon, contentDescription = stopSpoken, tint = palette.text)
                }
            } else {
                val scanSpoken = stringResource(if (isVideoTab) R.string.scan_btn_videos_spoken else R.string.scan_btn_photos_spoken)
                IconButton(
                    onClick = onScan,
                    enabled = !compressing,
                    modifier = Modifier.size(48.dp).testTag("cleanScanAction"),
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = scanSpoken, tint = if (compressing) palette.muted else palette.text)
                }
            }
            IconButton(onClick = onOpenTrash, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.trash), tint = palette.text)
            }
        }
        if (progress != null) {
            val fraction = if (!progress.waiting && progress.total > 0) progress.done.toFloat() / progress.total else null
            ScanTongueLine(fraction, Modifier.padding(horizontal = Spacing.margin, vertical = 2.dp))
        }
    }
}

@Composable
private fun CleanTrashSummaryRow(bytes: Long, nextPurge: LocalDate?, onClick: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val locale = LocalConfiguration.current.locales[0]
    val sizeText = Formatter.formatShortFileSize(context, bytes)
    val summary = stringResource(R.string.clean_trash_summary, sizeText)
    val deletes = nextPurge?.let { date ->
        val res = if (date.dayOfMonth in setOf(1, 8, 11)) R.string.clean_trash_deletes_vowel else R.string.clean_trash_deletes
        stringResource(res, formatDayMonth(date, LocalDate.now(), locale))
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.margin, vertical = 8.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(palette.card)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Delete, null, Modifier.size(22.dp), tint = palette.muted)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = palette.text)) { append(summary) }
                if (deletes != null) {
                    append(" ")
                    withStyle(SpanStyle(color = palette.muted)) { append(deletes) }
                }
            },
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = palette.muted)
    }
}

@Composable
private fun VideosWaitingRow(count: Int, onClick: () -> Unit, compact: Boolean = false) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = if (compact) 12.dp else Spacing.margin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ClockIcon, null, Modifier.size(20.dp), tint = palette.muted)
        Text(
            pluralStringResource(R.plurals.videos_waiting, count, count),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = palette.muted,
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = palette.muted)
    }
}

@Composable
private fun CleanCategoryRow(
    summary: CategorySummary,
    mediaType: MediaType,
    session: CategorySession?,
    index: Int,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val name = categoryName(summary.category, mediaType)
    val countText = countLabel(mediaType, summary.count)
    val sizeText = Formatter.formatShortFileSize(context, summary.bytes)
    val subtitle = if (session != null && session.inProgress && session.pageCount > 1) {
        stringResource(R.string.review_page, session.pageNumber, session.pageCount)
    } else {
        countText
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                collectionItemInfo = CollectionItemInfo(rowIndex = index, rowSpan = 1, columnIndex = 0, columnSpan = 1)
            }
            .padding(horizontal = Spacing.margin, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryThumb(summary.category, mediaType, summary.samples, sizeDp = 54)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(sizeText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
    }
}

/** Stacked 2-photo/video thumbnail or rounded category icon for Clean rows and Fold panel rows. */
@Composable
private fun CategoryThumb(category: Category, mediaType: MediaType, samples: List<MediaRef>, sizeDp: Int) {
    val palette = LocalPalette.current
    val boxSize = sizeDp.dp
    if (mediaType in PHOTOS_AND_VIDEOS && samples.isNotEmpty()) {
        val frontSize = (sizeDp - 8).dp
        Box(Modifier.size(boxSize).clearAndSetSemantics {}) {
            val shown = samples.take(2)
            if (shown.size == 1) {
                Box(Modifier.fillMaxSize().clip(TileShape)) {
                    ThumbPicture(mediaType, File(shown[0].path))
                }
            } else {
                Box(
                    Modifier
                        .size(frontSize)
                        .align(Alignment.TopEnd)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.raised),
                ) {
                    ThumbPicture(mediaType, File(shown[1].path))
                }
                Box(
                    Modifier
                        .size(frontSize)
                        .align(Alignment.BottomStart)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.bg)
                        .padding(1.dp)
                        .clip(RoundedCornerShape(9.dp)),
                ) {
                    ThumbPicture(mediaType, File(shown[0].path))
                }
            }
        }
    } else {
        val iconRes = when (mediaType) {
            MediaType.VIDEO -> R.drawable.ic_file_video
            MediaType.AUDIO -> R.drawable.ic_file_audio
            MediaType.FILE -> if (category == Category.INSTALLED_APK) R.drawable.ic_file_apk else R.drawable.ic_file_document
            MediaType.IMAGE -> R.drawable.ic_file_image
        }
        Box(
            Modifier
                .size(boxSize)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.raised)
                .clearAndSetSemantics {},
            Alignment.Center,
        ) {
            Icon(painterResource(iconRes), null, Modifier.size(24.dp), tint = palette.muted)
        }
    }
}

@Composable
private fun ThumbPicture(mediaType: MediaType, file: File) {
    if (mediaType == MediaType.VIDEO) {
        VideoFrame(file, "Clean.thumb", Modifier.fillMaxSize(), small = true)
    } else {
        TracedAsyncImage(file, "Clean.thumb", null, Modifier.fillMaxSize(), tile = true)
    }
}

@Composable
private fun VideosUnscannedState(
    compressing: Boolean,
    onScanVideos: () -> Unit,
    onSchedule: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Column(
        modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(88.dp).clip(CircleShape).background(palette.card), Alignment.Center) {
            Icon(painterResource(R.drawable.ic_file_video), null, Modifier.size(36.dp), tint = palette.muted)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.clean_videos_unscanned_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.clean_videos_unscanned_body),
            style = MaterialTheme.typography.bodyMedium,
            color = palette.muted,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        // With a large font the second button goes under the first, instead of breaking its word.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onScanVideos,
                enabled = !compressing,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
            ) {
                Text(stringResource(R.string.scan_videos))
            }
            OutlinedButton(
                onClick = onSchedule,
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.text),
                border = BorderStroke(1.dp, palette.outline),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
            ) {
                Text(stringResource(R.string.scan_schedule))
            }
        }
    }
}

@Composable
private fun CleanAllDoneState(
    tab: CleanTab,
    known: Boolean,
    indexEmpty: Boolean,
    audioIndexed: Boolean,
    filesIndexed: Boolean,
    noVideos: Boolean,
    onScan: () -> Unit,
    compressing: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!known) return
    val palette = LocalPalette.current
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            indexEmpty && tab == CleanTab.PHOTOS -> {
                Text(stringResource(R.string.scan_empty), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Button(onClick = onScan, enabled = !compressing, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.scan_now))
                }
            }
            tab == CleanTab.AUDIO && !audioIndexed -> {
                Text(stringResource(R.string.audio_after_scan), style = MaterialTheme.typography.bodyMedium, color = palette.muted, textAlign = TextAlign.Center)
            }
            tab == CleanTab.VIDEOS && noVideos -> {
                Text(stringResource(R.string.videos_none_found), style = MaterialTheme.typography.bodyMedium, color = palette.muted, textAlign = TextAlign.Center)
            }
            tab == CleanTab.FILES && !filesIndexed -> {
                Text(stringResource(R.string.files_after_scan), style = MaterialTheme.typography.bodyMedium, color = palette.muted, textAlign = TextAlign.Center)
            }
            else -> {
                Box(Modifier.size(72.dp).clip(CircleShape).background(palette.keepc), Alignment.Center) {
                    Icon(Icons.Filled.Check, null, Modifier.size(32.dp), tint = palette.onkeepc)
                }
                val title = stringResource(
                    when (tab) {
                        CleanTab.PHOTOS -> R.string.clean_all_done_photos
                        CleanTab.VIDEOS -> R.string.clean_all_done_videos
                        CleanTab.AUDIO -> R.string.clean_all_done_audio
                        CleanTab.FILES -> R.string.clean_all_done_files
                    },
                )
                Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            }
        }
    }
}

/** One row in the open Fold's Clean panel: either a live category (unstarted or in progress) or a finished category. */
private data class FoldCategoryItem(
    val category: Category,
    val count: Int,
    val bytes: Long,
    val samples: List<MediaRef>,
    val session: CategorySession?,
    val finished: Boolean,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CleanFoldContent(
    state: ReviewState,
    tabs: List<SizeTab>,
    progress: ScanProgress?,
    compressing: Boolean,
    tabLastScanAt: Long?,
    onSelectTab: (CleanTab) -> Unit,
    onOpenCategory: (Category, MediaType) -> Unit,
    onScanTab: () -> Unit,
    onStopScan: () -> Unit,
    onOpenScanSheet: () -> Unit,
    onScanVideos: () -> Unit,
    onScheduleVideos: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenLargestVideos: (() -> Unit)?,
    onOpenLargestAudio: (() -> Unit)?,
    onOpenLargestFiles: (() -> Unit)?,
    onOpenOrganizeDownloads: (() -> Unit)?,
    onTogglePanelFolded: () -> Unit,
    categoryDetail: @Composable () -> Unit,
    snackbar: SnackbarHostState?,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val palette = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val tab = state.cleanTab
    val mediaType = tab.mediaType
    val isVideoTab = tab == CleanTab.VIDEOS
    val unscannedVideos = isVideoTab && state.videosToScan
    val known = known(state, tab, progress)
    val liveCategories = state.cleanCategoriesFor(tab)
    val bytes = state.freeableBytesFor(tab)
    val activeCategory = (state.screen as? Screen.Category)?.takeIf { it.mediaType == mediaType }?.category
    val hasProgress = state.categorySessions.any { (screen, session) ->
        screen.mediaType == mediaType && (session.inProgress || session.finished)
    }

    // Keep finished categories in their original place in the panel (v6-115) so rows never jump when completed.
    val panelItems = remember(liveCategories, state.categorySessions, state.stableCategoryOrder, tab, mediaType) {
        val liveByCategory = liveCategories.associateBy { it.category }
        val finishedByCategory = state.categorySessions.values
            .filter { it.screen.mediaType == mediaType && it.finished && it.screen.category !in liveByCategory }
            .associateBy { it.screen.category }
        val all = (liveByCategory.keys + finishedByCategory.keys).toList()
        val frozen = state.stableCategoryOrder[tab].orEmpty()
        val rank = frozen.withIndex().associate { (i, c) -> c to i }
        val ordered = all.sortedWith(
            compareBy<Category> { rank[it] ?: Int.MAX_VALUE }
                .thenByDescending { liveByCategory[it]?.bytes ?: finishedByCategory[it]?.trashedBytes ?: 0L }
                .thenBy { it.ordinal },
        )
        ordered.map { cat ->
            val live = liveByCategory[cat]
            if (live != null) {
                FoldCategoryItem(
                    category = cat,
                    count = live.count,
                    bytes = live.bytes,
                    samples = live.samples,
                    session = state.categorySessions[Screen.Category(cat, mediaType)],
                    finished = false,
                )
            } else {
                val session = finishedByCategory.getValue(cat)
                FoldCategoryItem(
                    category = cat,
                    count = session.trashedCount,
                    bytes = session.trashedBytes,
                    samples = session.samples,
                    session = session,
                    finished = true,
                )
            }
        }
    }

    var typeMenuOpen by remember { mutableStateOf(false) }

    FoldSplit(
        folded = state.panelFolded,
        onToggleFold = onTogglePanelFolded,
        panelHeader = {
            Column {
                if (unscannedVideos) {
                    Text(
                        stringResource(R.string.clean_videos_unscanned_header),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.clean_videos_unscanned_after),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    // Where the tab says "all done", "you can free up to 0 B" would say it badly.
                    val done = tabs[tab.ordinal].done
                    Text(
                        if (done) tabs[tab.ordinal].name else freeableLabel(tab, hasProgress),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when {
                            done -> stringResource(R.string.clean_nothing_header)
                            known -> Formatter.formatShortFileSize(context, bytes)
                            else -> stringResource(R.string.clean_tab_waiting)
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        color = palette.text,
                        maxLines = if (done) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        panelSubheader = { folded, openAlpha ->
            if (folded) {
                val activeTab = tabs[tab.ordinal]
                val spoken = stringResource(R.string.clean_fold_type_spoken, activeTab.name, activeTab.detail)
                val lineColor = MaterialTheme.colorScheme.onSurface
                Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp)
                            .clickable(role = Role.Button, onClick = { typeMenuOpen = true })
                            .testTag("foldTypeCell")
                            .semantics(mergeDescendants = true) { contentDescription = spoken }
                            .drawBehind {
                                val thickness = 3.dp.toPx()
                                drawRect(lineColor, Offset(0f, size.height - thickness), Size(size.width, thickness))
                            }
                            .padding(horizontal = 2.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(Modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                activeTab.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = MaterialTheme.typography.titleSmall.fontSize),
                            )
                            Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(14.dp), tint = palette.text)
                        }
                        Text(
                            activeTab.detail,
                            Modifier.clearAndSetSemantics {},
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted,
                            maxLines = 1,
                            softWrap = false,
                            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.bodySmall.fontSize),
                        )
                    }
                    DropdownMenu(expanded = typeMenuOpen, onDismissRequest = { typeMenuOpen = false }) {
                        CleanTab.entries.forEachIndexed { idx, entry ->
                            val itemTab = tabs[idx]
                            DropdownMenuItem(
                                text = {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        RadioButton(selected = entry == tab, onClick = null)
                                        Text(itemTab.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                        Text(itemTab.detail, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                                    }
                                },
                                onClick = {
                                    typeMenuOpen = false
                                    onSelectTab(entry)
                                },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Icon(ClockIcon, null, Modifier.size(20.dp), tint = palette.text)
                                    Text(stringResource(R.string.clean_fold_menu_scan), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                    Text(formatScanDate(context, tabLastScanAt), style = MaterialTheme.typography.bodySmall, color = palette.muted)
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = palette.muted)
                                }
                            },
                            onClick = {
                                typeMenuOpen = false
                                onOpenScanSheet()
                            },
                        )
                    }
                }
            } else {
                SizeTabs(
                    tabs = tabs,
                    selected = tab.ordinal,
                    onSelect = { onSelectTab(CleanTab.entries[it]) },
                    modifier = Modifier.alpha(openAlpha),
                )
            }
        },
        panelRows = { folded, openAlpha ->
            val entries = if (folded) emptyList() else legacyEntries(state, onOpenLargestVideos, onOpenLargestAudio, onOpenLargestFiles, onOpenOrganizeDownloads, onOpenTrash)
            if (unscannedVideos) {
                val unscannedCategories = state.videoCategories.ifEmpty {
                    listOf(Category.TAKES, Category.NEAR_DUPLICATE, Category.FORWARDED, Category.SHORT_CLIPS).map { CategorySummary(it, 0) }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 6.dp)
                        .semantics { collectionInfo = CollectionInfo(rowCount = unscannedCategories.size, columnCount = 1) },
                ) {
                    itemsIndexed(unscannedCategories, key = { _, item -> item.category.name }) { index, item ->
                        val name = categoryName(item.category, MediaType.VIDEO)
                        val notSearched = stringResource(
                            if (item.category == Category.FORWARDED) R.string.clean_videos_not_searched_m else R.string.clean_videos_not_searched_f,
                        )
                        FoldPanelRow(
                            selected = false,
                            folded = folded,
                            openAlpha = openAlpha,
                            leading = { CategoryThumb(item.category, MediaType.VIDEO, emptyList(), sizeDp = 48) },
                            title = name,
                            subtitle = notSearched,
                            index = index,
                            spokenDescription = "$name. $notSearched",
                            onClick = onOpenScanSheet,
                        )
                    }
                    legacyRows(entries, 16.dp)
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("foldPanelList")
                        .padding(vertical = 6.dp)
                        .semantics { collectionInfo = CollectionInfo(rowCount = panelItems.size, columnCount = 1) },
                ) {
                    if (!folded && isVideoTab && state.videosWaiting > 0) {
                        item(key = "foldVideosWaiting") {
                            VideosWaitingRow(count = state.videosWaiting, onClick = onOpenScanSheet, compact = true)
                        }
                    }
                    itemsIndexed(panelItems, key = { _, item -> item.category.name }) { index, item ->
                        val name = categoryName(item.category, mediaType)
                        val sizeText = Formatter.formatShortFileSize(context, item.bytes)
                        val countText = countLabel(mediaType, item.count)
                        val session = item.session
                        val subtitle: String
                        val spoken: String
                        when {
                            item.finished -> {
                                subtitle = stringResource(R.string.clean_panel_done, item.count)
                                spoken = stringResource(R.string.clean_panel_done_spoken, name, countText)
                            }
                            session != null && session.inProgress && session.pageCount > 1 -> {
                                subtitle = stringResource(R.string.clean_panel_subtitle, stringResource(R.string.review_page, session.pageNumber, session.pageCount), sizeText)
                                spoken = stringResource(R.string.clean_panel_progress_spoken, name, session.pageNumber, session.pageCount, sizeText)
                            }
                            else -> {
                                subtitle = stringResource(R.string.clean_panel_subtitle, countText, sizeText)
                                spoken = stringResource(R.string.clean_row_spoken, name, countText, sizeText)
                            }
                        }
                        FoldPanelRow(
                            selected = item.category == activeCategory,
                            folded = folded,
                            openAlpha = openAlpha,
                            leading = { CategoryThumb(item.category, mediaType, item.samples, sizeDp = 48) },
                            title = name,
                            subtitle = subtitle,
                            index = index,
                            badge = if (item.finished) {
                                { KeptMark() }
                            } else {
                                null
                            },
                            spokenDescription = spoken,
                            onClick = { onOpenCategory(item.category, mediaType) },
                            onLongClick = if (folded) ({ Toast.makeText(context, name, Toast.LENGTH_SHORT).show() }) else null,
                        )
                    }
                    legacyRows(entries, 16.dp)
                }
            }
        },
        panelFoot = { folded, openAlpha ->
            if (progress != null) {
                val phaseNum = Indexing.phaseNumber(progress.step, progress.kind)
                val phaseTotal = Indexing.phases(progress.kind)
                val fraction = if (!progress.waiting && progress.total > 0) progress.done.toFloat() / progress.total else null
                val stopSpoken = progress.leftMs?.let {
                    stringResource(R.string.scan_btn_stop_time_spoken, phaseNum, phaseTotal, formatShortTimeLeft(resources, it))
                } ?: stringResource(R.string.scan_btn_stop_spoken, phaseNum, phaseTotal)
                if (folded) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), Alignment.Center) {
                        ScanRingButton(
                            fraction = fraction,
                            minutesLabel = progress.leftMs?.let { formatMinutesChip(resources, it) },
                            spokenDescription = stopSpoken,
                            onStop = {
                                haptics.performHapticFeedback(Haptic.KEEP.type)
                                onStopScan()
                            },
                            onOpenSheet = onOpenScanSheet,
                        )
                    }
                } else {
                    val stageText = if (progress.waiting) {
                        stringResource(R.string.scan_starting)
                    } else {
                        stringResource(R.string.scan_fold_stage, phaseNum, phaseTotal)
                    }
                    val timeText = progress.leftMs?.let { formatShortTimeLeft(resources, it) }
                        ?: if (progress.waiting) "" else stringResource(R.string.scan_progress_open, progress.done)
                    FoldPanelFoot(
                        folded = false,
                        openAlpha = openAlpha,
                        progress = { ScanTongueLine(fraction) },
                        button = {
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(Haptic.KEEP.type)
                                    onStopScan()
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(StopCircleIcon, contentDescription = stopSpoken, tint = palette.text)
                            }
                        },
                        content = {
                            val openSheetAction = stringResource(R.string.scan_open_sheet_action)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button, onClick = onOpenScanSheet)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "$stageText. $timeText. $openSheetAction"
                                    },
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(stageText, style = MaterialTheme.typography.bodySmall, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (timeText.isNotEmpty()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(timeText, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(16.dp), tint = palette.text)
                                    }
                                }
                            }
                        },
                    )
                }
            } else {
                val scanSpoken = stringResource(if (isVideoTab) R.string.scan_btn_videos_spoken else R.string.scan_btn_photos_spoken)
                val openSheetAction = stringResource(R.string.scan_open_sheet_action)
                val formattedDate = formatScanDate(context, tabLastScanAt)
                FoldPanelFoot(
                    folded = folded,
                    openAlpha = openAlpha,
                    button = {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .combinedClickable(
                                    onClick = { if (!compressing) onScanTab() },
                                    onLongClick = onOpenScanSheet,
                                    role = Role.Button,
                                )
                                .semantics {
                                    contentDescription = scanSpoken
                                    customActions = listOf(
                                        CustomAccessibilityAction(openSheetAction) {
                                            onOpenScanSheet()
                                            true
                                        },
                                    )
                                },
                            Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, tint = if (compressing) palette.muted else palette.text)
                        }
                    },
                    content = {
                        val dateSpoken = stringResource(R.string.scan_date_spoken, formattedDate)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button, onClick = onOpenScanSheet)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = dateSpoken
                                },
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                stringResource(if (isVideoTab) R.string.scan_video_short_label else R.string.scan_last_label),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(formattedDate, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(16.dp), tint = palette.text)
                            }
                        }
                    },
                )
            }
        },
        modifier = modifier,
    ) {
        when {
            unscannedVideos -> {
                FoldPageActions(emptyList())
                SnackbarBox(snackbar) {
                    VideosUnscannedState(
                        compressing = compressing || progress != null,
                        onScanVideos = onScanVideos,
                        onSchedule = onScheduleVideos,
                    )
                }
            }
            state.screen is Screen.Category -> {
                categoryDetail()
            }
            else -> {
                FoldPageActions(emptyList())
                SnackbarBox(snackbar) {
                    CleanAllDoneState(
                        tab = tab,
                        known = known,
                        indexEmpty = state.indexEmpty,
                        audioIndexed = state.audioIndexed,
                        filesIndexed = state.filesIndexed,
                        noVideos = state.noVideos,
                        onScan = onScanTab,
                        compressing = compressing || progress != null,
                    )
                }
            }
        }
    }
}

/** [content] in the middle of an empty detail, with the snackbar below it: an Undo must not wait for a review page. */
@Composable
private fun SnackbarBox(snackbar: SnackbarHostState?, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        content()
        if (snackbar != null) AppSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}
