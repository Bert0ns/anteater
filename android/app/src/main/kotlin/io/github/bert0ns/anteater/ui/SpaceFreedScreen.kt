// The space freed so far and how it grew (docs/design.md §8), drawn on a Canvas as the storage map is.
package io.github.bert0ns.anteater.ui

import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.trash.Freed
import io.github.bert0ns.anteater.trash.FreedBar
import io.github.bert0ns.anteater.trash.FreedChart
import io.github.bert0ns.anteater.trash.FreedKind
import io.github.bert0ns.anteater.trash.FreedPeriod
import io.github.bert0ns.anteater.trash.FreedStep
import io.github.bert0ns.anteater.trash.bytesByKind
import io.github.bert0ns.anteater.trash.freedChart
import io.github.bert0ns.anteater.trash.totalBytes
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val CHART_HEIGHT = 160.dp

/** [records] is null while the history is read. */
@Composable
fun SpaceFreedScreen(records: List<Freed>?, modifier: Modifier = Modifier, today: LocalDate = remember { LocalDate.now() }) {
    if (records == null) return
    if (records.isEmpty()) {
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Text(stringResource(R.string.space_freed_none), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.space_freed_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    var period by rememberSaveable { mutableStateOf(FreedPeriod.WEEK) }
    val chart = remember(records, period, today) { freedChart(records, period, today) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) {}) {
            Text(size(records.totalBytes()), style = MaterialTheme.typography.displaySmall)
            Text(stringResource(R.string.space_freed_all_time), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider()
        Heading(R.string.space_freed_over_time)
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in FreedPeriod.entries) FilterChip(choice == period, { period = choice }, { Text(stringResource(choice.label)) })
        }
        Chart(chart, period)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Heading(R.string.space_freed_by_source)
        for ((kind, bytes) in records.bytesByKind()) {
            ListItem(headlineContent = { Text(stringResource(kind.label)) }, supportingContent = { Text(size(bytes)) }, modifier = Modifier.semantics(mergeDescendants = true) {})
        }
        Text(
            stringResource(R.string.space_freed_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun Heading(title: Int) = Text(
    stringResource(title),
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
)

/**
 * What the period freed, then a bar for each step of it, as high as its share of the highest one, which the line above
 * the chart names. The dates of the first and the last bar sit under it, as text, so they follow the font scale.
 */
@Composable
private fun Chart(chart: FreedChart, period: FreedPeriod) {
    val total = stringResource(period.total, size(chart.bytes))
    val peak = chart.bars.maxBy { it.bytes }
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(chart.step, locale) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, chart.step.skeleton), locale) }
    fun date(bar: FreedBar) = format.format(bar.start)
    val highest = if (peak.bytes > 0) stringResource(R.string.space_freed_peak, date(peak), size(peak.bytes)) else stringResource(R.string.space_freed_period_empty)
    val description = stringResource(R.string.scan_joined, total, highest)

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(total, style = MaterialTheme.typography.titleMedium)
        Text(highest, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val bar = MaterialTheme.colorScheme.primary
        val axis = MaterialTheme.colorScheme.outlineVariant
        // Time runs the way the text does.
        val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
        Box(Modifier.padding(top = 12.dp)) {
            Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT).testTag("space_freed_chart").semantics { contentDescription = description }) {
                val slot = size.width / chart.bars.size
                val gap = minOf(slot * 0.25f, 8.dp.toPx())
                val line = 1.dp.toPx()
                val radius = CornerRadius(minOf(4.dp.toPx(), (slot - gap) / 2))
                // The line of the highest bar, so the others read against it.
                if (peak.bytes > 0) drawRect(axis, Offset.Zero, Size(size.width, line))
                drawRect(axis, Offset(0f, size.height - line), Size(size.width, line))
                chart.bars.forEachIndexed { index, it ->
                    if (it.bytes <= 0) return@forEachIndexed
                    // At least a sliver, so a small day beside a big one is still there.
                    val height = maxOf(size.height * it.bytes / peak.bytes, 3.dp.toPx())
                    val position = if (rightToLeft) chart.bars.lastIndex - index else index
                    drawRoundRect(bar, Offset(position * slot + gap / 2, size.height - height), Size(slot - gap, height), radius)
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(date(chart.bars.first()), style = MaterialTheme.typography.labelMedium)
            Text(date(chart.bars.last()), style = MaterialTheme.typography.labelMedium)
        }
    }
}

private val FreedPeriod.label: Int
    get() = when (this) {
        FreedPeriod.WEEK -> R.string.space_freed_week
        FreedPeriod.MONTH -> R.string.space_freed_month
        FreedPeriod.ALL -> R.string.space_freed_all_time
    }

private val FreedPeriod.total: Int
    get() = when (this) {
        FreedPeriod.WEEK -> R.string.space_freed_in_week
        FreedPeriod.MONTH -> R.string.space_freed_in_month
        FreedPeriod.ALL -> R.string.space_freed_in_all
    }

private val FreedStep.skeleton: String
    get() = when (this) {
        FreedStep.DAY -> "dMMM"
        FreedStep.MONTH -> "yMMM"
        FreedStep.YEAR -> "y"
    }

private val FreedKind.label: Int
    get() = when (this) {
        FreedKind.DELETED_PHOTOS -> R.string.space_freed_deleted_photos
        FreedKind.DELETED_VIDEOS -> R.string.space_freed_deleted_videos
        FreedKind.DELETED_AUDIO -> R.string.space_freed_deleted_audio
        FreedKind.DELETED_FILES -> R.string.space_freed_deleted_files
        FreedKind.COMPRESSED_PHOTOS -> R.string.space_freed_compressed_photos
        FreedKind.COMPRESSED_VIDEOS -> R.string.space_freed_compressed_videos
    }

@Composable
private fun size(bytes: Long) = Formatter.formatShortFileSize(LocalContext.current, bytes)
