package io.github.bert0ns.anteater.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * "Schedule" and its sheet: a time picker, 23:00 at first, and a "Wait for the charger" switch, off at first. Used by
 * compression batches (docs/design.md §8).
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

/** [at] in the phone's 12 or 24 hour format. */
@Composable
internal fun scheduledTime(at: LocalTime): String {
    val locale = LocalConfiguration.current.locales[0]
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(LocalContext.current)) "Hm" else "hm"), locale).format(at)
}
