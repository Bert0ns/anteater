// The page at the end of a category (docs/design.md §8): what went to the trash, one Undo for all of it and where to go
// next. What it shows is computed in CategoryEnd.kt.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.trash.TrashedImage
import java.io.File
import java.time.ZoneId

private const val COLUMNS = 4

/** The page is one column, about as wide as the detail pane of the open Fold, so the thumbnails stay small. */
private val PAGE_WIDTH = 480.dp
private val BUTTON_PADDING = PaddingValues(horizontal = 24.dp, vertical = 8.dp)

/** The strings that change with the type of the files. */
private class TypeTexts(val count: Int, val trashed: Int, val kept: Int, val skipped: Int, val undo: Int, val done: Int, val other: Int)

private val MediaType.texts
    get() = when (this) {
        MediaType.IMAGE -> TypeTexts(R.plurals.review_photos, R.plurals.end_trashed_photos, R.plurals.end_kept_photos, R.string.end_skipped_photos, R.plurals.end_undo_photos, R.string.end_title_photos, R.string.end_other_photos)
        MediaType.VIDEO -> TypeTexts(R.plurals.review_videos, R.plurals.end_trashed_videos, R.plurals.end_kept_other, R.string.end_skipped_other, R.plurals.end_undo_videos, R.string.end_title_videos, R.string.end_other_videos)
        MediaType.AUDIO -> TypeTexts(R.plurals.review_audio, R.plurals.end_trashed_audio, R.plurals.end_kept_other, R.string.end_skipped_other, R.plurals.end_undo_audio, R.string.end_title_audio, R.string.end_other_audio)
        MediaType.FILE -> TypeTexts(R.plurals.review_files, R.plurals.end_trashed_files, R.plurals.end_kept_other, R.string.end_skipped_other, R.plurals.end_undo_files, R.string.end_title_files, R.string.end_other_files)
    }

/**
 * The end of [category], in place of its grid. Nothing is tappable at the foot, where the grid's "Trash" button was: that
 * band is [footerHeight] tall and only says how long the trash keeps the files.
 */
@Composable
internal fun CategoryEndPage(
    end: CategoryEnd,
    category: Category,
    mediaType: MediaType,
    /** An Undo left files to review on the category. */
    toReview: Boolean,
    /** False for a moment after a confirmation or an Undo: a second tap meant for the page that went must not act. */
    settled: Boolean,
    loading: Boolean,
    pageTurn: Int,
    /** The last page turn the title took focus for, shared with the grid's header. */
    focusedTurn: MutableIntState,
    footerHeight: Dp,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onNext: (Category) -> Unit,
    onLeave: (CleanTab) -> Unit,
    onReviewAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val texts = mediaType.texts
    val bytes = end.typeDone?.sumOf { it.bytes } ?: end.trashed.sumOf { it.original.size }
    val count = end.typeDone?.sumOf { it.count } ?: end.trashed.size
    val act = { action: () -> Unit -> if (settled) action() }
    val openFold = isOpenFold()
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Fewer thumbnails on a lower window or with large text, so the page needs little or no scrolling. A phone on
        // its side has room for none.
        val fitting = when {
            maxHeight >= 800.dp && !openFold -> 3
            maxHeight >= 620.dp -> 2
            else -> 1
        }
        val rows = when {
            maxHeight < 480.dp -> 0
            LocalDensity.current.fontScale >= LARGE_TEXT -> (fitting - 1).coerceAtLeast(1)
            else -> fitting
        }
        Column {
            ReviewHeader(
                title = if (end.typeDone != null) stringResource(texts.done) else stringResource(R.string.end_title, categoryName(category, mediaType)),
                subtitle = null,
                pageNumber = 1,
                pageCount = 1,
                pageTurn = pageTurn,
                onBack = onBack,
                onInfo = null,
                sortMenu = {},
                focusedTurn = focusedTurn,
                showBack = !openFold,
                focusKey = Triple(category, mediaType, pageTurn),
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val viewport = maxHeight
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Column(Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = PAGE_WIDTH).heightIn(min = viewport).padding(horizontal = Spacing.margin), Arrangement.SpaceBetween) {
                        Column {
                            if (count > 0) {
                                Text(Formatter.formatShortFileSize(context, bytes), style = MaterialTheme.typography.displayMedium)
                            }
                            val sentence = listOfNotNull(
                                if (count > 0) pluralStringResource(texts.trashed, count, count) else stringResource(R.string.end_nothing),
                                end.kept.takeIf { it > 0 && end.typeDone == null }?.let { pluralStringResource(texts.kept, it, it) },
                                stringResource(texts.skipped).takeIf { end.left > 0 && !toReview },
                            ).joinToString(" ")
                            Text(sentence, style = MaterialTheme.typography.bodyLarge)
                            val done = end.typeDone
                            if (done != null) {
                                if (done.isNotEmpty()) {
                                    Column(Modifier.padding(top = 12.dp)) {
                                        HorizontalDivider()
                                        for (summary in done) {
                                            DoneRow(
                                                categoryName(summary.category, mediaType),
                                                pluralStringResource(texts.count, summary.count, summary.count),
                                                Formatter.formatShortFileSize(context, summary.bytes),
                                            )
                                            HorizontalDivider()
                                        }
                                    }
                                }
                            } else if (mediaType in PHOTOS_AND_VIDEOS && rows > 0 && end.trashed.isNotEmpty()) {
                                Thumbnails(end.trashed, rows, Modifier.padding(top = 16.dp))
                            }
                            if (end.trashed.isNotEmpty()) {
                                val label = if (done != null) {
                                    stringResource(R.string.end_undo_type, categoryName(category, mediaType), pluralStringResource(texts.count, end.trashed.size, end.trashed.size))
                                } else {
                                    pluralStringResource(texts.undo, end.trashed.size, end.trashed.size)
                                }
                                val undo = PageAction(label, ActionStyle.OTHER, icon = UndoIcon, enabled = !loading) {
                                    act {
                                        haptics.performHapticFeedback(Haptic.KEEP.type)
                                        onUndo()
                                    }
                                }
                                ActionButton(undo, Modifier.padding(top = 12.dp).heightIn(min = 48.dp), withIcon = true, BUTTON_PADDING)
                            }
                        }
                        Column(Modifier.padding(top = 16.dp, bottom = Spacing.card)) {
                            val back = PageAction(stringResource(R.string.end_back), enabled = !loading) { act { onLeave(mediaType.tab) } }
                            val next = end.next
                            when {
                                toReview -> ActionPair(PageAction(stringResource(R.string.end_review_again), enabled = !loading) { act(onReviewAgain) }, back.copy(style = ActionStyle.OTHER))
                                next != null -> NextCard(next, mediaType, enabled = !loading) { act { onNext(next.summary.category) } }
                                else -> ActionPair(
                                    back,
                                    end.other?.let { other ->
                                        val label = stringResource(other.tab.type.texts.other, Formatter.formatShortFileSize(context, other.bytes))
                                        PageAction(label, ActionStyle.OTHER, enabled = !loading) { act { onLeave(other.tab) } }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            // In the column, not over it, so it never covers a button.
            AppSnackbarHost(snackbar, Modifier.align(Alignment.CenterHorizontally))
            Footer(end, footerHeight)
        }
    }
}

private val CleanTab.type
    get() = MediaType.entries.first { it.tab == this }

/** The page's own buttons, side by side when they fit. Not an [ActionBar]: on the open Fold they stay on the page. */
@Composable
private fun ActionPair(first: PageAction, second: PageAction?) {
    Buttons(Modifier.fillMaxWidth()) {
        for (action in listOfNotNull(first, second)) ActionButton(action, Modifier.heightIn(min = 56.dp), withIcon = true, BUTTON_PADDING)
    }
}

@Composable
private fun Thumbnails(trashed: List<TrashedImage>, rows: Int, modifier: Modifier = Modifier) {
    val cells = rows * COLUMNS
    val shown = trashed.take(cells)
    val more = trashed.size - (cells - 1)
    // A screen reader has the count in the sentence above and on the Undo button.
    Column(modifier.fillMaxWidth().clearAndSetSemantics { testTag = "end-thumbnails" }, Arrangement.spacedBy(Spacing.tile)) {
        for (row in shown.indices.chunked(COLUMNS)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.tile)) {
                for (index in row) {
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(TileShape).border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), TileShape)) {
                        Picture(shown[index].original.mediaType, shown[index].file)
                        if (index == cells - 1 && trashed.size > cells) {
                            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), Alignment.Center) {
                                Text("+$more", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                // An incomplete row keeps the size of the tiles.
                repeat(COLUMNS - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Picture(mediaType: MediaType, file: File) {
    if (mediaType == MediaType.VIDEO) {
        VideoFrame(file, "Review.end", Modifier.fillMaxSize(), small = true)
    } else {
        TracedAsyncImage(file, "Review.end", null, Modifier.fillMaxSize(), tile = true)
    }
}

/** Up to two pictures of the next category, one over the other. */
@Composable
private fun Stack(samples: List<MediaRef>, modifier: Modifier = Modifier) {
    Box(modifier.size(54.dp).clearAndSetSemantics {}) {
        samples.take(2).asReversed().forEachIndexed { index, ref ->
            val front = index == samples.take(2).lastIndex
            Box(Modifier.align(if (front) Alignment.BottomStart else Alignment.TopEnd).size(46.dp).clip(TileShape)) {
                Picture(ref.mediaType, File(ref.path))
            }
        }
    }
}

@Composable
private fun DoneRow(name: String, count: String, size: String) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(count, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(size, Modifier.widthIn(min = 66.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
    }
}

@Composable
private fun NextCard(next: NextCategory, mediaType: MediaType, enabled: Boolean, onGo: () -> Unit) {
    val name = categoryName(next.summary.category, mediaType)
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(LocalPalette.current.card).padding(16.dp)) {
        Text(stringResource(R.string.end_next), Modifier.padding(bottom = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            if (next.samples.isNotEmpty()) Stack(next.samples)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(
                    pluralStringResource(mediaType.texts.count, next.summary.count, next.summary.count),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(Formatter.formatShortFileSize(LocalContext.current, next.summary.bytes), style = MaterialTheme.typography.titleMedium)
        }
        Button(onGo, Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 56.dp), enabled) {
            Text(stringResource(R.string.end_go, name), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(start = 10.dp).size(22.dp))
        }
    }
}

/** How long the trash keeps what the page counts. Nothing here can be tapped. */
@Composable
private fun Footer(end: CategoryEnd, height: Dp) {
    val openFold = isOpenFold()
    Row(
        Modifier.fillMaxWidth().heightIn(min = height).padding(horizontal = 24.dp).testTag("end-footer"),
        Arrangement.spacedBy(8.dp, if (openFold) Alignment.End else Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        val until = end.until ?: return@Row
        val date = until.atZone(ZoneId.systemDefault()).toLocalDate()
        val locale = LocalConfiguration.current.locales[0]
        // Italian elides before the days that start with a vowel sound.
        val sentence = if (date.dayOfMonth in setOf(1, 8, 11)) R.string.end_until_vowel else R.string.end_until
        Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            stringResource(sentence, formatDayMonth(date, date, locale)),
            Modifier.weight(1f, fill = false),
            textAlign = if (openFold) TextAlign.End else TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
