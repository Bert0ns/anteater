// What the pages of compressing share (docs/design.md §8): the panels of the queue, the sheets and what a comparison says.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.CompressRefusal
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.Refusal
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.compress.VideoRefusal
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.pipeline.ScanProgress
import kotlin.math.roundToInt

@Composable
internal fun CompressionLevel.title() = stringResource(
    when (this) {
        CompressionLevel.HIGH -> R.string.compress_level_high
        CompressionLevel.BALANCED -> R.string.compress_level_balanced
        CompressionLevel.SMALLEST -> R.string.compress_level_smallest
    },
)

/** "JPEG 90, full resolution": the numbers come from the level, so the text cannot drift from what is done. */
@Composable
internal fun CompressionLevel.detail(): String {
    val limit = maxPixels ?: return stringResource(R.string.compress_level_detail_full, quality)
    return stringResource(R.string.compress_level_detail_limit, quality, (limit / 1_000_000).toInt())
}

@Composable
internal fun fileSize(bytes: Long) = Formatter.formatShortFileSize(LocalContext.current, bytes)

/** What a batch of the queue asks of the model, by the batch's id (#580). */
class BatchActions(
    val onPause: (Long) -> Unit = {},
    val onResume: (Long) -> Unit = {},
    val onEnd: (Long) -> Unit = {},
    /** Resumes the paused batch later instead of now. */
    val onScheduleResume: (Long, BatchSchedule) -> Unit = { _, _ -> },
    val onStartNow: (Long) -> Unit = {},
    val onCancelSchedule: (Long) -> Unit = {},
    /** Closes the result. */
    val onDismiss: (Long) -> Unit = {},
)

/** A batch's panel, inside its card on the queue page. */
private fun Modifier.panel() = fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelButtons(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }

/** A batch that waits for the ones before it: the files left, and Pause, which keeps it out of the job until Resume. */
@Composable
internal fun QueuedPanel(batch: BatchState.Queued, onPause: () -> Unit, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    Column(modifier.panel(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.compress_queued), style = MaterialTheme.typography.titleMedium)
            val left = batch.total - batch.done
            Text(pluralStringResource(R.plurals.compress_scheduled_left, left, left, batch.total))
            if (batch.done > 0) Text(stringResource(R.string.compress_saved, fileSize(batch.savedBytes)))
        }
        OutlinedButton({
            haptics.performHapticFeedback(Haptic.TICK.type)
            onPause()
        }) { Text(stringResource(R.string.compress_pause)) }
    }
}

/** The sheet of [SupportedFormats], which Storage opens from its menu too. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SupportedFormatsSheet(hdrSupported: Boolean, onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.compress_sheet_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.compress_sheet_supported), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
            for (line in listOfNotNull(R.string.compress_sheet_jpeg, R.string.compress_sheet_hdr_yes.takeIf { hdrSupported }, R.string.compress_sheet_again)) {
                Text("• " + stringResource(line))
            }
            Text(stringResource(R.string.compress_sheet_unsupported), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
            for (line in listOfNotNull(R.string.compress_sheet_motion, R.string.compress_sheet_hdr.takeIf { !hdrSupported }, R.string.compress_sheet_extra, R.string.compress_sheet_other)) {
                Text("• " + stringResource(line))
            }
            TextButton(onClose, Modifier.align(Alignment.End)) { Text(stringResource(R.string.close)) }
        }
    }
}

/** The resolution cap's name: "1080p", or "Original" for no cap. */
@Composable
internal fun ResolutionCap.title() = shortSide?.let { stringResource(R.string.compress_resolution_p, it) } ?: stringResource(R.string.compress_resolution_original)

@Composable
internal fun FrameRateCap.title() = stringResource(R.string.compress_frame_rate_fps, fps)

/** The videos of the selection a batch leaves as they are, and why (§9). */
@Composable
internal fun VideoSkipped(skips: VideoSkips) {
    Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(pluralStringResource(R.plurals.compress_video_skipped_title, skips.total, skips.total), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        if (skips.pq > 0) Text("• " + pluralStringResource(R.plurals.compress_video_skip_pq, skips.pq, skips.pq), style = MaterialTheme.typography.bodyMedium)
        if (skips.noHdrEncoder > 0) Text("• " + pluralStringResource(R.plurals.compress_video_skip_no_hdr_encoder, skips.noHdrEncoder, skips.noHdrEncoder), style = MaterialTheme.typography.bodyMedium)
        if (skips.belowMargin > 0) Text("• " + pluralStringResource(R.plurals.compress_video_skip_below_margin, skips.belowMargin, skips.belowMargin), style = MaterialTheme.typography.bodyMedium)
        OtherSkips(skips.inQueue, skips.unread, skips.unsupported)
    }
}

/** What a video's copy loses (§9): red with a warning only when a slow motion video is among them, as the photos' box is for their real losses. */
@Composable
internal fun VideoLossWarning(slowMotion: Int, retentionDays: Int) {
    val color = if (slowMotion == 0) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error
    Column(Modifier.fillMaxWidth().border(1.dp, color, MaterialTheme.shapes.medium).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (slowMotion > 0) Icon(Icons.Filled.Warning, contentDescription = null, tint = color)
            Text(stringResource(R.string.compress_loss_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        }
        Text(stringResource(R.string.compress_video_loss_kept), style = MaterialTheme.typography.bodyMedium)
        if (slowMotion > 0) Text("• " + pluralStringResource(R.plurals.compress_video_loss_slow_motion, slowMotion, slowMotion), style = MaterialTheme.typography.bodyMedium)
        Text(pluralStringResource(R.plurals.compress_loss_restore, retentionDays, retentionDays), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun BatchProgress(batch: BatchState, progress: ScanProgress?, onPause: () -> Unit, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    Column(modifier.panel(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (batch) {
                is BatchState.Running -> {
                    val current = (batch.done + 1).coerceAtMost(batch.total)
                    Text(stringResource(R.string.compress_progress, current, batch.total), style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(progress = { batch.done.toFloat() / batch.total }, Modifier.fillMaxWidth())
                    Text(stringResource(R.string.compress_saved, fileSize(batch.savedBytes)))
                    if (batch.paused) Text(stringResource(R.string.compress_heat_pause))
                }
                else -> {
                    Text(stringResource(R.string.compress_waiting_scan), style = MaterialTheme.typography.titleMedium)
                    // What the batch waits for: the scan's phase, which says how far it is.
                    if (progress != null) Text(Indexing.phaseText(LocalResources.current, progress.step, progress.kind) + " · " + stringResource(Indexing.phaseTitle(progress.step, progress.kind)))
                }
            }
        }
        OutlinedButton({
            haptics.performHapticFeedback(Haptic.KEEP.type)
            onPause()
        }) { Text(stringResource(R.string.compress_pause)) }
    }
}

@Composable
private fun CompressScheduleButton(onSchedule: (BatchSchedule) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    OutlinedButton({ open = true }) { Text(stringResource(R.string.scan_schedule)) }
    if (open) CompressScheduleSheet({ open = false }, onSchedule)
}

/**
 * The scan's sheet of "Schedule", titled for a compression: the batch, or its resume, starts after the time picked
 * (docs/design.md §9). Then the system asks for the battery exemption if the app lacks it. The batch is scheduled whatever
 * the user answers.
 */
@Composable
internal fun CompressScheduleSheet(onClose: () -> Unit, onSchedule: (BatchSchedule) -> Unit) {
    val context = LocalContext.current
    val exempt = batteryExempt()
    val hint = stringResource(R.string.compress_schedule_hint)
    ScheduleSheet(
        stringResource(R.string.compress_schedule_title),
        if (exempt) hint else "$hint\n\n${stringResource(R.string.compress_schedule_battery)}",
        stringResource(R.string.compress_schedule_confirm),
        onClose = onClose,
    ) { at, charging ->
        onSchedule(BatchSchedule(at, charging))
        if (!exempt) askBatteryExemption(context)
    }
}

/** A batch waiting for its time: when it starts, the files left, the saving so far once a run did some, Start now and Cancel. [mayRestart] warns that a video the system stops starts over. */
@Composable
internal fun ScheduledPanel(batch: BatchState.Scheduled, mayRestart: Boolean, onStartNow: () -> Unit, onCancel: () -> Unit, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    Column(modifier.panel(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(if (batch.charging) R.string.compress_scheduled_charging else R.string.compress_scheduled, scheduledTime(batch.at)), style = MaterialTheme.typography.titleMedium)
            val left = batch.total - batch.done
            Text(pluralStringResource(R.plurals.compress_scheduled_left, left, left, batch.total))
            if (mayRestart) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.compress_scheduled_battery), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (batch.done > 0) {
                LinearProgressIndicator(progress = { batch.done.toFloat() / batch.total }, Modifier.fillMaxWidth())
                Text(stringResource(R.string.compress_saved, fileSize(batch.savedBytes)))
            }
        }
        val cancel = stringResource(R.string.compress_schedule_cancel)
        val context = LocalContext.current
        PanelButtons {
            Button({
                haptics.performHapticFeedback(Haptic.KEEP.type)
                onStartNow()
            }) { Text(stringResource(R.string.compress_start_now)) }
            OutlinedButton({
                haptics.performHapticFeedback(Haptic.TICK.type)
                onCancel()
            }, Modifier.semantics { contentDescription = cancel }) { Text(stringResource(R.string.cancel), Modifier.clearAndSetSemantics {}) }
            if (mayRestart) {
                OutlinedButton({ askBatteryExemption(context) }) { Text(stringResource(R.string.queue_allow_background)) }
            }
        }
    }
}

/** A batch the user paused: its files left, the saving so far, and Resume, Schedule, or End batch, which shows the result. */
@Composable
internal fun PausedPanel(batch: BatchState.Paused, onResume: () -> Unit, onSchedule: (BatchSchedule) -> Unit, onEnd: () -> Unit, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    Column(modifier.panel(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val left = batch.total - batch.done
            Text(pluralStringResource(R.plurals.compress_paused_left, left, left, batch.total), style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(progress = { batch.done.toFloat() / batch.total }, Modifier.fillMaxWidth())
            Text(stringResource(R.string.compress_saved, fileSize(batch.savedBytes)))
        }
        PanelButtons {
            Button({
                haptics.performHapticFeedback(Haptic.KEEP.type)
                onResume()
            }) { Text(stringResource(R.string.compress_resume)) }
            CompressScheduleButton(onSchedule)
            OutlinedButton({
                haptics.performHapticFeedback(Haptic.TICK.type)
                onEnd()
            }) { Text(stringResource(R.string.compress_end_batch)) }
        }
    }
}

@Composable
internal fun BatchResultPanel(result: BatchResult, favoritesLost: Int, retentionDays: Int, undoing: Boolean, onUndo: () -> Unit, onDone: () -> Unit, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    Column(modifier.panel(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val videos = result.mediaType == MediaType.VIDEO
            Text(pluralStringResource(if (videos) R.plurals.compress_result_compressed_videos else R.plurals.compress_result_compressed, result.compressed, result.compressed), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.compress_result_saved, fileSize(result.savedBytes)))
            for ((reason, count) in result.refused.filterValues { it > 0 }) {
                Text(pluralStringResource(reason.plural(), count, count), style = MaterialTheme.typography.bodyMedium)
            }
            if (result.notReached > 0) {
                Text(pluralStringResource(if (videos) R.plurals.compress_video_not_reached else R.plurals.compress_not_reached, result.notReached, result.notReached), style = MaterialTheme.typography.bodyMedium)
            }
            if (favoritesLost > 0) {
                Text(pluralStringResource(if (videos) R.plurals.compress_video_favorites_lost else R.plurals.compress_favorites_lost, favoritesLost, favoritesLost), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (result.compressed > 0) {
            Text(pluralStringResource(R.plurals.compress_result_undo_hint, retentionDays, retentionDays), style = MaterialTheme.typography.bodySmall)
            if (undoing) {
                // It waits for a scan or a batch that runs, which can take minutes, so the page says why nothing happens.
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.compress_undoing))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        // Done is the filled button: in Italian "Annulla" also reads as Cancel, and undoing the batch is the rare choice.
        PanelButtons {
            Button(onDone, enabled = !undoing) { Text(stringResource(R.string.compress_result_done)) }
            if (result.compressed > 0) {
                OutlinedButton({
                    haptics.performHapticFeedback(Haptic.TICK.type)
                    onUndo()
                }, enabled = !undoing) { Text(stringResource(R.string.compress_result_undo)) }
            }
        }
    }
}

internal fun CompressRefusal.plural() = when (this) {
    Refusal.NOT_SMALLER -> R.plurals.compress_refused_not_smaller
    Refusal.LOW_MEMORY -> R.plurals.compress_refused_low_memory
    Refusal.GAIN_MAP_LOST -> R.plurals.compress_refused_gain_map
    Refusal.FAILED -> R.plurals.compress_refused_failed
    Refusal.LEFT_IN_TRASH, VideoRefusal.LEFT_IN_TRASH -> R.plurals.compress_refused_in_trash
    VideoRefusal.CHANGED -> R.plurals.compress_video_refused_changed
    VideoRefusal.NOT_ELIGIBLE -> R.plurals.compress_video_refused_not_eligible
    VideoRefusal.PQ -> R.plurals.compress_video_refused_pq
    VideoRefusal.NO_HDR_ENCODER -> R.plurals.compress_video_refused_no_hdr_encoder
    VideoRefusal.LOW_SPACE -> R.plurals.compress_video_refused_low_space
    VideoRefusal.NOT_SMALLER -> R.plurals.compress_video_refused_not_smaller
    VideoRefusal.CHECK_FAILED -> R.plurals.compress_video_refused_check_failed
    VideoRefusal.FAILED -> R.plurals.compress_video_refused_failed
}

/** Why the previews do not come while a batch runs or waits: they are made once the queue stops (#580). */
@Composable
internal fun PreviewsWait() = Text(stringResource(R.string.compress_previews_wait), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })

@Composable
internal fun zoomLabel(zoom: Zoom) = stringResource(R.string.compress_zoom, (zoom.share * 100).roundToInt())

/**
 * What the copy loses at the chosen level (§9), with how many of the selected photos each loss touches. The box is
 * neutral, and red with a warning only when a loss is listed.
 */
@Composable
internal fun LossWarning(state: CompressState, counts: LossCounts) {
    val losses = listOf(
        counts.reEdit to R.plurals.compress_loss_re_edit,
        counts.depthMap to R.plurals.compress_loss_depth_map,
        counts.xmp to R.plurals.compress_loss_xmp,
        counts.c2pa to R.plurals.compress_loss_c2pa,
    ).filter { it.first > 0 }
    val color = if (losses.isEmpty()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error
    Column(
        Modifier.fillMaxWidth().border(1.dp, color, MaterialTheme.shapes.medium).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (losses.isNotEmpty()) Icon(Icons.Filled.Warning, contentDescription = null, tint = color)
            Text(stringResource(R.string.compress_loss_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        }
        Text(stringResource(R.string.compress_loss_kept), style = MaterialTheme.typography.bodyMedium)
        if (losses.isNotEmpty()) Text(stringResource(R.string.compress_loss_also), style = MaterialTheme.typography.bodyMedium)
        for ((count, plural) in losses) {
            Text("• " + pluralStringResource(plural, count, count), style = MaterialTheme.typography.bodyMedium)
        }
        Text(pluralStringResource(R.plurals.compress_loss_restore, state.retentionDays, state.retentionDays), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
    }
}
