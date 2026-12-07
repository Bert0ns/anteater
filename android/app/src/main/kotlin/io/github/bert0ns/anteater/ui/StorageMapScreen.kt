// Storage map screen (docs/design.md §8): WinDirStat-style treemap of explored folders.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.tracing.trace
import io.github.bert0ns.anteater.R
import kotlin.math.roundToInt

private const val SATURATION = 0.6f
private const val DIMMED_ALPHA = 0.35f

@Composable
private fun summary(size: Long, count: Int): String = pluralStringResource(
    R.plurals.storage_map_summary,
    count,
    Formatter.formatShortFileSize(LocalContext.current, size),
    count,
)

@Composable
fun StorageMapScreen(
    currentFolder: Folder,
    onZoomIn: (Folder) -> Unit,
    modifier: Modifier = Modifier,
    onExclude: (Folder) -> Unit = {},
    /** The map is at its root: with nothing selected, excluding its folder would hide every image. */
    atRoot: Boolean = false,
    baseHue: Float = ROOT_HUE,
) {
    val density = LocalDensity.current
    val selectionColor = MaterialTheme.colorScheme.onSurface
    var selectedBlock by remember(currentFolder) { mutableStateOf<TreemapBlock?>(null) }

    Column(modifier = modifier.fillMaxSize()) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Column(Modifier.padding(16.dp)) {
                val selected = selectedBlock
                val targetFolder = selected?.folder ?: currentFolder
                val isDirectFiles = selected != null && selected.isDirectFiles

                // The name, as the blocks and the list say it: the path took lines and told little more.
                val headline = if (targetFolder.path.isEmpty() || (atRoot && selected == null)) stringResource(R.string.storage_map_root) else targetFolder.name
                val size = if (isDirectFiles) targetFolder.directSize else targetFolder.size
                val count = if (isDirectFiles) targetFolder.directCount else targetFolder.count
                val videoSize = if (isDirectFiles) targetFolder.directVideoSize else targetFolder.videoSize
                val videoCount = if (isDirectFiles) targetFolder.directVideoCount else targetFolder.videoCount
                val audioSize = if (isDirectFiles) targetFolder.directAudioSize else targetFolder.audioSize
                val audioCount = if (isDirectFiles) targetFolder.directAudioCount else targetFolder.audioCount
                val fileSize = if (isDirectFiles) targetFolder.directFileSize else targetFolder.fileSize
                val fileCount = if (isDirectFiles) targetFolder.directFileCount else targetFolder.fileCount
                val summary = summary(size, count)

                val details = if (isDirectFiles) stringResource(R.string.storage_map_card_details_direct, summary) else summary

                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = details,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (videoCount > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.storage_map_video, videoCount, Formatter.formatShortFileSize(LocalContext.current, videoSize), videoCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (audioCount > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.storage_map_audio, audioCount, Formatter.formatShortFileSize(LocalContext.current, audioSize), audioCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (fileCount > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.storage_map_other_files, fileCount, Formatter.formatShortFileSize(LocalContext.current, fileSize), fileCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // The visible way in, beside the second tap on a block.
                val canOpen = selected != null && !isDirectFiles && selected.folder != currentFolder
                // The direct files block has no folder of its own: excluding it would hide the subfolders too.
                val canExclude = targetFolder.path.isNotEmpty() && !isDirectFiles && !(atRoot && selected == null)
                if (canOpen || canExclude) {
                    // One under the other when they do not fit side by side, as with a large font.
                    Buttons(Modifier.fillMaxWidth()) {
                        if (canOpen) TextButton({ selected?.let { onZoomIn(it.folder) } }) { Text(stringResource(R.string.storage_map_open)) }
                        if (canExclude) TextButton({ onExclude(targetFolder) }) { Text(stringResource(R.string.storage_map_exclude)) }
                    }
                }
            }
        }

        if (currentFolder.count <= 0) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.storage_map_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp),
            ) {
                val widthPx = with(density) { maxWidth.toPx().toDouble() }
                val heightPx = with(density) { maxHeight.toPx().toDouble() }
                val gapPx = with(density) { 1.5.dp.toPx().toDouble() }
                val minSizePx = with(density) { 3.dp.toPx().toDouble() }

                val blocks = remember(currentFolder, baseHue, widthPx, heightPx) {
                    trace("StorageMap.layout") {
                        layoutTreemap(
                            folder = currentFolder,
                            bounds = MapRect(0.0, 0.0, widthPx, heightPx),
                            gap = gapPx,
                            minSize = minSizePx,
                            baseHue = baseHue,
                        )
                    }
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("storage_map")
                        .pointerInput(blocks) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val hit = topLevelBlockAt(blocks, offset.x.toDouble(), offset.y.toDouble())
                                    if (hit != null && hit.isSameBlockAs(selectedBlock) && !hit.isDirectFiles && hit.folder != currentFolder) {
                                        onZoomIn(hit.folder)
                                    } else {
                                        selectedBlock = if (hit?.isSameBlockAs(selectedBlock) == true) null else hit
                                    }
                                },
                            )
                        },
                ) {
                    // The selection keeps the old pixel rect when the map is laid out again.
                    val selected = blocks.firstOrNull { it.depth == 0 && it.isSameBlockAs(selectedBlock) }
                    for (block in blocks) {
                        val rect = block.rect
                        val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        val topLeft = Offset(rect.left.toFloat(), rect.top.toFloat())
                        val size = Size(rect.width.toFloat(), rect.height.toFloat())

                        val lightness = (0.50f + block.depth * 0.08f).coerceAtMost(0.85f)
                        val color = Color.hsl(block.hue, SATURATION, lightness)
                            .copy(alpha = if (selected == null || selected.rect.encloses(rect)) 1f else DIMMED_ALPHA)

                        drawRoundRect(
                            color = color,
                            topLeft = topLeft,
                            size = size,
                            cornerRadius = r,
                            style = Fill,
                        )
                    }

                    if (selected != null) {
                        // Drawn last and inset by half the stroke, so no block covers it or clips it.
                        val stroke = 4.dp.toPx()
                        val rect = selected.rect
                        drawRoundRect(
                            color = selectionColor,
                            topLeft = Offset(rect.left.toFloat() + stroke / 2, rect.top.toFloat() + stroke / 2),
                            size = Size(
                                (rect.width.toFloat() - stroke).coerceAtLeast(0f),
                                (rect.height.toFloat() - stroke).coerceAtLeast(0f),
                            ),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                            style = Stroke(width = stroke),
                        )
                    }
                }
                // A node for each top-level block, over the drawing: its name when the block has room for it, and what a
                // screen reader says and taps, since a Canvas has no nodes of its own. They take no touch, so the map's taps pass.
                val selectedTop = blocks.firstOrNull { it.depth == 0 && it.isSameBlockAs(selectedBlock) }
                for (block in blocks.filter { it.depth == 0 }) {
                    BlockLabel(
                        block,
                        selected = block.isSameBlockAs(selectedBlock),
                        dimmed = selectedTop != null && !block.isSameBlockAs(selectedTop),
                        onOpen = if (block.isDirectFiles || block.folder == currentFolder) null else ({ onZoomIn(block.folder) }),
                    ) { selectedBlock = block }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            val subfolders = currentFolder.children
            if (subfolders.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.storage_map_no_subfolders),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    itemsIndexed(subfolders) { index, folder ->
                        val hue = childHue(baseHue, index)
                        val iconColor = Color.hsl(hue, SATURATION, 0.50f)
                        // A row follows the block's rule: the first tap selects the folder and fills the card, the second opens it.
                        val row = TreemapBlock(MapRect(0.0, 0.0, 0.0, 0.0), folder, isDirectFiles = false, depth = 0, hue = hue)
                        val rowSelected = row.isSameBlockAs(selectedBlock)
                        val open = stringResource(R.string.storage_map_open)
                        ListItem(
                            headlineContent = { Text(folder.name) },
                            supportingContent = { Text(summary(folder.size, folder.count)) },
                            leadingContent = {
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .background(iconColor, RoundedCornerShape(4.dp)),
                                )
                            },
                            colors = ListItemDefaults.colors(containerColor = if (rowSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent),
                            modifier = Modifier
                                .selectable(rowSelected) { if (rowSelected) onZoomIn(folder) else selectedBlock = row }
                                // As on a block, a screen reader opens the folder without selecting it first.
                                .semantics {
                                    customActions = listOf(
                                        CustomAccessibilityAction(open) {
                                            onZoomIn(folder)
                                            true
                                        },
                                    )
                                },
                        )
                    }
                }
            }
        }
    }
}

/**
 * The name of [block] where it is drawn, when it fits, and its node for a screen reader, which selects it on a tap and
 * opens it with an action. The name dims with its block, in black or white, whichever reads better on the block's hue.
 */
@Composable
private fun BlockLabel(block: TreemapBlock, selected: Boolean, dimmed: Boolean, onOpen: (() -> Unit)?, onSelect: () -> Unit) {
    val density = LocalDensity.current
    val rect = block.rect
    val width = with(density) { rect.width.toFloat().toDp() }
    val height = with(density) { rect.height.toFloat().toDp() }
    val size = summary(if (block.isDirectFiles) block.folder.directSize else block.folder.size, if (block.isDirectFiles) block.folder.directCount else block.folder.count)
    val name = if (block.isDirectFiles) stringResource(R.string.storage_map_card_details_direct, size) else block.folder.name
    val description = if (block.isDirectFiles) name else stringResource(R.string.scan_joined, name, size)
    val open = stringResource(R.string.storage_map_open)
    // The color the block is drawn with, dimmed over the surface when another folder is selected, picks the ink.
    val fill = Color.hsl(block.hue, SATURATION, 0.5f)
    val drawn = if (dimmed) fill.copy(alpha = DIMMED_ALPHA).compositeOver(MaterialTheme.colorScheme.surface) else fill
    // Above a luminance of about 0.18, black has more contrast than white.
    val ink = if (drawn.luminance() > 0.18f) Color.Black else Color.White
    Box(
        Modifier
            .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
            .size(width, height)
            .clearAndSetSemantics {
                contentDescription = description
                this.selected = selected
                onClick {
                    onSelect()
                    true
                }
                if (onOpen != null) {
                    customActions = listOf(
                        CustomAccessibilityAction(open) {
                            onOpen()
                            true
                        },
                    )
                }
            }
            .padding(4.dp),
    ) {
        if (!block.isDirectFiles && width >= LABEL_MIN_WIDTH && height >= LABEL_MIN_HEIGHT) {
            Text(block.folder.name, Modifier.alpha(if (dimmed) DIMMED_ALPHA else 1f), color = ink, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val LABEL_MIN_WIDTH = 56.dp
private val LABEL_MIN_HEIGHT = 28.dp
