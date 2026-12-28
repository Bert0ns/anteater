// Scan sheet, tongue progress line and folded scan ring for Clean (docs/design.md §4, §8).
package io.github.bert0ns.anteater.ui

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.pipeline.DailyScan
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanProgress
import io.github.bert0ns.anteater.pipeline.ScheduledScan
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Which time-picker sheet the ScanSheet or CleanScreen currently has open. */
internal enum class ScheduleTarget { IMAGES, VIDEOS, DAILY }

/**
 * The anteater's tongue progress line (docs/redesign/README.md): solid rounded bar on the left, dotted track on the
 * right. Used only beside the scan icon while a scan runs and, [large], on the first opening. It is drawn once for each
 * [fraction] and animates nothing, so there is nothing for "remove animations" to turn off.
 */
@Composable
internal fun ScanTongueLine(fraction: Float?, modifier: Modifier = Modifier, large: Boolean = false) {
    val palette = LocalPalette.current
    Canvas(modifier.fillMaxWidth().height(if (large) 12.dp else 6.dp).clearAndSetSemantics {}) {
        val barHeight = (if (large) 9.dp else 5.dp).toPx()
        val corner = CornerRadius((if (large) 5.dp else 3.dp).toPx())
        val barTop = (size.height - barHeight) / 2f
        val filled = ((fraction ?: 0.18f).coerceIn(0.06f, 1f)) * size.width
        drawRoundRect(
            color = palette.pri,
            topLeft = Offset(0f, barTop),
            size = Size(filled, barHeight),
            cornerRadius = corner,
        )
        val dotRadius = (if (large) 3.dp else 1.7.dp).toPx()
        val spacing = (if (large) 18.dp else 10.dp).toPx()
        var x = filled + (if (large) 8.dp else 5.dp).toPx() + dotRadius
        val cy = size.height / 2f
        while (x + dotRadius <= size.width) {
            drawCircle(color = palette.outline, radius = dotRadius, center = Offset(x, cy))
            x += spacing
        }
    }
}

/**
 * Stop button inside a circular progress ring for the folded panel foot while a scan runs
 * (v6-133-fold-scansione-ridotto). Tap stops the scan; long press opens the scan sheet.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ScanRingButton(
    fraction: Float?,
    minutesLabel: String?,
    spokenDescription: String,
    onStop: () -> Unit,
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val openSheetLabel = stringResource(R.string.scan_open_sheet_action)
    Column(
        modifier
            .combinedClickable(
                onClick = onStop,
                onLongClick = onOpenSheet,
                role = Role.Button,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = spokenDescription
                customActions = listOf(
                    CustomAccessibilityAction(openSheetLabel) {
                        onOpenSheet()
                        true
                    },
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(48.dp), Alignment.Center) {
            Canvas(Modifier.size(44.dp)) {
                val stroke = 3.5.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = palette.track,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                drawArc(
                    color = palette.pri,
                    startAngle = -90f,
                    sweepAngle = 360f * (fraction ?: 0.25f).coerceIn(0.05f, 1f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
            Icon(StopCircleIcon, null, Modifier.size(22.dp), tint = palette.text)
        }
        if (minutesLabel != null) {
            Text(
                minutesLabel,
                Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.labelSmall,
                color = palette.text,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * The scan sheet (v6-05, v6-49, v6-63, v6-103): starts, stops, schedules or cancels both scans and controls the daily
 * scan. While a scan runs the cards only schedule the next one (#773). On the open Fold the two scan cards sit side by side.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScanSheet(
    progress: ScanProgress?,
    heat: Heat?,
    compressing: Boolean,
    imagesLastScanAt: Long?,
    videosLastScanAt: Long?,
    scheduled: List<ScheduledScan>,
    daily: DailyScan?,
    openFold: Boolean,
    onDismiss: () -> Unit,
    onScanImages: () -> Unit,
    onScanVideos: () -> Unit,
    onStop: () -> Unit,
    onSchedule: (ScanKind, LocalTime, Boolean) -> Unit,
    onCancelSchedule: (ScanKind) -> Unit,
    onToggleDaily: (Boolean) -> Unit,
    onOpenDaily: () -> Unit,
) {
    val palette = LocalPalette.current
    var pickingFor by rememberSaveable { mutableStateOf<ScheduleTarget?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = palette.popup,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = Spacing.margin, end = Spacing.margin, bottom = 24.dp)
                .testTag("scanSheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (progress != null) R.string.scan_sheet_running_title else R.string.scan_sheet_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
            )
            if (progress != null) {
                RunningScanCard(progress = progress, heat = heat, onStop = {
                    onStop()
                    onDismiss()
                })
                Text(
                    stringResource(if (progress.kind == ScanKind.VIDEOS) R.string.scan_running_hint_videos else R.string.scan_running_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                )
            }
            val scheduledImages = scheduled.firstOrNull { it.kind == ScanKind.IMAGES }
            val scheduledVideos = scheduled.firstOrNull { it.kind == ScanKind.VIDEOS }
            if (compressing && progress == null) {
                Text(
                    stringResource(R.string.compress_scan_blocked),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted,
                )
            }
            if (openFold) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ImagesScanCard(
                        lastScanAt = imagesLastScanAt,
                        scheduled = scheduledImages,
                        compressing = compressing,
                        scanning = progress != null,
                        onScan = {
                            onScanImages()
                            onDismiss()
                        },
                        onSchedule = { pickingFor = ScheduleTarget.IMAGES },
                        onCancelSchedule = { onCancelSchedule(ScanKind.IMAGES) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    VideosScanCard(
                        lastScanAt = videosLastScanAt,
                        scheduled = scheduledVideos,
                        compressing = compressing,
                        scanning = progress != null,
                        onScan = {
                            onScanVideos()
                            onDismiss()
                        },
                        onSchedule = { pickingFor = ScheduleTarget.VIDEOS },
                        onCancelSchedule = { onCancelSchedule(ScanKind.VIDEOS) },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            } else {
                ImagesScanCard(
                    lastScanAt = imagesLastScanAt,
                    scheduled = scheduledImages,
                    compressing = compressing,
                    scanning = progress != null,
                    onScan = {
                        onScanImages()
                        onDismiss()
                    },
                    onSchedule = { pickingFor = ScheduleTarget.IMAGES },
                    onCancelSchedule = { onCancelSchedule(ScanKind.IMAGES) },
                )
                VideosScanCard(
                    lastScanAt = videosLastScanAt,
                    scheduled = scheduledVideos,
                    compressing = compressing,
                    scanning = progress != null,
                    onScan = {
                        onScanVideos()
                        onDismiss()
                    },
                    onSchedule = { pickingFor = ScheduleTarget.VIDEOS },
                    onCancelSchedule = { onCancelSchedule(ScanKind.VIDEOS) },
                )
            }
            DailyScanCard(
                daily = daily,
                onToggle = onToggleDaily,
                onOpen = onOpenDaily,
            )
        }
    }

    pickingFor?.let { target ->
        ScheduleTimeSheet(
            target = target,
            initialTime = LocalTime.of(23, 0),
            initialCharging = false,
            onDismiss = { pickingFor = null },
            onConfirm = { at, charging ->
                pickingFor = null
                when (target) {
                    ScheduleTarget.IMAGES -> onSchedule(ScanKind.IMAGES, at, charging)
                    ScheduleTarget.VIDEOS -> onSchedule(ScanKind.VIDEOS, at, charging)
                    // The daily scan's time is picked on its own page.
                    ScheduleTarget.DAILY -> Unit
                }
            },
        )
    }
}

@Composable
private fun ImagesScanCard(
    lastScanAt: Long?,
    scheduled: ScheduledScan?,
    compressing: Boolean,
    scanning: Boolean,
    onScan: () -> Unit,
    onSchedule: () -> Unit,
    onCancelSchedule: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lastText = stringResource(R.string.scan_last, formatScanDate(context, lastScanAt))
    ScanKindCard(
        iconRes = R.drawable.ic_file_image,
        title = stringResource(R.string.scan_photos_audio_files),
        subtitle = lastText,
        scheduled = scheduled,
        primaryLabel = stringResource(R.string.scan_now),
        primaryFilled = true,
        primaryEnabled = !compressing,
        cancelSpoken = stringResource(R.string.scan_schedule_cancel_images),
        onPrimary = onScan.takeUnless { scanning },
        onSchedule = onSchedule,
        onCancelSchedule = onCancelSchedule,
        modifier = modifier,
    )
}

@Composable
private fun VideosScanCard(
    lastScanAt: Long?,
    scheduled: ScheduledScan?,
    compressing: Boolean,
    scanning: Boolean,
    onScan: () -> Unit,
    onSchedule: () -> Unit,
    onCancelSchedule: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lastText = "${stringResource(R.string.scan_last, formatScanDate(context, lastScanAt))}. ${stringResource(R.string.scan_videos_slower)}"
    ScanKindCard(
        iconRes = R.drawable.ic_file_video,
        title = stringResource(R.string.tab_videos),
        subtitle = lastText,
        scheduled = scheduled,
        primaryLabel = stringResource(R.string.scan_videos),
        primaryFilled = false,
        primaryEnabled = !compressing,
        cancelSpoken = stringResource(R.string.scan_schedule_cancel_videos),
        onPrimary = onScan.takeUnless { scanning },
        onSchedule = onSchedule,
        onCancelSchedule = onCancelSchedule,
        modifier = modifier,
    )
}

@Composable
private fun ScanKindCard(
    iconRes: Int,
    title: String,
    subtitle: String,
    scheduled: ScheduledScan?,
    primaryLabel: String,
    primaryFilled: Boolean,
    primaryEnabled: Boolean,
    cancelSpoken: String,
    onPrimary: (() -> Unit)?,
    onSchedule: () -> Unit,
    onCancelSchedule: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val scheduledText = scheduled?.let {
        stringResource(if (it.charging) R.string.scan_scheduled_charging else R.string.scan_scheduled, scheduledTime(it.at))
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(palette.card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(palette.raised),
                Alignment.Center,
            ) {
                Icon(painterResource(iconRes), null, Modifier.size(22.dp), tint = palette.text)
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
            }
        }
        if (scheduledText != null) {
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(ClockIcon, null, Modifier.size(20.dp), tint = palette.text)
                Text(scheduledText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.weight(1f, fill = false))
        Buttons(Modifier.fillMaxWidth()) {
            val buttonPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
            if (onPrimary == null) {
                // A scan runs: only a later one can be asked for.
            } else if (primaryFilled) {
                Button(
                    onClick = onPrimary,
                    enabled = primaryEnabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = buttonPadding,
                ) {
                    Text(primaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                OutlinedButton(
                    onClick = onPrimary,
                    enabled = primaryEnabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.text),
                    border = BorderStroke(1.dp, palette.outline),
                    contentPadding = buttonPadding,
                ) {
                    Text(primaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (scheduled != null) {
                OutlinedButton(
                    onClick = onCancelSchedule,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = cancelSpoken },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.text),
                    border = BorderStroke(1.dp, palette.outline),
                    contentPadding = buttonPadding,
                ) {
                    Text(stringResource(R.string.cancel), Modifier.clearAndSetSemantics {}, maxLines = 1)
                }
            } else {
                OutlinedButton(
                    onClick = onSchedule,
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.text),
                    border = BorderStroke(1.dp, palette.outline),
                    contentPadding = buttonPadding,
                ) {
                    Text(stringResource(R.string.scan_schedule), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun RunningScanCard(progress: ScanProgress, heat: Heat?, onStop: () -> Unit) {
    val palette = LocalPalette.current
    val resources = LocalResources.current
    val haptics = LocalHapticFeedback.current
    val locale = LocalConfiguration.current.locales[0]
    val numberFormat = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val kindTitle = stringResource(if (progress.kind == ScanKind.VIDEOS) R.string.tab_videos else R.string.scan_photos_audio_files)
    val iconRes = if (progress.kind == ScanKind.VIDEOS) R.drawable.ic_file_video else R.drawable.ic_file_image
    val stageLine = if (progress.waiting) {
        stringResource(R.string.scan_starting)
    } else {
        stringResource(
            R.string.scan_sheet_stage,
            stringResource(Indexing.phaseTitle(progress.step, progress.kind)),
            Indexing.phaseNumber(progress.step, progress.kind),
            Indexing.phases(progress.kind),
        )
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(palette.card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(palette.raised),
                Alignment.Center,
            ) {
                Icon(painterResource(iconRes), null, Modifier.size(22.dp), tint = palette.text)
            }
            Column(Modifier.weight(1f)) {
                Text(kindTitle, style = MaterialTheme.typography.titleMedium)
                Text(stageLine, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
            }
        }
        if (progress.total > 0 && !progress.waiting) {
            LinearProgressIndicator(
                progress = { progress.done.toFloat() / progress.total },
                modifier = Modifier.fillMaxWidth(),
                color = palette.pri,
                trackColor = palette.track,
            )
            val countText = stringResource(R.string.scan_count_of, numberFormat.format(progress.done), numberFormat.format(progress.total))
            Text(
                progress.leftMs?.let { stringResource(R.string.scan_sheet_count_left, countText, formatShortTimeLeft(resources, it)) } ?: countText,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = palette.pri,
                trackColor = palette.track,
            )
            if (!progress.waiting && progress.done > 0) {
                Text(stringResource(R.string.scan_step_scan, progress.done), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (heat != null && heat.level >= HeatLevel.MODERATE) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, null, Modifier.size(20.dp), tint = palette.muted)
                Text(stringResource(R.string.scan_heat_slow), style = MaterialTheme.typography.bodyMedium)
            }
        }
        OutlinedButton(
            onClick = {
                haptics.performHapticFeedback(Haptic.KEEP.type)
                onStop()
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.text),
            border = BorderStroke(1.dp, palette.outline),
        ) {
            Text(stringResource(R.string.scan_stop))
        }
    }
}

@Composable
private fun DailyScanCard(
    daily: DailyScan?,
    onToggle: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val palette = LocalPalette.current
    val subtitle = if (daily == null) {
        stringResource(R.string.scan_daily_off)
    } else {
        stringResource(
            if (daily.charging) R.string.scan_daily_window_short_charging else R.string.scan_daily_window_short,
            scheduledTime(daily.at),
            scheduledTime(daily.at.plus(Indexing.DAILY_WINDOW)),
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(palette.card)
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics(mergeDescendants = true) {}
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.daily_scan), style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(horizontal = 8.dp).size(20.dp), tint = palette.muted)
        }
        VerticalDivider(Modifier.height(32.dp).padding(end = 8.dp), color = palette.line)
        val toggleLabel = stringResource(R.string.daily_scan)
        Box(
            Modifier
                .size(width = 64.dp, height = 48.dp)
                .toggleable(daily != null, role = Role.Switch, onValueChange = onToggle)
                .semantics { contentDescription = toggleLabel },
            Alignment.Center,
        ) {
            Switch(checked = daily != null, onCheckedChange = null)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleTimeSheet(
    target: ScheduleTarget,
    initialTime: LocalTime,
    initialCharging: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime, Boolean) -> Unit,
) {
    val palette = LocalPalette.current
    val title = stringResource(
        when (target) {
            ScheduleTarget.IMAGES -> R.string.scan_schedule_images
            ScheduleTarget.VIDEOS -> R.string.scan_schedule_videos
            ScheduleTarget.DAILY -> R.string.daily_scan
        },
    )
    val hint = stringResource(if (target == ScheduleTarget.DAILY) R.string.daily_scan_hint else R.string.scan_schedule_hint)
    val confirm = stringResource(if (target == ScheduleTarget.DAILY) R.string.daily_scan_save else R.string.scan_schedule_confirm)
    val time = rememberTimePickerState(
        initialHour = initialTime.hour,
        initialMinute = initialTime.minute,
        is24Hour = DateFormat.is24HourFormat(LocalContext.current),
    )
    var charging by rememberSaveable(target) { mutableStateOf(initialCharging) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = palette.popup,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
            TimePicker(time, Modifier.align(Alignment.CenterHorizontally))
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(charging, role = Role.Switch) { charging = it }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.scan_schedule_charger), Modifier.weight(1f))
                Switch(charging, null)
            }
            Button(
                onClick = { onConfirm(LocalTime.of(time.hour, time.minute), charging) },
                modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
            ) {
                Text(confirm)
            }
        }
    }
}

/** "today, 03:12", "yesterday, 23:40", a short date/time, or "never done" when null. */
internal fun formatScanDate(context: Context, epochMs: Long?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    if (epochMs == null) return context.getString(R.string.scan_never)
    val instant = Instant.ofEpochMilli(epochMs)
    val dateTime = instant.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    val locale = context.resources.configuration.locales[0]
    val timePattern = DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "Hm" else "hm")
    val formattedTime = DateTimeFormatter.ofPattern(timePattern, locale).format(dateTime.toLocalTime())
    return when (dateTime.toLocalDate()) {
        today -> context.getString(R.string.scan_today, formattedTime)
        today.minusDays(1) -> context.getString(R.string.scan_yesterday, formattedTime)
        else -> DateUtils.formatDateTime(context, epochMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
    }
}

/** Short time left for the Clean bar and Fold panel foot: "about 11 min", "about 1 h 5 min", "< 1 min". */
internal fun formatShortTimeLeft(resources: Resources, ms: Long): String {
    val minutes = (ms + 30_000) / 60_000
    return when {
        ms < 60_000 -> resources.getString(R.string.scan_under_minute)
        minutes < 60 -> resources.getString(R.string.scan_about_minutes, minutes)
        else -> resources.getString(R.string.scan_about_hours, minutes / 60, minutes % 60)
    }
}

/** Compact minutes label under the folded scan ring: "11 min" or "< 1 min". */
internal fun formatMinutesChip(resources: Resources, ms: Long): String {
    val minutes = (ms + 30_000) / 60_000
    return if (ms < 60_000) {
        resources.getString(R.string.scan_under_minute)
    } else {
        resources.getString(R.string.scan_short_minutes, minutes)
    }
}

/** Stop square inside an outlined circle, matching the redesign scan stop icon. */
internal val StopCircleIcon: ImageVector by lazy {
    materialIcon("StopCircle") {
        materialPath {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveTo(6.48f, 22f, 12f, 22f)
            reflectiveCurveTo(22f, 17.52f, 22f, 12f)
            reflectiveCurveTo(17.52f, 2f, 12f, 2f)
            close()
            moveTo(12f, 20f)
            curveTo(7.59f, 20f, 4f, 16.41f, 4f, 12f)
            reflectiveCurveTo(7.59f, 4f, 12f, 4f)
            reflectiveCurveTo(20f, 7.59f, 20f, 12f)
            reflectiveCurveTo(16.41f, 20f, 12f, 20f)
            close()
            moveTo(9f, 9f)
            horizontalLineTo(15f)
            verticalLineTo(15f)
            horizontalLineTo(9f)
            close()
        }
    }
}

/** Simple clock icon for scheduled scans and waiting videos. */
internal val ClockIcon: ImageVector by lazy {
    materialIcon("Clock") {
        materialPath {
            moveTo(11.99f, 2f)
            curveTo(6.47f, 2f, 2f, 6.48f, 2f, 12f)
            reflectiveCurveTo(6.47f, 22f, 11.99f, 22f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            reflectiveCurveTo(17.52f, 2f, 11.99f, 2f)
            close()
            moveTo(12f, 20f)
            curveTo(7.58f, 20f, 4f, 16.42f, 4f, 12f)
            reflectiveCurveTo(7.58f, 4f, 12f, 4f)
            reflectiveCurveTo(20f, 7.58f, 20f, 12f)
            reflectiveCurveTo(16.42f, 20f, 12f, 20f)
            close()
            moveTo(12.5f, 7f)
            horizontalLineTo(11f)
            verticalLineTo(13f)
            lineTo(16.25f, 16.15f)
            lineTo(17f, 14.92f)
            lineTo(12.5f, 12.25f)
            close()
        }
    }
}
