// "Compress" on Storage (docs/design.md §8): the selection compared before and after, the level or the caps, and what is lost.
package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.compress.busy
import io.github.bert0ns.anteater.compress.target
import io.github.bert0ns.anteater.pipeline.ScanProgress
import java.io.File
import kotlin.math.roundToInt

/** What the compare page asks of the model. */
class CompareActions(
    val onClose: () -> Unit = {},
    val onLevel: (CompressionLevel) -> Unit = {},
    val onResolution: (ResolutionCap) -> Unit = {},
    val onFrameRate: (FrameRateCap) -> Unit = {},
    /** Shows another of the compared videos. */
    val onVideo: (Int) -> Unit = {},
    /** Compresses now, or later with a schedule. */
    val onConfirm: (BatchSchedule?) -> Unit = {},
    /** Reads the list again, after it could not be read. */
    val onRetry: () -> Unit = {},
)

/**
 * The stateful page: reads the list when it opens, after a scan and when a batch starts or ends, so a file that is gone
 * leaves the counts. With nothing left of the selection it closes. [onConfirmed] runs once, when a batch is queued.
 */
@Composable
fun ComparePage(model: CompressViewModel, progress: ScanProgress?, onClose: () -> Unit, onConfirmed: () -> Unit, modifier: Modifier = Modifier) {
    val state by model.state.collectAsStateWithLifecycle()
    val batches by model.batches.state.collectAsStateWithLifecycle()
    val busy = batches.busy
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(progress != null, busy) { model.refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.refresh() }
    val videos = state.tab == CompressTab.VIDEOS
    if (state.loaded && (if (videos) state.videoSelected else state.selected).isEmpty()) LaunchedEffect(Unit) { onClose() }
    if (!videos) ClearFullSizeImagesOnExit()
    CompareContent(
        state,
        busy,
        CompareActions(
            onClose = onClose,
            onLevel = model::chooseLevel,
            onResolution = model::chooseResolution,
            onFrameRate = model::chooseFrameRate,
            onVideo = model::selectVideoPreviewTab,
            onRetry = model::refresh,
            onConfirm = { schedule ->
                if (if (videos) model.confirmVideos(schedule) else model.confirm(schedule)) {
                    // The originals go to the trash, so it is as strong as trashing in the review.
                    if (schedule == null) haptics.performHapticFeedback(Haptic.TRASH.type)
                    onConfirmed()
                }
            },
        ),
        modifier,
    )
}

@Composable
fun CompareContent(state: CompressState, busy: Boolean, actions: CompareActions, modifier: Modifier = Modifier) {
    val videos = state.tab == CompressTab.VIDEOS
    val count = if (videos) state.videosToCompress.size else state.photosToCompress.size
    val staying = if (videos) state.videoSkips.total else state.photoSkips.total
    val title = when {
        count == 0 -> stringResource(R.string.nav_compress)
        // Some of the selection stays: as Storage's button writes it.
        staying > 0 -> stringResource(R.string.storage_compress_of, count, count + staying)
        else -> pluralStringResource(if (videos) R.plurals.compress_video_summary_confirm else R.plurals.compress_summary_confirm, count, count)
    }
    var scheduling by rememberSaveable { mutableStateOf(false) }
    val openFold = isOpenFold()
    Column(modifier.fillMaxSize()) {
        PageTitle(Icons.Filled.Close, stringResource(R.string.close), title, actions.onClose)
        if (!state.loaded && state.failed) {
            Column(Modifier.readableWidth().fillMaxWidth().padding(Spacing.margin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.compare_list_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Button(actions.onRetry, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.compare_retry)) }
            }
        } else if (!state.loaded) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(Spacing.margin))
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Spacing.margin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (videos) VideoComparison(state, busy, openFold, actions) else PhotoComparison(state, busy, openFold, actions)
            }
        }
        if (state.loaded && count > 0) {
            if (!openFold) HorizontalDivider()
            ActionBar(
                listOf(
                    PageAction(title) { actions.onConfirm(null) },
                    PageAction(stringResource(R.string.scan_schedule), ActionStyle.OTHER, foldWidth = 160.dp) { scheduling = true },
                ),
            )
        }
    }
    if (scheduling) CompressScheduleSheet({ scheduling = false }) { actions.onConfirm(it) }
}

/** The title of a page that covers the navigation, after the button that leaves it. */
@Composable
internal fun PageTitle(icon: ImageVector, description: String, title: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick) { Icon(icon, description) }
        Text(title, Modifier.weight(1f).padding(start = 12.dp, end = 12.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
    }
}

/** The comparison across the page, and under it what is [chosen] beside what is [lost]: in one column, or in two on the open Fold. */
@Composable
private fun CompareLayout(openFold: Boolean, comparison: @Composable () -> Unit, chosen: @Composable () -> Unit, lost: @Composable () -> Unit) {
    if (openFold) {
        comparison()
        Row(Modifier.padding(horizontal = Spacing.margin), horizontalArrangement = Arrangement.spacedBy(Spacing.margin)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { chosen() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { lost() }
        }
    } else {
        Column(Modifier.readableWidth().padding(horizontal = Spacing.margin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            comparison()
            chosen()
            lost()
        }
    }
}

/** The height of the before and after: the drawn one, or less in a short window, so the level stays on screen. */
@Composable
private fun comparisonHeight(openFold: Boolean, video: Boolean): Dp {
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    return if (openFold) {
        min(if (video) 250.dp else 330.dp, window * 0.4f)
    } else {
        min(if (video) 262.dp else 236.dp, window * 0.38f)
    }
}

@Composable
private fun PhotoComparison(state: CompressState, busy: Boolean, openFold: Boolean, actions: CompareActions) {
    val haptics = LocalHapticFeedback.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val line = remember { mutableFloatStateOf(0.5f) }
    // A photo keeps its zoom while the user looks at another.
    val zooms = remember { HashMap<String, Zoom>() }
    val samples = state.summary?.samples.orEmpty()
    val current = tab.coerceIn(0, (samples.size - 1).coerceAtLeast(0))
    val height = comparisonHeight(openFold, video = false)
    val count = state.photosToCompress.size
    CompareLayout(
        openFold,
        comparison = {
            val sample = samples.getOrNull(current)
            if (sample != null) PhotoBeforeAfter(sample, state.summary!!.level, zooms.getOrPut(sample.photo.path) { Zoom(IntSize(sample.photo.width, sample.photo.height)) }, line, height, openFold, tiled = samples.none { it.preview is SampleResult.Loading })
        },
        chosen = {
            if (samples.isNotEmpty()) {
                when (samples[current].preview) {
                    SampleResult.Loading -> {
                        if (busy) PreviewsWait() else Text(stringResource(R.string.compress_preview_loading), style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is SampleResult.Failed -> Text(stringResource(R.string.compress_preview_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    is SampleResult.Ready -> Unit
                }
                Thumbnails(
                    samples.size,
                    current,
                    description = { index ->
                        val item = samples[index]
                        val before = fileSize(item.photo.size)
                        when (val preview = item.preview) {
                            SampleResult.Loading -> stringResource(R.string.compress_compare_tab_loading, index + 1, samples.size, before)
                            is SampleResult.Ready -> stringResource(R.string.compress_compare_tab_ready, index + 1, samples.size, before, fileSize(preview.file.length()))
                            is SampleResult.Failed -> stringResource(R.string.compress_compare_tab_failed, index + 1, samples.size, before)
                        }
                    },
                    onSelect = { tab = it },
                    hint = stringResource(if (openFold) R.string.compare_hint_fold_photos else R.string.compare_hint_photos),
                ) { TracedAsyncImage(File(samples[it].photo.path), "Compare.thumb", null, Modifier.fillMaxSize(), tile = true) }
            }
            Segments(CompressionLevel.entries, state.level, { it.title() }, description = { it.detail() }) {
                haptics.performHapticFeedback(Haptic.TICK.type)
                actions.onLevel(it)
            }
            if (count > 0) {
                val saving = state.estimatedSaving(state.level)
                val limit = state.level.maxPixels
                Sizes(
                    state.photosToCompress.sumOf { it.size },
                    saving,
                    if (limit == null) stringResource(R.string.compare_saving_full, fileSize(saving)) else stringResource(R.string.compare_saving_limit, fileSize(saving), (limit / 1_000_000).toInt()),
                )
            }
        },
        lost = {
            val skips = state.photoSkips
            if (skips.total > 0) PhotoSkipped(skips, state.takenBySmallest)
            if (count > 0) LossWarning(state, state.lossCounts(state.level))
        },
    )
}

/** One photo before and after: under a draggable line, or side by side on the open Fold, zoomed together. */
@Composable
private fun PhotoBeforeAfter(sample: Sample, level: CompressionLevel, zoom: Zoom, line: MutableFloatState, height: Dp, openFold: Boolean, tiled: Boolean) {
    val photo = sample.photo
    val original = File(photo.path)
    val copy = (sample.preview as? SampleResult.Ready)?.file
    val after = target(photo.width, photo.height, level)
    val before = stringResource(R.string.compress_preview_before_description) + "\n" + photoFacts(photo.size, photo.width, photo.height)
    val compressed = copy?.let { stringResource(R.string.compare_compressed_photo) + "\n" + photoFacts(it.length(), after.width, after.height) }
    if (openFold) {
        SideBySide(
            height,
            before = { modifier ->
                CompareBox(zoom, line, null, stringResource(R.string.compress_preview_before_description), compare = false, modifier) { TiledImage(original, zoom, Modifier.fillMaxSize(), tiled) }
            },
            after = { modifier ->
                CompareBox(zoom, line, null, stringResource(R.string.compare_compressed_photo), compare = false, modifier) { if (copy != null) TiledImage(copy, zoom, Modifier.fillMaxSize(), tiled) }
            },
            beforeLabel = before,
            afterLabel = compressed,
        )
    } else {
        Box {
            // The photo is fitted, never cropped: the card color fills what it leaves of the box.
            CompareSlider(original, copy, zoom, line, null, tiled, Modifier.height(height).clip(MaterialTheme.shapes.medium).background(LocalPalette.current.card))
            CornerLabels(before, compressed)
        }
    }
}

@Composable
private fun photoFacts(size: Long, width: Int, height: Int) = stringResource(R.string.compare_photo_facts, fileSize(size), (width.toLong() * height / 1_000_000.0).roundToInt().coerceAtLeast(1))

@Composable
private fun VideoComparison(state: CompressState, busy: Boolean, openFold: Boolean, actions: CompareActions) {
    val haptics = LocalHapticFeedback.current
    val line = remember { mutableFloatStateOf(0.5f) }
    // By video, not by tab: a change of the caps can change which videos are compared.
    val zooms = remember { HashMap<String, Zoom>() }
    // Storage's grid is gone when the page shows, so there are no loops to wait for.
    val loops = remember { LoopPlayers() }
    val previews = state.videoPreviews
    val current = state.activeVideoPreviewTab.coerceIn(0, (previews.size - 1).coerceAtLeast(0))
    val item = previews.getOrNull(current)
    val clip = (item?.state as? VideoPreviewState.Ready)?.clip
    // Above the two layouts, so opening or closing the Fold keeps the players.
    val playback = if (item != null && clip != null) rememberPreviewPlayback(File(item.video.path), clip, loops) else null
    val height = comparisonHeight(openFold, video = true)
    val count = state.videosToCompress.size
    CompareLayout(
        openFold,
        comparison = {
            if (item != null) {
                val zoom = zooms.getOrPut(item.video.path) { Zoom(IntSize(item.video.width, item.video.height), VIDEO_MAX_ZOOM) }
                key(item.video.path) { VideoBeforeAfterBox(state, item, playback, zoom, line, height, openFold) }
            }
        },
        chosen = {
            if (item != null) {
                when (val preview = item.state) {
                    VideoPreviewState.Idle, VideoPreviewState.Loading -> {
                        if (busy) PreviewsWait() else Text(stringResource(R.string.compress_video_preview_loading), style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is VideoPreviewState.Refused -> Text(stringResource(R.string.compress_video_preview_refused, pluralStringResource(preview.reason.plural(), 1, 1)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    is VideoPreviewState.Ready -> if (playback?.failed == true) {
                        Text(stringResource(R.string.compress_video_preview_play_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    } else if (!preview.clip.canCompareSplit) {
                        Text(stringResource(R.string.compress_video_preview_alone), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Thumbnails(
                    previews.size,
                    current,
                    description = { index ->
                        val video = previews[index].video
                        stringResource(R.string.compress_video_compare_tab_description, index + 1, previews.size, fileSize(video.size), fileSize(video.estimatedBytes(state.resolution, state.frameRate)))
                    },
                    onSelect = actions.onVideo,
                    hint = stringResource(if (openFold) R.string.compare_hint_fold_videos else R.string.compare_hint_videos),
                ) { VideoFrame(File(previews[it].video.path), "Compare.thumb", Modifier.fillMaxSize(), small = true) }
            }
            if (count > 0) {
                val saving = state.estimatedVideoSaving()
                Sizes(state.videosToCompress.sumOf { it.size }, saving, stringResource(R.string.compare_saving_videos, fileSize(saving)))
            }
            SegmentsHeading(stringResource(R.string.compare_resolution_max))
            Segments(ResolutionCap.entries, state.resolution, { it.title() }) {
                haptics.performHapticFeedback(Haptic.TICK.type)
                actions.onResolution(it)
            }
            SegmentsHeading(stringResource(if (openFold) R.string.compare_frame_rate_max_short else R.string.compare_frame_rate_max))
            Segments(FrameRateCap.entries, state.frameRate, { it.title() }) {
                haptics.performHapticFeedback(Haptic.TICK.type)
                actions.onFrameRate(it)
            }
        },
        lost = {
            val skips = state.videoSkips
            if (skips.total > 0) VideoSkipped(skips)
            if (count > 0) {
                VideoLossWarning(state.videosToCompress.count { it.slowMotion != null }, state.retentionDays)
                val hdr = state.videosToCompress.count { it.transfer == HdrTransfer.HLG }
                if (hdr > 0) Note(pluralStringResource(R.plurals.compress_video_hdr_kept, hdr, hdr))
                Note(stringResource(R.string.compress_video_summary_caps))
                Note(stringResource(R.string.compress_video_summary_time))
            }
        },
    )
}

/** A few seconds of one video before and after, with its pause button: under a draggable line, or side by side on the open Fold. */
@Composable
private fun VideoBeforeAfterBox(state: CompressState, item: VideoPreviewItem, playback: PreviewPlayback?, zoom: Zoom, line: MutableFloatState, height: Dp, openFold: Boolean) {
    val video = item.video
    val shortSide = minOf(video.width, video.height)
    val fps = video.frameRate.roundToInt()
    val plan = video.plan(state.resolution, state.frameRate)
    val before = stringResource(R.string.compress_preview_before_description) + "\n" + stringResource(R.string.compare_video_facts, fileSize(video.size), shortSide, fps)
    val after = stringResource(R.string.compare_compressed_video) + "\n" +
        stringResource(R.string.compare_video_facts_about, fileSize(video.estimatedBytes(state.resolution, state.frameRate)), plan.shortSide ?: shortSide, plan.fps ?: fps)
    Box {
        if (openFold) {
            val live = playback?.takeIf { !it.failed }
            val split = live?.clip?.canCompareSplit == true
            SideBySide(
                height,
                before = { VideoSide(video, live, if (split) live?.players?.getOrNull(0) else null, zoom, line, stringResource(R.string.compress_preview_before_description), it) },
                after = { VideoSide(video, live, live?.players?.lastOrNull(), zoom, line, stringResource(R.string.compare_compressed_video), it) },
                beforeLabel = before,
                afterLabel = after,
            )
        } else {
            VideoCompareSlider(video, playback, zoom, line, Modifier.height(height).clip(MaterialTheme.shapes.medium).background(LocalPalette.current.card), shaped = false)
            CornerLabels(before, after)
        }
        if (playback != null && playback.ready && !playback.failed) {
            Box(Modifier.align(Alignment.BottomEnd).padding(Spacing.card).background(PhotoLabelColor, CircleShape)) {
                IconButton(playback::toggle) {
                    Icon(if (playback.playing) Pause else Icons.Filled.PlayArrow, stringResource(if (playback.playing) R.string.video_pause else R.string.video_play), tint = Color.White)
                }
            }
        }
    }
}

/** One side of the open Fold's comparison: the frame, and over it what [player] plays. A tap pauses and plays both. */
@Composable
private fun VideoSide(video: CompressibleVideo, playback: PreviewPlayback?, player: Player?, zoom: Zoom, line: MutableFloatState, description: String, modifier: Modifier) {
    val tap = remember(playback, playback?.ready) { if (playback?.ready == true) ({ playback.toggle() }) else null }
    CompareBox(zoom, line, null, description, compare = false, modifier, tap) {
        ClipStill(video, zoom)
        if (playback != null && player != null) key(player) { PlayerLayer(playback, player, video, zoom) }
    }
}

@Composable
private fun SideBySide(height: Dp, before: @Composable (Modifier) -> Unit, after: @Composable (Modifier) -> Unit, beforeLabel: String, afterLabel: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.tile)) {
        Box(Modifier.weight(1f)) {
            before(Modifier.height(height))
            PhotoLabel(beforeLabel, Modifier.padding(Spacing.card))
        }
        Box(Modifier.weight(1f)) {
            after(Modifier.height(height))
            if (afterLabel != null) PhotoLabel(afterLabel, Modifier.padding(Spacing.card))
        }
    }
}

/** What is on each side of the line, at the top corners, each in its own half. */
@Composable
private fun CornerLabels(before: String, after: String?) {
    Row(Modifier.fillMaxWidth().padding(Spacing.card), horizontalArrangement = Arrangement.spacedBy(Spacing.card)) {
        Box(Modifier.weight(1f)) { PhotoLabel(before) }
        Box(Modifier.weight(1f), Alignment.TopEnd) { if (after != null) PhotoLabel(after) }
    }
}

/** The compared files, one thumbnail each when there is more than one, and how to use the comparison. */
@Composable
private fun Thumbnails(count: Int, selected: Int, description: @Composable (Int) -> String, onSelect: (Int) -> Unit, hint: String, thumbnail: @Composable (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (count > 1) {
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.card)) {
                for (index in 0 until count) {
                    val text = description(index)
                    Box(
                        Modifier
                            .size(60.dp)
                            .selectable(index == selected, role = Role.Tab) {
                                if (index != selected) {
                                    haptics.performHapticFeedback(Haptic.TICK.type)
                                    onSelect(index)
                                }
                            }
                            .semantics { contentDescription = text }
                            .then(if (index == selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, TileShape) else Modifier)
                            .padding(4.dp)
                            .clip(MaterialTheme.shapes.small),
                    ) { thumbnail(index) }
                }
            }
        }
        Text(hint, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.muted)
    }
}

@Composable
private fun SegmentsHeading(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)

/** One choice of a few, side by side. With large text the check goes, and the filled button alone says which. */
@Composable
private fun <T> Segments(options: List<T>, selected: T, label: @Composable (T) -> String, description: @Composable (T) -> String? = { null }, onSelect: (T) -> Unit) {
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        options.forEachIndexed { index, option ->
            val state = description(option)
            SegmentedButton(
                option == selected,
                { if (option != selected) onSelect(option) },
                SegmentedButtonDefaults.itemShape(index, options.size),
                Modifier.heightIn(min = 48.dp).fillMaxHeight().semantics { if (state != null) stateDescription = state },
                colors = SegmentedButtonDefaults.colors(activeContainerColor = MaterialTheme.colorScheme.primary, activeContentColor = MaterialTheme.colorScheme.onPrimary),
                contentPadding = if (large) PaddingValues(horizontal = 4.dp) else SegmentedButtonDefaults.ContentPadding,
                icon = { if (!large) SegmentedButtonDefaults.Icon(option == selected) },
            ) {
                // Never a word broken in two: one line for each word, and smaller letters when a word does not fit.
                val text = label(option)
                val style = MaterialTheme.typography.labelLarge
                // Centered in a button another one's two lines made taller.
                Text(text, Modifier.wrapContentHeight(), textAlign = TextAlign.Center, maxLines = text.count { it == ' ' } + 1, autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = style.fontSize), style = style)
            }
        }
    }
}

/** What the selection takes now and would take, and what that saves. */
@Composable
private fun Sizes(before: Long, saving: Long, explanation: String) {
    val from = fileSize(before)
    val to = fileSize(before - saving)
    val spoken = stringResource(R.string.compare_sizes_description, from, to)
    Column {
        Text(stringResource(R.string.compare_sizes, from, to), Modifier.semantics { contentDescription = spoken }, style = MaterialTheme.typography.displaySmall)
        Text(explanation, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)

/** The selected photos the level leaves as they are, and why. */
@Composable
private fun PhotoSkipped(skips: PhotoSkips, takenBySmallest: Int) {
    Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(pluralStringResource(R.plurals.compare_photos_stay, skips.total, skips.total), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        if (skips.compressedAlready > 0) Text("• " + pluralStringResource(R.plurals.compare_photos_stay_compressed, skips.compressedAlready, skips.compressedAlready), style = MaterialTheme.typography.bodyMedium)
        if (skips.noSaving > 0) Text("• " + pluralStringResource(R.plurals.compare_photos_stay_no_saving, skips.noSaving, skips.noSaving), style = MaterialTheme.typography.bodyMedium)
        OtherSkips(skips.inQueue, skips.unread, skips.unsupported)
        if (takenBySmallest > 0) Text(pluralStringResource(R.plurals.compare_photos_smallest, takenBySmallest, takenBySmallest, CompressionLevel.SMALLEST.title()), style = MaterialTheme.typography.bodyMedium)
    }
}

/** The lines of a box of what stays for the selected files the list lacks. */
@Composable
internal fun OtherSkips(inQueue: Int, unread: Int, unsupported: Int) {
    if (inQueue > 0) Text("• " + pluralStringResource(R.plurals.compare_stay_in_queue, inQueue, inQueue), style = MaterialTheme.typography.bodyMedium)
    if (unread > 0) Text("• " + pluralStringResource(R.plurals.compare_stay_unread, unread, unread), style = MaterialTheme.typography.bodyMedium)
    if (unsupported > 0) Text("• " + pluralStringResource(R.plurals.compare_stay_unsupported, unsupported, unsupported), style = MaterialTheme.typography.bodyMedium)
}

/** How long a new page ignores taps. */
internal const val PAGE_SETTLE_MILLIS = 500L

/** Takes every touch while [on], so a second tap after a confirmation does not reach what is drawn under the finger (§8). */
internal fun Modifier.ignoringTaps(on: Boolean) = if (!on) {
    this
} else {
    pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } }
}
