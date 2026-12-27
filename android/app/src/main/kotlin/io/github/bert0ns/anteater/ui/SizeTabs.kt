package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/**
 * A tab with the size of its type under the name. [done] puts a check before [detail], for a type with nothing left,
 * [spoken] is what a screen reader hears when the two lines alone do not say what the size is, and [dot] draws a small
 * color swatch before the name to link the tab to a chart or breakdown bar.
 */
data class SizeTab(val name: String, val detail: String, val done: Boolean = false, val spoken: String? = null, val dot: Color? = null)

/** A [SizeTab.detail] in words, as "to scan", can take two lines. A size cannot: "3 / GB" reads as two things. */
private val SizeTab.wraps get() = detail.none { it.isDigit() || it == '?' }

/**
 * Tabs of equal width with a line under the selected one. A tab whose text is wider takes what it needs from the
 * others. When all of them do not fit, as with a large font in the narrow panel of the open Fold, a detail in words
 * goes on two lines, and when that is not enough they scroll.
 */
@Composable
fun SizeTabs(tabs: List<SizeTab>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = Spacing.margin)) {
        // Capture viewport width in an outer Layout rather than BoxWithConstraints to avoid subcomposition during layout.
        var viewportWidth = 0
        Layout(
            content = {
                Layout(
                    { tabs.forEachIndexed { index, tab -> OneTab(tab, index, index == selected) { onSelect(index) } } },
                    Modifier.horizontalScroll(rememberScrollState()).selectableGroup().semantics {
                        collectionInfo = CollectionInfo(rowCount = 1, columnCount = tabs.size)
                    },
                ) { measurables, _ ->
                    val width = viewportWidth
                    val widths = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
                    val needed = widths.sum()
                    val least = measurables.mapIndexed { index, it -> if (tabs[index].wraps) it.minIntrinsicWidth(Constraints.Infinity) else widths[index] }
                    val fitted = when {
                        widths.all { it * widths.size <= width } -> widths.indices.map { (width + it) / widths.size }
                        needed <= width -> widths.mapIndexed { index, it -> it + (width - needed + index) / widths.size }
                        // Only the tabs that wrap give room up, the widest first.
                        least.sum() <= width -> widths.toMutableList().also { fitted ->
                            repeat(needed - width) {
                                val widest = fitted.indices.filter { fitted[it] > least[it] }.maxBy { fitted[it] }
                                fitted[widest]--
                            }
                        }
                        else -> widths
                    }
                    val height = measurables.indices.maxOf { measurables[it].minIntrinsicHeight(fitted[it]) }
                    val placeables = measurables.mapIndexed { index, it -> it.measure(Constraints.fixed(fitted[index], height)) }
                    layout(fitted.sum(), height) {
                        var x = 0
                        for (placeable in placeables) {
                            placeable.placeRelative(x, 0)
                            x += placeable.width
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { measurables, constraints ->
            viewportWidth = constraints.maxWidth
            val child = measurables.single().measure(constraints)
            layout(child.width, child.height) { child.placeRelative(0, 0) }
        }
        HorizontalDivider()
    }
}

@Composable
private fun OneTab(tab: SizeTab, index: Int, selected: Boolean, onClick: () -> Unit) {
    val line = MaterialTheme.colorScheme.primary
    val color = if (selected) line else MaterialTheme.colorScheme.onSurfaceVariant
    // Tabs that scroll show the selected one, as when a page opens on the tab used last.
    val intoView = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { if (selected) intoView.bringIntoView() }
    Column(
        Modifier
            .testTag("sizeTab")
            .bringIntoViewRequester(intoView)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .semantics {
                collectionItemInfo = CollectionItemInfo(rowIndex = 0, rowSpan = 1, columnIndex = index, columnSpan = 1)
                if (tab.spoken != null) contentDescription = tab.spoken
            }
            .drawBehind {
                val thickness = 3.dp.toPx()
                if (selected) drawRect(line, Offset(0f, size.height - thickness), Size(size.width, thickness))
            }
            // At least a target wide, also where a long neighbor leaves no room to share.
            .sizeIn(minWidth = 48.dp, minHeight = 52.dp)
            .padding(start = 2.dp, top = 6.dp, end = 2.dp, bottom = 8.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        // With a spoken text of its own, the two lines are not read a second time.
        val silent = if (tab.spoken != null) Modifier.clearAndSetSemantics {} else Modifier
        Row(silent, verticalAlignment = Alignment.CenterVertically) {
            if (tab.dot != null) Box(Modifier.padding(end = 4.dp).size(8.dp).clip(CircleShape).background(tab.dot))
            Text(tab.name, color = color, style = MaterialTheme.typography.titleSmall, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false)
        }
        Row(silent, verticalAlignment = Alignment.CenterVertically) {
            if (tab.done) Icon(Icons.Filled.Check, null, Modifier.padding(end = 2.dp).size(16.dp), tint = color)
            Text(tab.detail, color = color, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, maxLines = if (tab.wraps) 2 else 1, softWrap = tab.wraps)
        }
    }
}
