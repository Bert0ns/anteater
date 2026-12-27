// The pages of Clean with nothing to show, and what says whether that is true (docs/design.md §8, issue #725).
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.pipeline.DailyScan
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanProgress
import io.github.bert0ns.anteater.trash.totalBytes

/** The kind of scan that fills the tab. */
private val CleanTab.scanKind: ScanKind get() = if (this == CleanTab.VIDEOS) ScanKind.VIDEOS else ScanKind.IMAGES

/** The scan that runs fills [tab]. */
internal fun filling(tab: CleanTab, progress: ScanProgress?): Boolean = progress?.kind == tab.scanKind

/** The scan that runs fills [tab] and is the first that does, so what the tab shows is what was found so far. */
internal fun ReviewState.firstScanRunning(tab: CleanTab, progress: ScanProgress?): Boolean = filling(tab, progress) && (if (tab == CleanTab.VIDEOS) lastScan?.videosAt else lastScan?.imagesAt) == null

/** The last scan counted the videos and found none (#411). A report from before it counted them says nothing. */
internal val ReviewState.noVideos: Boolean
    get() = lastScan?.videosFound == 0 && videos.isEmpty()

/** The last scan that fills [tab] was stopped or failed. */
private fun ReviewState.stopped(tab: CleanTab): Boolean = lastScanFailed || tab.scanKind in unfinishedScans

/**
 * Whether [tab] holds nothing to clean, and that is true: not before the index is read, not while the scan that fills it
 * runs, not before that scan has reached its end, and not while videos wait for theirs. Skipped files stay in their
 * category, so a tab with only those left is not empty.
 */
internal fun ReviewState.nothingToClean(tab: CleanTab, progress: ScanProgress?): Boolean = cleanCategoriesFor(tab).isEmpty() && !filling(tab, progress) && scanResultsReady(tab)

/** A zero size can be shown once the scan for the tab has completed. */
internal fun ReviewState.scanResultsReady(tab: CleanTab): Boolean {
    if (!cleanLoaded) return false
    val report = lastScan?.takeUnless { stopped(tab) } ?: return false
    if (tab == CleanTab.VIDEOS && noVideos) return true
    return when (tab) {
        CleanTab.PHOTOS -> report.imagesAt != null
        CleanTab.VIDEOS -> videoScanRan && report.videosAt != null && videosWaiting == 0
        // A report of a version that did not count them goes by the index: with none there, no step may have run.
        CleanTab.AUDIO -> report.imagesAt != null && (audioIndexed || report.audioFound != null)
        CleanTab.FILES -> report.imagesAt != null && (filesIndexed || report.filesFound != null)
    }
}

/** The type that a page with nothing to clean offers next: the heaviest one ready, videos only once they were scanned. */
private fun ReviewState.nextTab(from: CleanTab): CleanTab? = CleanTab.entries
    .filter { it != from && cleanCategoriesFor(it).isNotEmpty() && (it != CleanTab.VIDEOS || videoScanRan) }
    .maxByOrNull(::freeableBytesFor)

/** The app's icon, as in the drawings: the foreground on the icon's own near black. */
@Composable
internal fun AppIcon(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(Color(0xFF14181B))
            .clearAndSetSemantics {},
        Alignment.Center,
    ) {
        Image(painterResource(R.mipmap.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(size * 4 / 3))
    }
}

/** The total of the space freed, which leads to its page (#586). */
@Composable
internal fun SpaceFreedPill(bytes: Long, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Surface(
        onClick = onClick,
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
                Formatter.formatShortFileSize(LocalContext.current, bytes),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = palette.keep,
            )
            Text(stringResource(R.string.trash_freed_so_far), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = palette.muted)
        }
    }
}

/**
 * What Clean shows beside the category list when [tab] has no candidates. Nothing while its scan runs or before Clean has
 * loaded. On the open Fold the panel lists the other types, so the page offers no switch to them.
 */
@Composable
internal fun CleanEmptyPage(
    state: ReviewState,
    tab: CleanTab,
    progress: ScanProgress?,
    daily: DailyScan?,
    openFold: Boolean,
    compressing: Boolean,
    onScan: () -> Unit,
    onSelectTab: (CleanTab) -> Unit,
    onOpenStorage: () -> Unit,
    onOpenSpaceFreed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.cleanLoaded || filling(tab, progress)) return
    val stopped = state.stopped(tab)
    val muted = LocalPalette.current.muted

    @Composable
    fun Note(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = muted, textAlign = TextAlign.Center)

    @Composable
    fun ScanAgain(text: Int) {
        Note(text)
        Button(onClick = onScan, enabled = !compressing && progress == null, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(if (tab == CleanTab.VIDEOS) R.string.scan_videos else R.string.scan_now))
        }
    }

    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        when {
            !stopped && tab == CleanTab.VIDEOS && state.noVideos -> Note(R.string.videos_none_found)
            state.nothingToClean(tab, progress) -> NothingToClean(state, tab, progress, daily, openFold, onSelectTab, onOpenStorage, onOpenSpaceFreed)
            !stopped && tab == CleanTab.PHOTOS && state.indexEmpty -> ScanAgain(R.string.scan_empty)
            !stopped && tab == CleanTab.AUDIO && !state.audioIndexed -> Note(R.string.audio_after_scan)
            !stopped && tab == CleanTab.FILES && !state.filesIndexed -> Note(R.string.files_after_scan)
            // The row above says how many wait, and leads to their scan.
            !stopped && tab == CleanTab.VIDEOS && state.videosWaiting > 0 -> Unit
            else -> ScanAgain(R.string.clean_scan_unfinished)
        }
    }
}

@Composable
internal fun CleanWelcomePane() {
    val muted = LocalPalette.current.muted
    Column(
        Modifier.widthIn(max = 440.dp).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(64.dp)
        Text(
            stringResource(R.string.clean_welcome_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(stringResource(R.string.clean_welcome_scan), style = MaterialTheme.typography.bodyLarge, color = muted, textAlign = TextAlign.Center)
        Text(stringResource(R.string.clean_welcome_review), style = MaterialTheme.typography.bodyMedium, color = muted, textAlign = TextAlign.Center)
    }
}

@Composable
private fun NothingToClean(
    state: ReviewState,
    tab: CleanTab,
    progress: ScanProgress?,
    daily: DailyScan?,
    openFold: Boolean,
    onSelectTab: (CleanTab) -> Unit,
    onOpenStorage: () -> Unit,
    onOpenSpaceFreed: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val all = CleanTab.entries.all { state.nothingToClean(it, progress) }
    // "Every night, while charging" only where that is what happens.
    val atNight = daily != null && daily.charging && (daily.at.hour >= 20 || daily.at.hour < 6)
    val analysed = when {
        all -> state.imagesAtNight && state.videosAtNight
        tab == CleanTab.VIDEOS -> state.videosAtNight
        else -> state.imagesAtNight
    }
    val nightly = atNight && analysed
    val body = when {
        all -> if (nightly) R.string.clean_done_all_nightly else R.string.clean_done_all_later
        tab == CleanTab.PHOTOS -> if (nightly) R.string.clean_done_photos_nightly else R.string.clean_done_photos_later
        tab == CleanTab.VIDEOS -> if (nightly) R.string.clean_done_videos_nightly else R.string.clean_done_videos_later
        tab == CleanTab.AUDIO -> if (nightly) R.string.clean_done_audio_nightly else R.string.clean_done_audio_later
        else -> if (nightly) R.string.clean_done_files_nightly else R.string.clean_done_files_later
    }
    val title = when {
        all -> R.string.clean_nothing_header
        tab == CleanTab.PHOTOS -> R.string.clean_all_done_photos
        tab == CleanTab.VIDEOS -> R.string.clean_all_done_videos
        tab == CleanTab.AUDIO -> R.string.clean_all_done_audio
        else -> R.string.clean_all_done_files
    }

    Box(Modifier.padding(bottom = 12.dp).size(96.dp).clearAndSetSemantics {}) {
        Box(Modifier.size(96.dp).background(palette.card, CircleShape), Alignment.Center) { AppIcon(56.dp) }
        Box(
            Modifier.align(Alignment.BottomEnd).size(38.dp).border(3.dp, palette.bg, CircleShape).padding(3.dp).background(palette.keepc, CircleShape),
            Alignment.Center,
        ) {
            Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = palette.onkeepc)
        }
    }
    Text(
        stringResource(title),
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineSmall.copy(fontSize = 28.sp, lineHeight = 34.sp),
        textAlign = TextAlign.Center,
    )
    Text(stringResource(body), Modifier.widthIn(max = 340.dp), style = MaterialTheme.typography.bodyLarge, color = palette.muted, textAlign = TextAlign.Center)
    Spacer(Modifier.height(0.dp))
    val freed = state.spaceFreed?.totalBytes() ?: 0L
    if (freed > 0L) SpaceFreedPill(freed, onOpenSpaceFreed)
    val next = if (openFold) null else state.nextTab(tab)
    val outlined = ButtonDefaults.outlinedButtonColors(contentColor = palette.text)
    val border = BorderStroke(1.dp, palette.outline)
    val storage = stringResource(R.string.clean_see_storage)
    if (next == null) {
        OutlinedButton(onOpenStorage, Modifier.heightIn(min = 48.dp), colors = outlined, border = border) { Text(storage, textAlign = TextAlign.Center) }
    } else {
        val switch = when (next) {
            CleanTab.PHOTOS -> R.string.clean_switch_photos
            CleanTab.VIDEOS -> R.string.clean_switch_videos
            CleanTab.AUDIO -> R.string.clean_switch_audio
            CleanTab.FILES -> R.string.clean_switch_files
        }
        OutlinedButton({ onSelectTab(next) }, Modifier.heightIn(min = 48.dp), colors = outlined, border = border) {
            Text(stringResource(switch, Formatter.formatShortFileSize(context, state.freeableBytesFor(next))), textAlign = TextAlign.Center)
        }
        TextButton(onOpenStorage, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = palette.text)) { Text(storage, textAlign = TextAlign.Center) }
    }
}
