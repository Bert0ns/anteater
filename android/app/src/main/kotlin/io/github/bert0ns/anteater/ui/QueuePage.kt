// The queue of compressions, opened from the row of Storage (docs/design.md §8): one card for each batch, in the order they were asked for.
package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.ScanProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun CompressionsPage(model: CompressViewModel, progress: ScanProgress?, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val state by model.state.collectAsStateWithLifecycle()
    val batches by model.batches.state.collectAsStateWithLifecycle()
    // For the retention the results name.
    LaunchedEffect(Unit) { model.refresh() }
    // Said here, so no other page says it again.
    LaunchedEffect(state.stayedUntold) { if (state.stayedUntold > 0) model.stayedTold() }
    CompressionsContent(
        batches,
        state,
        progress,
        BatchActions(model.batches::pause, model.batches::resume, model.batches::end, model.batches::schedule, model.batches::startNow, model.batches::cancelSchedule, model.batches::dismiss),
        model::undo,
        onBack,
        modifier,
    )
}

@Composable
fun CompressionsContent(batches: List<Batch>, state: CompressState, progress: ScanProgress?, actions: BatchActions, onUndo: (BatchResult) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    // The cards under one that leaves move up: a second tap, on "Done" or "Restore originals", must not reach them (§8).
    val ids = batches.map { it.id }
    var shown by remember { mutableStateOf(ids) }
    var settling by remember { mutableStateOf(false) }
    LaunchedEffect(ids) {
        if (!ids.containsAll(shown)) settling = true
        shown = ids
    }
    LaunchedEffect(settling) {
        if (settling) {
            delay(PAGE_SETTLE_MILLIS)
            settling = false
        }
    }
    Column(modifier.fillMaxSize()) {
        PageTitle(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), stringResource(R.string.queue_title), onBack)
        Column(Modifier.ignoringTaps(settling).verticalScroll(rememberScrollState()).readableWidth().padding(horizontal = Spacing.margin, vertical = Spacing.card), verticalArrangement = Arrangement.spacedBy(Spacing.card)) {
            if (state.stayedInTrash > 0) {
                Text(pluralStringResource(R.plurals.compress_undo_stayed, state.stayedInTrash, state.stayedInTrash), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
            }
            if (batches.isEmpty()) Text(stringResource(R.string.queue_empty), color = LocalPalette.current.muted)
            // The cards' outlined buttons in the text's own color: Material's muted one reads as off on a card.
            val colors = MaterialTheme.colorScheme.run { copy(onSurfaceVariant = onSurface, outlineVariant = outline) }
            CompositionLocalProvider(LocalQueueCards provides true) {
                MaterialTheme(colors, MaterialTheme.shapes, MaterialTheme.typography) {
                    for (batch in batches) key(batch.id) { BatchCard(batch, state, progress, actions, onUndo) }
                }
            }
            // Only a compression that runs, or waits its turn, can be paused.
            if (batches.any { it.state !is BatchState.Finished && it.state !is BatchState.Scheduled }) {
                Text(stringResource(R.string.compress_screen_pause_hint), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)
            }
        }
    }
}

@Composable
private fun BatchCard(batch: Batch, state: CompressState, progress: ScanProgress?, actions: BatchActions, onUndo: (BatchResult) -> Unit) {
    val id = batch.id
    val video = batch.mediaType == MediaType.VIDEO
    Surface(Modifier.fillMaxWidth(), color = LocalPalette.current.card, shape = MaterialTheme.shapes.medium) {
        Column {
            Text(
                stringResource(if (video) R.string.tab_videos else R.string.tab_photos),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp).semantics { heading() },
                style = MaterialTheme.typography.labelMedium,
                color = LocalPalette.current.muted,
            )
            val panel = Modifier.fillMaxWidth()
            ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                when (val shown = batch.state) {
                    is BatchState.Running, is BatchState.WaitingForScan -> BatchProgress(shown, progress, { actions.onPause(id) }, panel)
                    is BatchState.Queued -> QueuedPanel(shown, { actions.onPause(id) }, panel)
                    is BatchState.Paused -> PausedPanel(shown, { actions.onResume(id) }, { actions.onScheduleResume(id, it) }, { actions.onEnd(id) }, panel)
                    is BatchState.Scheduled -> ScheduledPanel(shown, video && !batteryExempt(), { actions.onStartNow(id) }, { actions.onCancelSchedule(id) }, panel)
                    is BatchState.Finished -> BatchResultPanel(shown.result, shown.favoritesLost, state.retentionDays, state.undoing, { onUndo(shown.result) }, { actions.onDismiss(id) }, panel)
                }
            }
        }
    }
}

/**
 * Originals an Undo left in the trash, told once wherever the user is: the batch is gone, so Storage has no row that leads
 * to it. The queue page says it itself.
 */
@Composable
fun StayedInTrashNotice(model: CompressViewModel, queueOpen: Boolean, snackbar: SnackbarHostState) {
    val count by remember(model) { model.state.map { it.stayedUntold }.distinctUntilChanged() }.collectAsStateWithLifecycle(0)
    val message = if (count > 0) pluralStringResource(R.plurals.compress_undo_stayed, count, count) else null
    LaunchedEffect(count, queueOpen) {
        if (message == null || queueOpen) return@LaunchedEffect
        snackbar.showSnackbar(message, withDismissAction = true, duration = SnackbarDuration.Long)
        model.stayedTold()
    }
}
