// The review screens (docs/design.md §8): categories, a preselected grid per category, and the
// summary before trashing.
package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.materialIcon
import androidx.compose.material.icons.materialPath
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.files.fileKind
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.PHOTOS_AND_VIDEOS
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.FileItem
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.review.SINGLE_VIDEO_CATEGORIES
import io.github.bert0ns.anteater.trash.TrashRetention
import kotlinx.coroutines.flow.drop
import java.io.File

/** The category's name, which agrees with [mediaType] where a language needs it: Italian says "Inoltrate" of photos and "Inoltrati" of videos. */
@Composable
fun categoryName(category: Category, mediaType: MediaType = MediaType.IMAGE): String = stringResource(
    when (category) {
        Category.EXACT_DUPLICATE -> R.string.category_exact_duplicate
        Category.NEAR_DUPLICATE -> R.string.category_near_duplicate
        Category.BURST -> R.string.category_burst
        Category.BLURRY -> R.string.category_blurry
        Category.BAD_EXPOSURE -> R.string.category_bad_exposure
        Category.SCREENSHOT -> R.string.category_screenshot
        Category.DOCUMENT -> R.string.category_document
        Category.FORWARDED -> if (mediaType == MediaType.VIDEO) R.string.category_forwarded_videos else R.string.category_forwarded
        Category.STICKER -> R.string.category_sticker
        Category.TAKES -> R.string.category_takes
        Category.SHORT_CLIPS -> R.string.category_short_clips
        Category.EMPTY_TEMPORARY -> R.string.category_empty_temporary
        Category.SHORT_AUDIO -> R.string.category_short_audio
        Category.INSTALLED_APK -> R.string.category_installed_apk
    },
)

@Composable
fun CategoryList(categories: List<CategorySummary>, freeableBytes: Long, onOpen: (Category) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize()) {
        if (freeableBytes > 0) {
            item {
                Text(
                    stringResource(R.string.freeable_total, Formatter.formatShortFileSize(LocalContext.current, freeableBytes)),
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        items(categories, key = { it.category }) { summary ->
            val canOpen = summary.hasDetector && summary.count > 0
            ListItem(
                headlineContent = { Text(categoryName(summary.category)) },
                supportingContent = {
                    Text(
                        if (!summary.hasDetector) {
                            stringResource(R.string.category_coming_soon)
                        } else {
                            // The header says once what the numbers are: images to review and the space they can free.
                            val count = pluralStringResource(R.plurals.category_images, summary.count, summary.count)
                            if (summary.count == 0) count else stringResource(R.string.scan_joined, count, Formatter.formatShortFileSize(LocalContext.current, summary.bytes))
                        },
                    )
                },
                // Greyed out like a disabled button: there is nothing to open.
                modifier = Modifier.clickable(enabled = canOpen) { onOpen(summary.category) }.alpha(if (canOpen) 1f else 0.5f),
            )
            HorizontalDivider()
        }
    }
}

/** The control of the category screen's top bar: one menu with the review order to choose. */
@Composable
fun ReviewOrderMenu(selected: ReviewOrder, options: List<ReviewOrder>, sizeTitle: Int = R.string.review_order_size, onSelect: (ReviewOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(SortIcon, stringResource(R.string.review_order)) }
    DropdownMenu(open, { open = false }) {
        for (grouping in options) {
            DropdownMenuItem(
                text = { Text(stringResource(if (grouping == ReviewOrder.SIZE) sizeTitle else grouping.title)) },
                leadingIcon = { if (grouping == selected) Icon(Icons.Default.Check, null) },
                onClick = {
                    open = false
                    onSelect(grouping)
                },
            )
        }
    }
}

/** Three lines of falling length. The core icon set has no sort icon and the extended one is large. */
private val SortIcon = ImageVector.Builder("Sort", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(3f, 6f)
        horizontalLineTo(21f)
        verticalLineTo(8f)
        horizontalLineTo(3f)
        close()
        moveTo(3f, 11f)
        horizontalLineTo(15f)
        verticalLineTo(13f)
        horizontalLineTo(3f)
        close()
        moveTo(3f, 16f)
        horizontalLineTo(9f)
        verticalLineTo(18f)
        horizontalLineTo(3f)
        close()
    }
}.build()

private val ReviewOrder.title
    get() = when (this) {
        ReviewOrder.OFF -> R.string.review_order_off
        ReviewOrder.DAY -> R.string.review_order_day
        ReviewOrder.WEEK -> R.string.review_order_week
        ReviewOrder.MONTH -> R.string.review_order_month
        ReviewOrder.SIZE -> R.string.review_order_size
    }

/**
 * A thumbnail that is marked for the trash or kept. Tap toggles, a long press shows it full size.
 * A screen reader hears why the image is here and how it is marked, and gets both as actions too.
 * A video tile that moves, by [motion], plays its clip over its frame or shows its slideshow.
 */
@Composable
private fun Tile(item: ReviewItem, marked: Boolean, motion: TileMotion, onTap: () -> Unit, onHold: () -> Unit) {
    val state = stringResource(
        when {
            marked -> R.string.selected_for_trash
            item.isBest -> R.string.kept_best_copy
            else -> R.string.kept
        },
    )
    val why = item.reasons.firstNotNullOfOrNull(::reasonOf)?.text() ?: File(item.image.path).name
    val video = item.image.mediaType == MediaType.VIDEO
    // A video's tile shows its length and size, so takes of one moment compare at a glance, and the description says them too.
    val details = lengthAndSize(item.image.size, item.durationMs?.let(::formatLength))
    val described = stringResource(R.string.tile_description, if (video) stringResource(R.string.tile_description, File(item.image.path).name, details) else why, state)
    // The tile's own description hides the heart's from a screen reader, so it says it too.
    val favorite = stringResource(if (video) R.string.favorite_video else R.string.favorite)
    val description = if (item.isFavorite) stringResource(R.string.tile_description, described, favorite) else described
    val toggle = stringResource(if (marked) R.string.action_keep else R.string.action_trash)
    val open = stringResource(R.string.action_open_full_size)
    Box(
        Modifier.aspectRatio(1f).padding(2.dp)
            .border(if (marked) 3.dp else 0.dp, if (marked) markColor else Color.Transparent)
            .combinedClickable(onClick = onTap, onClickLabel = toggle, onLongClick = onHold, onLongClickLabel = open)
            .semantics {
                contentDescription = description
                customActions = listOf(
                    CustomAccessibilityAction(toggle) {
                        onTap()
                        true
                    },
                    CustomAccessibilityAction(open) {
                        onHold()
                        true
                    },
                )
            },
    ) {
        if (video) {
            val file = File(item.image.path)
            VideoFrame(file, "Review.tile", Modifier.fillMaxSize(), unreadable = item.unreadable)
            motion.Over(item.image, item.durationMs, Modifier.fillMaxSize())
            Text(details, Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.6f)).padding(4.dp).clearAndSetSemantics {}, color = Color.White, style = MaterialTheme.typography.labelSmall)
        } else {
            TracedAsyncImage(File(item.image.path), "Review.tile", null, Modifier.fillMaxSize(), tile = true)
        }
        // A kept tile is a plain photo, so a check means "selected" everywhere in the app. A favourite's heart takes
        // the top right corner when the image is marked, so the trash badge moves left of it.
        if (marked) {
            Row(Modifier.align(Alignment.TopEnd).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Default.Delete, contentDescription = null, tint = Color.White, modifier = Modifier.background(markColor, MaterialTheme.shapes.small))
                if (item.isFavorite) FavoriteHeart(description = favorite)
            }
        } else if (item.isFavorite) {
            FavoriteHeart(Modifier.align(Alignment.BottomEnd).padding(4.dp), favorite)
        }
        if (item.isBest) {
            Text(
                stringResource(R.string.best_copy),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                // The description already says it is the best copy.
                // A video's size takes the bottom left corner.
                modifier = Modifier.align(if (video) Alignment.TopStart else Alignment.BottomStart).background(Color.Black.copy(alpha = 0.6f)).padding(4.dp).clearAndSetSemantics {},
            )
        }
    }
}

/**
 * The tiles of a video review that move (#457), in grid order: every video of a review of single videos, the best copy of
 * each group of copies, and the longest take of each moment, since the user compares the others against it. An unreadable
 * video never moves. A short clip or a take loops whole, and the other videos, which can be long, their first
 * [LONG_LOOP_MS].
 */
internal fun movingTiles(category: Category, page: List<ReviewGroup>): List<Mover> = when (category) {
    in SINGLE_VIDEO_CATEGORIES -> page.flatMap { it.images }.filterNot { it.unreadable }
    Category.EXACT_DUPLICATE, Category.NEAR_DUPLICATE -> page.mapNotNull { group -> group.images.firstOrNull { it.isBest && !it.unreadable } }
    // The longest readable take, so a moment whose longest take cannot be read still moves.
    Category.TAKES -> page.mapNotNull { group -> group.images.filterNot { it.unreadable }.maxByOrNull { it.durationMs ?: 0 } }
    else -> emptyList()
}.map { Mover(it.image, it.pixels, it.durationMs, if (category == Category.SHORT_CLIPS || category == Category.TAKES) null else LONG_LOOP_MS) }

/** The badge of a tile selected for an action, in Compress and in the trash. A check means "selected" everywhere. */
@Composable
internal fun SelectedCheck(modifier: Modifier = Modifier) {
    Icon(Icons.Filled.Check, null, modifier.background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small), tint = MaterialTheme.colorScheme.onPrimary)
}

/** Tells the image is a favourite in the gallery. The dark disc keeps the heart legible on a light photo, and the pink on a dark one. */
@Composable
internal fun FavoriteHeart(modifier: Modifier = Modifier, description: String = stringResource(R.string.favorite)) {
    Icon(
        Icons.Filled.Favorite,
        contentDescription = description,
        tint = Color(0xFFFF6B81),
        modifier = modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(3.dp).size(18.dp),
    )
}

@Composable
fun CategoryScreen(
    page: List<ReviewGroup>,
    remaining: Int,
    marked: Set<String>,
    grouped: Boolean,
    onToggle: (MediaRef) -> Unit,
    /** Gets the paths to trash and to keep that the user confirmed, so an apply is of what they saw. */
    onApply: (toTrash: Set<String>, toKeep: Set<String>) -> Unit,
    /** Gets the ids of the groups on screen, so a skip is of what the user saw. */
    onSkip: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
    /** Shown right above the button, which a snackbar at the bottom of the screen would cover. */
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    onExcludeFolder: (MediaRef) -> Unit = {},
    /** Makes the image a gallery favourite, or takes the mark off, from the full size view. */
    onFavorite: (MediaRef, Boolean) -> Unit = { _, _ -> },
    reviewOrder: ReviewOrder = ReviewOrder.OFF,
    retentionDays: Int = TrashRetention.DEFAULT_DAYS,
    /** A change is running: the page on screen is about to be replaced, so confirming it is off. */
    loading: Boolean = false,
    /** What the page holds: the texts say "images" or "videos". */
    mediaType: MediaType = MediaType.IMAGE,
    /** The category on screen, which says which video tiles move (#457). */
    category: Category? = null,
    /** False while the phone is hot or in battery saver: the tiles that would play show the slideshow instead. */
    canPlay: Boolean = true,
    /** Goes up when a page was applied, so the next one is told apart from the same page read again. */
    pageTurn: Int = 0,
) {
    val videos = mediaType == MediaType.VIDEO
    // Files have no picture: rows and a full size view as in "Largest files".
    val files = mediaType !in PHOTOS_AND_VIDEOS
    // Audio rows play in the list's one player, with the mini-player above the buttons (#624).
    val playback = if (mediaType == MediaType.AUDIO) rememberAudioPlayback(advance = true) else null
    val locale = LocalConfiguration.current.locales[0]
    val haptics = LocalHapticFeedback.current
    var askFavorites by remember { mutableStateOf(false) }
    var fullSize by remember { mutableStateOf<MediaRef?>(null) }
    // The video tiles' loops, whose players the full size view waits for.
    val loops = remember { LoopPlayers() }
    val images = page.flatMap { it.images }
    if (playback != null) {
        val paths = images.map { it.image.path }
        LaunchedEffect(paths) { playback.setQueue(paths) }
    }
    val toTrash = images.filter { it.image.path in marked }
    val favorites = toTrash.count { it.isFavorite }
    // Candidates only, as the header counts: a group's best copy is there for comparison, and nobody chose to keep it.
    val toKeepCount = if (grouped) images.count { it.isCandidate && it.image.path !in marked } else images.size - toTrash.size
    // The button with its counts, the 30 day trash and the Undo snackbar are the confirmation (D6). Only a favourite asks first.
    val apply = {
        haptics.performHapticFeedback((if (toTrash.isEmpty()) Haptic.KEEP else Haptic.TRASH).type)
        val trashPaths = toTrash.map { it.image.path }.toSet()
        // The page gives way to the next one.
        playback?.stop()
        onApply(trashPaths, images.map { it.image.path }.toSet() - trashPaths)
    }
    Column(modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (images.isNotEmpty()) {
                // Candidates only: a group shows its best copy too, for comparison.
                val shown = images.count { it.isCandidate }
                val more = remaining > shown
                val position = when {
                    files -> if (more) R.plurals.page_more_files else R.plurals.page_last_files
                    videos -> if (more) R.plurals.page_more_videos else R.plurals.page_last_videos
                    else -> if (more) R.plurals.page_more else R.plurals.page_last
                }
                Text(pluralStringResource(position, remaining, shown, remaining), style = MaterialTheme.typography.titleSmall)
            }
            if (images.isEmpty()) {
                val done = when {
                    files -> R.string.review_done_files
                    videos -> R.string.review_done_videos
                    else -> R.string.review_done
                }
                Text(stringResource(done), style = MaterialTheme.typography.bodySmall)
            } else if (images.none { it.suggestTrash && !it.isFavorite }) {
                // Takes, or a group whose best copy is in the trash or a sticker: a tap marks, so "tap to keep" would be wrong.
                val hint = when {
                    files -> R.string.review_hint_unmarked_files
                    videos -> R.string.review_hint_unmarked_videos
                    else -> R.string.review_hint_unmarked
                }
                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
            } else if (files) {
                Text(stringResource(R.string.review_hint_files), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(stringResource(if (videos) R.string.review_hint_videos else R.string.review_hint) + " " + stringResource(R.string.review_hint_gestures), style = MaterialTheme.typography.bodySmall)
            }
        }
        // A new grouping reorders the page: start at its top instead of in the middle of it.
        val grid = rememberLazyGridState()
        LaunchedEffect(reviewOrder, pageTurn) { grid.scrollToItem(0) }
        // So does the next page, or its first groups, already marked, would sit above the screen (#704): the one after an apply,
        // which can still hold a group of the last, and any page with other groups. One that only lost some keeps its place.
        val groups = page.map { it.id }.toSet()
        var shownGroups by remember { mutableStateOf(groups) }
        LaunchedEffect(groups) {
            if (groups.none { it in shownGroups }) grid.scrollToItem(0)
            shownGroups = groups
        }
        val movers = remember(page, category, videos) { if (videos && category != null) movingTiles(category, page) else emptyList() }
        val motion = rememberTileMotion(grid, movers, fullSize != null, canPlay, loops)
        val columns = when {
            files -> GridCells.Fixed(1)
            videos && category in SINGLE_VIDEO_CATEGORIES -> videoColumns()
            else -> GridCells.Adaptive(110.dp)
        }
        LazyVerticalGrid(columns, Modifier.weight(1f), grid) {
            for ((position, group) in page.withIndex()) {
                if (group.date != null && group.date != page.getOrNull(position - 1)?.date) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "date-${group.id}") {
                        Text(
                            reviewOrder.label(group.date, locale),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            // At the text margin of the header above, not at the edge of the tiles.
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                if (grouped) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "header-${group.id}") {
                        Column {
                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            if (group.hasExcludedCopy) {
                                Text(stringResource(R.string.excluded_copy), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp))
                            }
                            if (group.hasTrashedBestCopy) {
                                Text(stringResource(R.string.trashed_best_copy), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp))
                            }
                            if (group.hasHiddenBestCopy) {
                                Text(stringResource(R.string.hidden_best_copy), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp))
                            }
                        }
                    }
                }
                items(group.images, key = { it.image.path }) { item ->
                    val onTap = {
                        haptics.performHapticFeedback(Haptic.TICK.type)
                        onToggle(item.image)
                    }
                    if (playback != null) {
                        val reason = item.reasons.firstNotNullOfOrNull(::reasonOf)?.text()
                        AudioRow(item.image, item.durationMs, item.image.path in marked, playback, reason, onToggle = onTap) {
                            playback.stop()
                            fullSize = item.image
                        }
                    } else if (files) {
                        val reason = item.reasons.firstNotNullOfOrNull(::reasonOf)?.text()
                        FileRow(FileItem(item.image, fileKind(item.image.path)), item.image.path in marked, reason, onTap, onHold = { fullSize = item.image })
                    } else {
                        Tile(item, item.image.path in marked, motion, onTap, onHold = { fullSize = item.image })
                    }
                }
            }
        }
        AppSnackbarHost(snackbar)
        if (playback != null) AudioMiniPlayer(playback)
        if (images.isNotEmpty()) {
            Buttons(Modifier.fillMaxWidth().padding(16.dp)) {
                Button(onClick = { if (favorites > 0) askFavorites = true else apply() }, enabled = !loading) {
                    Text(stringResource(R.string.apply, toTrash.size, toKeepCount))
                }
                OutlinedButton(onClick = {
                    haptics.performHapticFeedback(Haptic.TICK.type)
                    playback?.stop()
                    onSkip(page.map { it.id }.toSet())
                }) { Text(stringResource(R.string.skip)) }
            }
        }
    }
    // A favourite was marked on purpose, by a tap, but trashing one is never a surprise.
    if (askFavorites && favorites > 0) {
        val size = Formatter.formatShortFileSize(LocalContext.current, toTrash.sumOf { it.image.size })
        AlertDialog(
            onDismissRequest = { askFavorites = false },
            icon = { Icon(Icons.Filled.Favorite, contentDescription = null) },
            title = { Text(pluralStringResource(if (videos) R.plurals.videos_summary_title else R.plurals.summary_title, toTrash.size, toTrash.size)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pluralStringResource(if (videos) R.plurals.videos_summary_body else R.plurals.summary_body, retentionDays, size, retentionDays))
                    Text(pluralStringResource(if (videos) R.plurals.videos_summary_favorites else R.plurals.summary_favorites, favorites, favorites), fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                TextButton({
                    askFavorites = false
                    apply()
                }, enabled = !loading, colors = destructive()) { Text(stringResource(R.string.summary_confirm_favorites)) }
            },
            dismissButton = { TextButton({ askFavorites = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    // A skip, an apply or an exclusion can take the image off the page while it is open.
    LaunchedEffect(images, fullSize) {
        if (fullSize != null && images.none { it.image == fullSize }) fullSize = null
    }
    fullSize?.let { start ->
        val exclude: (MediaRef) -> Unit = {
            fullSize = null
            haptics.performHapticFeedback(Haptic.KEEP.type)
            onExcludeFolder(it)
        }
        if (files) {
            FileCategoryFullSize(images, start, marked, onToggle, exclude, audio = playback != null) { fullSize = null }
        } else {
            FullSize(images, start, marked, onToggle, loops, exclude, onFavorite) { fullSize = null }
        }
    }
}

/** The files of a file category at full size, as "Largest files" opens them, with the reasons each was flagged. [audio] plays them in [AudioFullSize]. */
@Composable
private fun FileCategoryFullSize(
    items: List<ReviewItem>,
    start: MediaRef,
    marked: Set<String>,
    onToggle: (MediaRef) -> Unit,
    onExcludeFolder: (MediaRef) -> Unit,
    audio: Boolean,
    onClose: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val byPath = items.associateBy { it.image.path }
    val views = items.map { FileView(it.image.path, it.image, fileKind(it.image.path)) }
    val toggle: (String) -> Unit = { path ->
        byPath[path]?.let {
            haptics.performHapticFeedback(Haptic.TICK.type)
            onToggle(it.image)
        }
    }
    val actions: @Composable ColumnScope.(FileView) -> Unit = { file ->
        for (reason in byPath[file.path]?.reasons.orEmpty().mapNotNull(::reasonOf)) {
            Text(reason.text(), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
        // The app has no right to install packages.
        if (file.kind != FileKind.APK) OpenWithButton(file.path)
        TextButton(
            onClick = { onExcludeFolder(file.original) },
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
        ) { Text(stringResource(R.string.exclude_folder)) }
    }
    if (audio) AudioFullSize(views, start.path, marked, toggle, onClose, durationMs = { byPath[it]?.durationMs }, actions = actions) else FileFullSize(views, start.path, marked, toggle, onClose, actions)
}

/**
 * The images of the list at full size, to tell real blur from a small thumbnail. Swipe to page,
 * pinch to zoom, and drag to pan once zoomed. A checkbox says whether the grid marks the image
 * for the trash and toggles that mark, which writes nothing on its own, a heart makes the image a gallery
 * favourite or takes that off, and the view offers to never suggest the image's folder again.
 */
@Composable
private fun FullSize(
    items: List<ReviewItem>,
    start: MediaRef,
    marked: Set<String>,
    onToggle: (MediaRef) -> Unit,
    /** The grid's loops, which release their players before a video plays here. */
    loops: LoopPlayers,
    onExcludeFolder: (MediaRef) -> Unit,
    onFavorite: (MediaRef, Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    // A page holds one media type. The player is made when the first video plays, so an image page never makes one.
    val video = start.mediaType == MediaType.VIDEO
    val playback = rememberVideoPlayback(loops = loops)
    val paths = items.map { it.image.path }
    LaunchedEffect(paths) { if (playback.loaded != null && playback.loaded !in paths) playback.stop() }
    val page: @Composable (Int) -> Unit = { page ->
        items.getOrNull(page)?.let { VideoPage(File(it.image.path), "Review.fullSize", playback, it.unreadable, onClose) }
    }
    FullSizeViewer(
        paths,
        start.path,
        onClose,
        image = if (video) {
            page
        } else {
            { ZoomableImage(paths[it], onClose) }
        },
        onPage = { if (playback.loaded != paths.getOrNull(it)) playback.stop() },
    ) { page ->
        val current = items.getOrNull(page) ?: return@FullSizeViewer // the page emptied under the dialog; CategoryScreen closes it next
        FullSizeToggle(current.image.path in marked, stringResource(R.string.selected_for_trash), markColor, Color.White) {
            haptics.performHapticFeedback(Haptic.TICK.type)
            onToggle(current.image)
        }
        val marked = current.image.path in marked
        val inGallery = rememberInGallery(current.image.path)
        val heart: @Composable () -> Unit = {
            FavoriteToggle(current.isFavorite, enabled = !marked, offReason = if (video) R.string.favorite_off_marked_video else R.string.favorite_off_marked, inGallery = inGallery) {
                haptics.performHapticFeedback(Haptic.TICK.type)
                onFavorite(current.image, it)
            }
        }
        FullSizeBar(current.image.path, current.isFavorite, heart = heart, playback = playback.takeIf { video }) {
            if (video) {
                val file = File(current.image.path)
                val key = "${current.image.path}|${current.image.size}|${current.image.mtimeNs}"
                // The index's length when it has one, as in "Largest videos"; else the retriever's, unless the file cannot be read.
                val length = current.durationMs ?: if (current.unreadable) null else rememberLengthMillis(file, key)
                VideoControls(playback, file, "Review.fullSize", length, current.unreadable)
                Text(videoDetails(current.image.size, length?.let(::formatLength)), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
            for (reason in current.reasons.mapNotNull(::reasonOf)) {
                Text(reason.text(), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(
                onClick = { onExcludeFolder(current.image) },
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
            ) { Text(stringResource(R.string.exclude_folder)) }
        }
    }
}

/**
 * The full size view both the review and the Compress page open: a black dialog that pages through
 * [paths] from [start], with [image] in each page, the review's zoomable image unless the screen
 * has its own. [overlay] draws over it what is specific to the screen, for the page the pager is on. [onPage] hears each page
 * the pager comes to rest on, so a video that plays can stop; a drag that comes back to the same page tells it nothing. A page learns from [LocalPageSettled] that the pager came to rest on it.
 * A share button next to the close one sends the page's file to the system share sheet (#474), unless [shareable] is off.
 * The bar's switch moves that file to the trash once the share is done with (#399, [ShareThenTrash]).
 * The sheet of the file's details (#568) names the file and its folder after [original], where the page's file is not where it
 * was, as in the trash.
 */
@Composable
internal fun FullSizeViewer(
    paths: List<String>,
    start: String,
    onClose: () -> Unit,
    image: @Composable (page: Int) -> Unit = { ZoomableImage(paths[it], onClose) },
    onPage: (Int) -> Unit = {},
    shareable: Boolean = true,
    original: (page: Int) -> String = { paths[it] },
    overlay: @Composable BoxScope.(page: Int) -> Unit,
) {
    val pager = rememberPagerState(paths.indexOf(start).coerceAtLeast(0)) { paths.size }
    ClearFullSizeImagesOnExit()
    val pageChanged by rememberUpdatedState(onPage)
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.drop(1).collect { pageChanged(it) } }
    val bar = remember { FullSizeBarState() }
    val touchExploration = rememberTouchExploration()
    val shareThenTrash = LocalShareThenTrash.current
    SideEffect {
        bar.screenReader = touchExploration
        bar.offersTrashAfterShare = shareable && shareThenTrash != null
    }
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(shareThenTrash) { shareThenTrash?.closeViewer?.collect { close() } }
    // Each page starts with its bar: the one a swipe hid or a video's playing hid is not the next page's.
    LaunchedEffect(pager.currentPage, touchExploration) {
        bar.hidden = false
        bar.pinned = false
    }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalFullSizeBar provides bar) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                HorizontalPager(pager, Modifier.fillMaxSize().testTag("fullSize"), key = { paths[it] }) { page ->
                    CompositionLocalProvider(LocalPageSettled provides (page == pager.currentPage && !pager.isScrollInProgress)) { image(page) }
                }
                overlay(pager.currentPage)
                // A swipe down closes the view too, but nothing shows that.
                Row(Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClose, Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape)) {
                        Icon(Icons.Default.Close, stringResource(R.string.close), tint = Color.White)
                    }
                    if (shareable) paths.getOrNull(pager.currentPage)?.let { ShareButton(it, thenTrash = bar.trashAfterShare) }
                }
                if (bar.details) paths.getOrNull(pager.currentPage)?.let { FileDetailsSheet(it, original(pager.currentPage)) { bar.details = false } }
            }
        }
    }
}

/** The room the close and share buttons take at the top left of the full size view: 8 dp, two 48 dp buttons, 8 dp between them, and 8 dp before the checkbox. */
internal val TOP_START_CONTROLS = 120.dp

/**
 * The checkbox at the top right of the full size view, with [label] saying what a tick means, as a tap on a tile
 * toggles it. A box and a label read as a control, where a colored chip read as a status.
 */
@Composable
internal fun BoxScope.FullSizeToggle(checked: Boolean, label: String, checkedColor: Color, checkmarkColor: Color, onToggle: () -> Unit) {
    Row(
        // The start padding leaves the close and share buttons at the top left uncovered, whatever the width and the font scale.
        Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(start = TOP_START_CONTROLS, top = 8.dp, end = 8.dp, bottom = 8.dp)
            .background(Color.Black.copy(alpha = 0.55f), CircleShape)
            .clip(CircleShape)
            .toggleable(checked, role = Role.Checkbox) { onToggle() }
            .heightIn(min = 48.dp)
            .padding(start = 12.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = checkedColor, uncheckedColor = Color.White, checkmarkColor = checkmarkColor))
        Text(label, Modifier.weight(1f, fill = false), color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The dark translucent bar at the bottom of the full size view, readable on a white image: the [folder] of [path] and a
 * favourite's [heart], then [content]. The folder's name is enough to place a photo, where its path took two lines.
 * A button beside the heart opens the file's details, which a swipe up opens too, for whoever does not swipe (#568).
 * A tap on a photo, or a vertical swipe on a video, hides or shows the bar (#473, #567). With a [playback], for a video, it also
 * fades out while the video plays ([BarAutoHide]). A touch exploration service keeps it on screen.
 */
@Composable
internal fun BoxScope.FullSizeBar(path: String, favorite: Boolean, heart: @Composable () -> Unit = { if (favorite) FavoriteHeart() }, playback: VideoPlayback? = null, folder: String = File(path).parentFile?.name.orEmpty(), content: @Composable ColumnScope.() -> Unit) {
    if (playback != null) BarAutoHide(playback)
    val bar = LocalFullSizeBar.current
    AnimatedVisibility(bar.shown, Modifier.align(Alignment.BottomStart), enter = fadeIn(), exit = fadeOut()) {
        Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.7f)).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(folder, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.labelMedium)
                IconButton({ bar.details = true }) { Icon(Icons.Default.Info, stringResource(R.string.file_details), tint = Color.White) }
                heart()
            }
            content()
            if (bar.offersTrashAfterShare) TrashAfterShareSwitch(bar)
        }
    }
}

/** A tap anywhere on the row flips the switch, and starts the bar's wait to fade out again. */
@Composable
private fun TrashAfterShareSwitch(bar: FullSizeBarState) {
    Row(
        Modifier.fillMaxWidth().toggleable(bar.trashAfterShare, role = Role.Switch) {
            bar.trashAfterShare = it
            bar.touched()
        }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.trash_after_share), Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        Switch(bar.trashAfterShare, onCheckedChange = null)
    }
}

/**
 * Whether the file at a path is in the gallery's MediaStore, which a favourite needs (#524). The app provides the real
 * lookup; the default says yes, so a screen without it offers the heart as before.
 */
internal val LocalCanFavorite = staticCompositionLocalOf<suspend (String) -> Boolean> { { true } }

/** Whether [path] can be a favourite. True until the lookup says otherwise, so the heart does not flash dimmed. */
@Composable
internal fun rememberInGallery(path: String): Boolean {
    val canFavorite = LocalCanFavorite.current
    var inGallery by remember(path) { mutableStateOf(true) }
    LaunchedEffect(path) { inGallery = canFavorite(path) }
    return inGallery
}

/**
 * The heart of the full size view of a photo or a video: filled for a favourite, an outline for any other, and a tap says
 * the other. It is off while the item is marked for the trash, and says why with [offReason] to a screen reader, which would
 * only hear "dimmed" from a plain disabled button. A file MediaStore does not index ([inGallery] false, as in a `.nomedia`
 * folder like `Sent` or `.thumbnails`) cannot be a favourite whatever its marks: its heart is dimmed the same way, and a tap
 * says why in a toast instead of asking, so it stays tappable even when [enabled] is false.
 */
@Composable
internal fun FavoriteToggle(favorite: Boolean, enabled: Boolean, @StringRes offReason: Int = R.string.favorite_off_marked, inGallery: Boolean = true, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val label = stringResource(if (favorite) R.string.favorite_remove else R.string.favorite_add)
    val reason = stringResource(if (inGallery) offReason else R.string.favorite_off_not_in_gallery)
    val available = enabled && inGallery
    IconButton(
        {
            if (inGallery) onChange(!favorite) else Toast.makeText(context, reason, Toast.LENGTH_SHORT).show()
        },
        Modifier.semantics { if (!available) stateDescription = reason },
        enabled || !inGallery,
    ) {
        Icon(
            if (favorite) Icons.Filled.Favorite else FavoriteOutline,
            label,
            tint = (if (favorite) Color(0xFFFF6B81) else Color.White).copy(alpha = if (available) 1f else 0.4f),
        )
    }
}

// Material's Outlined.FavoriteBorder, which material-icons-extended holds and the app does not depend on.
private val FavoriteOutline: ImageVector by lazy {
    materialIcon(name = "Outlined.FavoriteBorder") {
        materialPath {
            moveTo(16.5f, 3.0f)
            curveToRelative(-1.74f, 0.0f, -3.41f, 0.81f, -4.5f, 2.09f)
            curveTo(10.91f, 3.81f, 9.24f, 3.0f, 7.5f, 3.0f)
            curveTo(4.42f, 3.0f, 2.0f, 5.42f, 2.0f, 8.5f)
            curveToRelative(0.0f, 3.78f, 3.4f, 6.86f, 8.55f, 11.54f)
            lineTo(12.0f, 21.35f)
            lineToRelative(1.45f, -1.32f)
            curveTo(18.6f, 15.36f, 22.0f, 12.28f, 22.0f, 8.5f)
            curveTo(22.0f, 5.42f, 19.58f, 3.0f, 16.5f, 3.0f)
            close()
            moveTo(12.1f, 18.55f)
            lineToRelative(-0.1f, 0.1f)
            lineToRelative(-0.1f, -0.1f)
            curveTo(7.14f, 14.24f, 4.0f, 11.39f, 4.0f, 8.5f)
            curveTo(4.0f, 6.5f, 5.5f, 5.0f, 7.5f, 5.0f)
            curveToRelative(1.54f, 0.0f, 3.04f, 0.99f, 3.57f, 2.36f)
            horizontalLineToRelative(1.87f)
            curveTo(13.46f, 5.99f, 14.96f, 5.0f, 16.5f, 5.0f)
            curveToRelative(2.0f, 0.0f, 3.5f, 1.5f, 3.5f, 3.5f)
            curveToRelative(0.0f, 2.89f, -3.14f, 5.74f, -7.9f, 10.05f)
            close()
        }
    }
}

/**
 * Pinch zooms. A drag pans only while zoomed and past the touch slop, so at scale 1 it is left to the pager to change page, or,
 * up and down, to [swipeBar], whose swipe down closes the view. A tap hides or shows the bar.
 */
@Composable
internal fun ZoomableImage(path: String, onClose: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val bar = LocalFullSizeBar.current
    val tapLabel = if (bar.screenReader) stringResource(R.string.close) else null
    TracedAsyncImage(
        File(path),
        "FullSize.image",
        contentDescription = File(path).name,
        fullSize = true,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize()
            .swipeBar(bar, onClose, closesAtOnce = true)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var dragging = false
                    do {
                        val event = awaitPointerEvent()
                        dragging = dragging || event.isPastTap(down, viewConfiguration.touchSlop)
                        val zoom = event.calculateZoom()
                        if (zoom != 1f || (dragging && scale > 1f)) {
                            scale = (scale * zoom).coerceIn(1f, 8f)
                            offset = if (scale == 1f) Offset.Zero else offset + event.calculatePan()
                            event.changes.forEach { if (it.pressed) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    // A pinch that ends a hair above the fit scale is at it, so a vertical drag is a swipe and not a pan.
                    if (scale < FIT_SNAP) {
                        scale = 1f
                        offset = Offset.Zero
                    }
                }
            }
            // No ripple: it would flash over the whole photo.
            .clickable(interactionSource = null, indication = null, onClickLabel = tapLabel) { if (bar.tapPhoto()) onClose() }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    )
}
