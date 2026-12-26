package io.github.bert0ns.anteater.ui

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.pipeline.DailyScan
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanProgress
import io.github.bert0ns.anteater.pipeline.ScheduledScan
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * The running scan with a progress bar, or a button that starts one: filled while nothing has been scanned, with
 * when the last scan ended beside it otherwise. Each tab of Clean starts its own scan, and a running scan of either
 * shows on both, saying which scan it is (docs/design.md §8).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScanStatus(
    progress: ScanProgress?,
    onScan: () -> Unit,
    modifier: Modifier = Modifier,
    onStop: () -> Unit = {},
    indexEmpty: Boolean = false,
    heat: Heat? = null,
    compressing: Boolean = false,
    lastScanAt: Long? = null,
    /** The scan the button starts: "Scan now" on Photos, "Scan videos" on Videos. */
    kind: ScanKind = ScanKind.IMAGES,
    /** The scans scheduled for later, at most one of each kind, shown on both tabs until they run (#580). */
    scheduled: List<ScheduledScan> = emptyList(),
    onSchedule: (at: LocalTime, charging: Boolean) -> Unit = { _, _ -> },
    onCancelSchedule: (ScanKind) -> Unit = {},
    /** The daily scan, shown on both tabs under the one-time schedule, or null when it is off (docs/design.md §4). */
    daily: DailyScan? = null,
    onChangeDaily: (at: LocalTime, charging: Boolean) -> Unit = { _, _ -> },
    onTurnOffDaily: () -> Unit = {},
) {
    val start = stringResource(if (kind == ScanKind.VIDEOS) R.string.scan_videos else R.string.scan_now)
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            // A scan does not start under a compression (design §9), so the button waits for it to end.
            progress == null && compressing -> {
                Text(stringResource(if (kind == ScanKind.VIDEOS) R.string.compress_scan_videos_blocked else R.string.compress_scan_blocked))
            }
            progress == null && indexEmpty -> {
                Text(stringResource(R.string.scan_empty))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onScan) { Text(start) }
                    if (scheduled.none { it.kind == kind }) ScanScheduleButton(kind, onSchedule)
                }
            }
            progress == null -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onScan) { Text(start) }
                    if (scheduled.none { it.kind == kind }) ScanScheduleButton(kind, onSchedule)
                    if (lastScanAt != null) {
                        val context = LocalContext.current
                        Text(
                            stringResource(R.string.scan_last, DateUtils.formatDateTime(context, lastScanAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // A request that waits to start has no phase yet, and the other tab's button would add nothing.
            progress.waiting -> {
                Text(stringResource(R.string.scan_joined, stringResource(Indexing.scanName(progress.kind)), stringResource(R.string.scan_starting)))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                StopButton(onStop)
            }
            progress.total == 0 -> {
                PhaseLine(progress)
                Text(stringResource(R.string.scan_step_scan, progress.done))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                HeatLine(heat)
                StopButton(onStop)
            }
            else -> {
                PhaseLine(progress)
                Text(stringResource(R.string.scan_step, stringResource(Indexing.phaseTitle(progress.step, progress.kind)), progress.done, progress.total))
                LinearProgressIndicator({ progress.done.toFloat() / progress.total }, Modifier.fillMaxWidth())
                // An empty line while the estimate is hidden, so the list below does not jump at each phase change.
                Text(progress.leftMs?.let { Indexing.timeLeft(LocalResources.current, it) }.orEmpty())
                HeatLine(heat)
                StopButton(onStop)
            }
        }
        if (progress == null) {
            for (scan in scheduled) ScheduledLine(scan) { onCancelSchedule(scan.kind) }
            DailyLine(daily, onChangeDaily, onTurnOffDaily)
        }
    }
}

/**
 * "Schedule" beside the scan button: a sheet with the time and the charger switch, which schedules the tab's scan for the
 * next time that comes round (docs/design.md §4).
 */
@Composable
private fun ScanScheduleButton(kind: ScanKind, onSchedule: (LocalTime, Boolean) -> Unit) = ScheduleButton(
    stringResource(if (kind == ScanKind.VIDEOS) R.string.scan_schedule_videos else R.string.scan_schedule_images),
    stringResource(R.string.scan_schedule_hint),
    stringResource(R.string.scan_schedule_confirm),
    onSchedule = onSchedule,
)

/**
 * "Schedule" and its sheet: a time picker, 23:00 at first, and a "Wait for the charger" switch, off at first. A scan and a
 * compression batch share it, and the daily scan's Change opens it at the daily scan's time and charger flag.
 */
@Composable
internal fun ScheduleButton(
    title: String,
    hint: String,
    confirm: String,
    label: String = stringResource(R.string.scan_schedule),
    labelDescription: String? = null,
    initialTime: LocalTime = LocalTime.of(23, 0),
    initialCharging: Boolean = false,
    onSchedule: (LocalTime, Boolean) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton({ open = true }, labelDescription?.let { Modifier.semantics { contentDescription = it } } ?: Modifier) {
        Text(label, if (labelDescription != null) Modifier.clearAndSetSemantics {} else Modifier)
    }
    if (open) ScheduleSheet(title, hint, confirm, initialTime, initialCharging, { open = false }, onSchedule)
}

/** The sheet of [ScheduleButton], for a button of another shape. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleSheet(
    title: String,
    hint: String,
    confirm: String,
    initialTime: LocalTime = LocalTime.of(23, 0),
    initialCharging: Boolean = false,
    onClose: () -> Unit,
    onSchedule: (LocalTime, Boolean) -> Unit,
) {
    val time = rememberTimePickerState(initialHour = initialTime.hour, initialMinute = initialTime.minute, is24Hour = DateFormat.is24HourFormat(LocalContext.current))
    var charging by rememberSaveable { mutableStateOf(initialCharging) }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(hint, style = MaterialTheme.typography.bodyMedium)
            TimePicker(time, Modifier.align(Alignment.CenterHorizontally))
            Row(
                Modifier.fillMaxWidth().toggleable(charging, role = Role.Switch) { charging = it }.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.scan_schedule_charger), Modifier.weight(1f))
                Switch(charging, null)
            }
            Button({
                onClose()
                onSchedule(LocalTime.of(time.hour, time.minute), charging)
            }, Modifier.align(Alignment.End)) { Text(confirm) }
        }
    }
}

/** "Photo scan · Scheduled after 23:00, while charging", with Cancel, in the phone's 12 or 24 hour format. One line per scheduled kind. */
@Composable
private fun ScheduledLine(scheduled: ScheduledScan, onCancel: () -> Unit) {
    val text = stringResource(if (scheduled.charging) R.string.scan_scheduled_charging else R.string.scan_scheduled, scheduledTime(scheduled.at))
    val cancel = stringResource(if (scheduled.kind == ScanKind.VIDEOS) R.string.scan_schedule_cancel_videos else R.string.scan_schedule_cancel_images)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.scan_joined, stringResource(Indexing.scanName(scheduled.kind)), text), style = MaterialTheme.typography.bodyMedium)
        TextButton(onCancel, Modifier.semantics { contentDescription = cancel }) { Text(stringResource(R.string.cancel), Modifier.clearAndSetSemantics {}) }
    }
}

/** "Daily scan · Every day between 02:00 and 06:00, while charging", with Change and Turn off. */
@Composable
private fun DailyLine(daily: DailyScan?, onChange: (LocalTime, Boolean) -> Unit, onTurnOff: () -> Unit) {
    if (daily == null) return
    val window = stringResource(if (daily.charging) R.string.daily_scan_window_charging else R.string.daily_scan_window, scheduledTime(daily.at), scheduledTime(daily.at.plus(Indexing.DAILY_WINDOW)))
    val turnOff = stringResource(R.string.daily_scan_turn_off_description)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.scan_joined, stringResource(R.string.daily_scan), window), style = MaterialTheme.typography.bodyMedium)
        ScheduleButton(
            stringResource(R.string.daily_scan),
            stringResource(R.string.daily_scan_hint),
            stringResource(R.string.daily_scan_save),
            label = stringResource(R.string.daily_scan_change),
            labelDescription = stringResource(R.string.daily_scan_change_description),
            initialTime = daily.at,
            initialCharging = daily.charging,
            onSchedule = onChange,
        )
        TextButton(onTurnOff, Modifier.semantics { contentDescription = turnOff }) { Text(stringResource(R.string.daily_scan_turn_off), Modifier.clearAndSetSemantics {}) }
    }
}

/** [at] in the phone's 12 or 24 hour format. */
@Composable
internal fun scheduledTime(at: LocalTime): String {
    val locale = LocalConfiguration.current.locales[0]
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(LocalContext.current)) "Hm" else "hm"), locale).format(at)
}

/** Which scan runs and its phase out of that scan's own: "Video scan · Phase 1 of 2". */
@Composable
private fun PhaseLine(progress: ScanProgress) {
    Text(stringResource(R.string.scan_joined, stringResource(Indexing.scanName(progress.kind)), Indexing.phaseText(LocalResources.current, progress.step, progress.kind)))
}

/** The same stop as the notification's, so a scan can be stopped with notifications off too. The index keeps what is done. */
@Composable
private fun StopButton(onStop: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    OutlinedButton({
        haptics.performHapticFeedback(Haptic.KEEP.type)
        onStop()
    }) { Text(stringResource(R.string.scan_stop)) }
}

/** A line only while the phone is hot enough to slow the scan down: at a moderate or severe level. */
@Composable
private fun HeatLine(heat: Heat?) {
    if (heat == null || heat.level < HeatLevel.MODERATE) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HEAT_ICON_SPACING),
    ) {
        Icon(
            imageVector = Icons.Outlined.Thermostat,
            contentDescription = null,
            modifier = Modifier.size(HEAT_ICON),
        )
        Text(stringResource(R.string.scan_heat_slow), style = MaterialTheme.typography.bodyMedium)
    }
}

private val HEAT_ICON = 16.dp
private val HEAT_ICON_SPACING = 4.dp

private val Icons.Outlined.Thermostat: ImageVector
    get() = thermostatVector

private val thermostatVector: ImageVector by lazy {
    materialIcon(name = "Outlined.Thermostat") {
        materialPath {
            moveTo(15.0f, 13.0f)
            verticalLineTo(5.0f)
            curveToRelative(0.0f, -1.66f, -1.34f, -3.0f, -3.0f, -3.0f)
            reflectiveCurveTo(9.0f, 3.34f, 9.0f, 5.0f)
            verticalLineToRelative(8.0f)
            curveToRelative(-1.21f, 0.91f, -2.0f, 2.36f, -2.0f, 4.0f)
            curveToRelative(0.0f, 2.76f, 2.24f, 5.0f, 5.0f, 5.0f)
            reflectiveCurveToRelative(5.0f, -2.24f, 5.0f, -5.0f)
            curveToRelative(0.0f, -1.64f, -0.79f, -3.09f, -2.0f, -4.0f)
            close()
            moveTo(12.0f, 4.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, 0.45f, 1.0f, 1.0f)
            verticalLineToRelative(1.0f)
            horizontalLineToRelative(-1.0f)
            verticalLineToRelative(1.0f)
            horizontalLineToRelative(1.0f)
            verticalLineToRelative(2.0f)
            horizontalLineToRelative(-1.0f)
            verticalLineToRelative(1.0f)
            horizontalLineToRelative(1.0f)
            verticalLineToRelative(1.0f)
            horizontalLineToRelative(-1.0f)
            verticalLineToRelative(1.0f)
            horizontalLineToRelative(1.0f)
            curveToRelative(0.0f, 0.42f, 0.13f, 0.81f, 0.35f, 1.15f)
            lineToRelative(0.42f, 0.63f)
            lineToRelative(0.67f, 0.35f)
            curveTo(14.28f, 14.6f, 15.0f, 15.75f, 15.0f, 17.0f)
            curveToRelative(0.0f, 1.65f, -1.35f, 3.0f, -3.0f, 3.0f)
            reflectiveCurveToRelative(-3.0f, -1.35f, -3.0f, -3.0f)
            curveToRelative(0.0f, -1.25f, 0.72f, -2.4f, 1.56f, -2.87f)
            lineToRelative(0.67f, -0.35f)
            lineToRelative(0.42f, -0.63f)
            curveToRelative(0.22f, -0.34f, 0.35f, -0.73f, 0.35f, -1.15f)
            verticalLineTo(5.0f)
            curveToRelative(0.0f, -0.55f, 0.45f, -1.0f, 1.0f, -1.0f)
            close()
        }
    }
}

@Preview(name = "Default")
@Preview(name = "Narrow (280 dp)", widthDp = 280)
@Preview(name = "Italian", locale = "it")
@Preview(name = "Large font (1.5x)", fontScale = 1.5f)
@Preview(name = "Narrow Italian large font", widthDp = 280, locale = "it", fontScale = 1.5f)
@Composable
private fun ScanStatusPreview() {
    ScanStatus(
        progress = ScanProgress("detectors", 1200, 10220, leftMs = 3 * 60_000L),
        onScan = {},
        heat = Heat(HeatLevel.MODERATE, 12),
    )
}
